package app.novelspeak

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import app.novelspeak.cast.VoiceSelection
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Android's built-in TextToSpeech engine.
 *
 * This is the always-available backend (works offline, every language the device ships, no model
 * download) and the safety net the user asked for.
 *
 * ## Why synthesis goes to a file first
 *
 * `TextToSpeech.speak()` hands playback to the TTS *provider process* (e.g. Google TTS). Audio then
 * belongs to that app's UID, so Android's MediaSessionManager never associates it with our
 * MediaSession: `updateMediaButtonSessionIfNeeded()` only walks active audio-playback client UIDs
 * and skips any UID without a session (AOSP MediaSessionStack). With no media-button session the
 * system falls back to the last remembered MediaButtonReceiver — which is null for us — and simply
 * discards headset/Bluetooth keys. That is why headphone controls did nothing on the system engine
 * while the neural engine (which owns its AudioTrack) worked.
 *
 * So: `synthesizeToFile()` renders the sentence in the provider, we decode the WAV, and play it
 * through the app's own [PcmPlayer]. The audio client UID is now NovelSpeak, the MediaSession is
 * selected as the media-button session, and media keys reach [PlaybackService]. It also keeps the
 * screen-off path in-process, like the neural engine.
 *
 * If the active provider does not support file synthesis, the old direct-speak path is used as a
 * fallback so playback (minus headset control) still works.
 *
 * Sentence pipelining is unchanged: [Reader] submits up to `prefetch` sentences ahead, and this
 * engine renders the next one while the current one plays.
 */
class SystemTtsEngine(private val ctx: Context, private val prefs: Prefs) : TtsEngine {

    override val id = "system"

    /**
     * System TTS engines accept rates up to ~4x; 3.0 is the same ceiling the neural engine
     * advertises so the two backends agree in the UI (P0.6).
     */
    override val maxSpeed: Float get() = MAX_SPEED

    /**
     * The provider's legacy direct-speak path plays outside [PcmPlayer], so the Reader must not
     * hold playback and pre-render system sentences. The file-synthesis path is fast enough
     * without a preroll.
     */
    override val supportsPreRender: Boolean get() = false

    override var isReady = false
        private set

    private var tts: TextToSpeech? = null
    private val main = Handler(Looper.getMainLooper())
    private val counter = AtomicLong(0)
    private val pending = HashMap<String, (Boolean) -> Unit>()   // legacy speak() callbacks
    private var voiceId: String? = null

    private class Task(
        val text: String,
        val epoch: Int,
        val onDone: (Boolean) -> Unit,
        val onRendered: ((Boolean) -> Unit)? = null,
        val voiceId: String? = null,
        val trimSilence: Boolean = false
    )
    private class Boundary(
        val endFrame: Long,
        val playerEpoch: Int,
        val epoch: Int,
        val onDone: (Boolean) -> Unit
    )

    private val queue = LinkedBlockingQueue<Task>()
    private val boundaries = LinkedBlockingQueue<Boundary>()
    private var worker: Thread? = null
    @Volatile private var workerRun = true
    private var monitor: Thread? = null
    @Volatile private var stopFlag = false
    @Volatile private var monitorRun = true
    @Volatile private var fileSynthesisSupported = true
    private var sampleRate = 24000

    /** Bumped by [stop]; a task dequeued before the stop must not resume playback. */
    private val stopEpoch = java.util.concurrent.atomic.AtomicInteger(0)

    override fun prepare(onResult: (Boolean, String?) -> Unit) {
        if (isReady) { onResult(true, null); return }
        // Restore the saved device voice before the first synthesis call.
        voiceId = prefs.systemVoice.ifEmpty { null }
        DiagLog.line(ctx, "tts init start voice=" + (voiceId ?: "default"))
        tts = TextToSpeech(ctx) { status ->
            try {
                if (status == TextToSpeech.SUCCESS) {
                    val t = tts
                    if (t == null) { onResult(false, "TTS unavailable"); return@TextToSpeech }
                    t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {}
                        override fun onDone(utteranceId: String?) {
                            finish(utteranceId, true)
                            fileDone(utteranceId, true)
                        }
                        @Deprecated("deprecated")
                        override fun onError(utteranceId: String?) {
                            finish(utteranceId, false)
                            fileDone(utteranceId, false)
                        }
                        override fun onError(utteranceId: String?, errorCode: Int) {
                            finish(utteranceId, false)
                            fileDone(utteranceId, false)
                        }
                        override fun onStop(utteranceId: String?, interrupted: Boolean) {
                            finish(utteranceId, false)
                            fileDone(utteranceId, false)
                        }
                    })
                    try {
                        t.language = Locale.getDefault()
                    } catch (e: Throwable) {
                    }
                    isReady = true
                    DiagLog.line(ctx, "tts init ok voices=${t.voices?.size ?: 0}")
                    // System TTS output is clean; keep the vocoder denoiser for neural voices.
                    novelSpeakPlayer().setDenoiseEnabled(false)
                    startWorker()
                    onResult(true, null)
                } else {
                    isReady = false
                    DiagLog.line(ctx, "tts init failed status=$status")
                    onResult(false, "TextToSpeech init failed ($status)")
                }
            } catch (t: Throwable) {
                isReady = false
                DiagLog.exception(ctx, "tts init callback failed", t)
                onResult(false, "TextToSpeech init error: ${t.javaClass.simpleName}")
            }
        }
    }

    // ------------------------------------------------------------------ legacy speak() path

    private fun finish(utteranceId: String?, ok: Boolean) {
        val id = utteranceId ?: return
        if (id.startsWith(FILE_PREFIX)) return
        val cb = synchronized(pending) { pending.remove(id) } ?: return
        main.post { cb(ok) }
    }

    // ------------------------------------------------------------------ file synthesis path

    private class Render(val id: String) {
        val latch = CountDownLatch(1)
        @Volatile var ok = false
    }

    private val renders = HashMap<String, Render>()

    private fun fileDone(utteranceId: String?, ok: Boolean) {
        val id = utteranceId ?: return
        if (!id.startsWith(FILE_PREFIX)) return
        val r = synchronized(renders) { renders[id] } ?: return
        r.ok = ok
        r.latch.countDown()
    }

    private fun startWorker() {
        workerRun = true
        if (worker == null) {
            worker = Thread({ workerLoop() }, "ns-system-tts").apply {
                isDaemon = true
                start()
            }
        }
        if (monitor == null) {
            monitor = Thread({ monitorLoop() }, "ns-system-mon").apply {
                isDaemon = true
                start()
            }
        }
    }

    /**
     * Waits for each rendered sentence to be heard. Kept off the render loop so the next
     * sentence is synthesized while the current one is still playing.
     */
    private fun monitorLoop() {
        while (monitorRun) {
            val b = try {
                boundaries.poll(500, TimeUnit.MILLISECONDS)
            } catch (e: InterruptedException) {
                null
            } ?: continue
            if (stopFlag || b.epoch != stopEpoch.get()) {
                main.post { b.onDone(false) }
                continue
            }
            val drained = novelSpeakPlayer().awaitDrained(b.endFrame, b.playerEpoch) {
                stopFlag || b.epoch != stopEpoch.get()
            }
            // A broken/rebuilt AudioTrack or a drain timeout must fail the sentence, not
            // advance the cursor silently; both the engine and player epochs must still match.
            val ok = drained && !stopFlag && b.epoch == stopEpoch.get() &&
                novelSpeakPlayer().epoch() == b.playerEpoch &&
                !novelSpeakPlayer().hasWriteError()
            main.post { b.onDone(ok) }
        }
    }

    private fun postRendered(task: Task, hasAudio: Boolean) {
        main.post { task.onRendered?.invoke(hasAudio) }
    }

    private fun workerLoop() {
        while (workerRun) {
            val task = try {
                queue.poll(500, TimeUnit.MILLISECONDS)
            } catch (e: InterruptedException) {
                null
            } ?: continue
            // The epoch belongs to the task, not to the moment the worker dequeues it. stop()
            // can bump stopEpoch and a following speak() can clear stopFlag before this line;
            // capturing it here would let a stale sentence render and play after resume.
            val epoch = task.epoch
            if (stopFlag || epoch != stopEpoch.get()) {
                main.post { task.onRendered?.invoke(false) }
                main.post { task.onDone(false) }
                continue
            }
            if (!fileSynthesisSupported) {
                postRendered(task, false)
                if (epoch == stopEpoch.get()) legacySpeak(task) else main.post { task.onDone(false) }
                continue
            }
            try {
                applyVoiceAndRate(task.voiceId)
                // P1.2: the pronunciation dictionary must work on the default (system) backend
                // too. Rules only - system TTS keeps quotes/casing/punctuation as extracted.
                val speechText = TtsTextCleaner.applyPronunciation(task.text)
                if (speechText.isBlank()) {
                    // A pronunciation rule deleted the whole sentence: skip it (success, no
                    // audio) instead of asking the provider to synthesize "".
                    main.post { task.onRendered?.invoke(false) }
                    main.post { task.onDone(true) }
                    continue
                }
                var pcm = try {
                    renderToPcm(speechText)
                } catch (e: UnsupportedOperationException) {
                    null
                }
                if (epoch != stopEpoch.get()) {
                    postRendered(task, false)
                    main.post { task.onDone(false) }
                    continue
                }
                if (pcm == null) {
                    // Provider cannot synthesize to file: fall back and stay there.
                    fileSynthesisSupported = false
                    DiagLog.line(ctx, "tts file synthesis unsupported, using direct speak")
                    postRendered(task, false)
                    if (!stopFlag) legacySpeak(task) else main.post { task.onDone(false) }
                    continue
                }
                if (pcm.isEmpty()) {
                    // Provider supports files but this render failed (or was cancelled):
                    // speak directly once unless playback was stopped meanwhile.
                    postRendered(task, false)
                    if (stopFlag || epoch != stopEpoch.get()) {
                        main.post { task.onDone(false) }
                    } else {
                        DiagLog.line(ctx, "tts render empty, fallback direct speak")
                        legacySpeak(task)
                    }
                    continue
                }
                if (stopFlag) {
                    postRendered(task, false)
                    main.post { task.onDone(false) }
                    continue
                }
                // Ramp both edges of the rendered sentence so it neither clicks against
                // the previous tail nor cuts off abruptly.
                applyEdgeFade(pcm, SAMPLE_RATE)
                // Skip-silence (P1.5): providers pad every utterance with 100-600 ms of silence,
                // which makes sentence navigation feel laggy. Trim after the fades (the 10 ms pad
                // keeps the boundary at zero) and before the single PcmPlayer.write. Off by
                // default; when the render was pure silence the untrimmed buffer is kept so the
                // feature can never turn a rendered sentence into a dropped one.
                if (prefs.ttsSkipSilence || task.trimSilence) {
                    val trimmed = try {
                        AudioDsp.trimSilence(pcm, SAMPLE_RATE)
                    } catch (e: Throwable) {
                        pcm
                    }
                    if (trimmed.isNotEmpty()) pcm = trimmed
                }
                // Re-check immediately before touching the shared player: a pause/seek may
                // have landed while this sentence was rendering.
                if (stopFlag || epoch != stopEpoch.get()) {
                    postRendered(task, false)
                    main.post { task.onDone(false) }
                    continue
                }
                novelSpeakPlayer().ensure(sampleRate)
                // Epoch captured before writing: a seek flushes the track and makes this
                // target unreachable, so the waiter must abort on the flush too.
                val playerEpoch = novelSpeakPlayer().epoch()
                // One write per sentence: PcmPlayer peak-normalises per call, so slicing
                // would make the gain pump every slice. A single call also matches the
                // neural path and keeps stop() bounded by the AudioTrack buffer, not the
                // sentence length (stop() flushes the track from another thread).
                if (!novelSpeakPlayer().write(pcm)) {
                    postRendered(task, false)
                    main.post { task.onDone(false) }
                    continue
                }
                // Pause-between-sentences: queued after this sentence's speech and before its
                // boundary frame, so the reader advances only once the pause has been heard.
                val gap = AudioDsp.gapSamples(SAMPLE_RATE, prefs.ttsSentenceGapMs)
                if (gap.isNotEmpty()) novelSpeakPlayer().write(gap)
                novelSpeakPlayer().startIfBuffered()
                val end = novelSpeakPlayer().writtenFrames
                if (end <= 0) {
                    postRendered(task, false)
                    main.post { task.onDone(false) }
                    continue
                }
                postRendered(task, true)
                // Do not wait for playback here: record the boundary and immediately render
                // the next queued sentence. The monitor thread reports completion when this
                // sentence has actually been heard.
                boundaries.put(Boundary(end, playerEpoch, epoch, task.onDone))
            } catch (e: Throwable) {
                DiagLog.exception(ctx, "system tts render failed len=${task.text.length}", e)
                postRendered(task, false)
                main.post { task.onDone(false) }
            }
        }
    }

    /** Renders [text] to 24 kHz mono float PCM.
     *
     * @throws UnsupportedOperationException when the provider rejects file synthesis.
     * @return PCM, or an empty array when the provider supports files but this render failed.
     */
    private fun renderToPcm(text: String): FloatArray? {
        val t = tts ?: throw UnsupportedOperationException("no engine")
        val id = FILE_PREFIX + counter.incrementAndGet()
        val dir = File(ctx.cacheDir, "tts")
        dir.mkdirs()
        val out = File(dir, "$id.wav")
        val r = Render(id)
        synchronized(renders) { renders[id] = r }
        return try {
            val res = t.synthesizeToFile(text, null, out, id)
            if (res != TextToSpeech.SUCCESS) {
                DiagLog.line(ctx, "tts synthesizeToFile rejected res=$res")
                throw UnsupportedOperationException("synthesizeToFile=$res")
            }
            // Generous bound: a 180-char sentence is a few seconds even on a cold engine.
            if (!r.latch.await(45, TimeUnit.SECONDS)) {
                DiagLog.line(ctx, "tts synthesizeToFile timeout")
                return FloatArray(0)
            }
            if (!r.ok) {
                DiagLog.line(ctx, "tts synthesizeToFile failed")
                return FloatArray(0)
            }
            val bytes = out.readBytes()
            val parsed = WavReader.parse(bytes) ?: run {
                DiagLog.line(ctx, "tts wav parse failed bytes=${bytes.size}")
                return FloatArray(0)
            }
            var pcm = parsed.samples
            if (parsed.sampleRate != SAMPLE_RATE) {
                pcm = WavReader.resample(pcm, parsed.sampleRate, SAMPLE_RATE)
            }
            sampleRate = SAMPLE_RATE
            val peak = pcm.maxOfOrNull { if (it < 0f) -it else it } ?: 0f
            DiagLog.line(ctx, "tts render ok rate=${parsed.sampleRate} samples=${pcm.size} peak=${"%.2f".format(peak)}")
            pcm
        } catch (e: UnsupportedOperationException) {
            throw e
        } catch (e: Throwable) {
            DiagLog.exception(ctx, "tts synthesizeToFile error", e)
            FloatArray(0)
        } finally {
            synchronized(renders) { renders.remove(id) }
            out.delete()
        }
    }

    /** Provider can't write files: let it play, and report done from its own callback. */
    private fun legacySpeak(task: Task) {
        val t = tts
        if (t == null || !isReady) { main.post { task.onDone(false) }; return }
        try {
            applyVoiceAndRate(task.voiceId)
            // Same rule pass as the file-synthesis path (never double-applied: the direct path
            // only runs when no render was written).
            val speechText = TtsTextCleaner.applyPronunciation(task.text)
            if (speechText.isBlank()) { main.post { task.onDone(true) }; return }
            val utt = "ns-" + counter.incrementAndGet()
            synchronized(pending) { pending[utt] = task.onDone }
            val res = t.speak(speechText, TextToSpeech.QUEUE_ADD, null, utt)
            if (res != TextToSpeech.SUCCESS) {
                synchronized(pending) { pending.remove(utt) }
                main.post { task.onDone(false) }
            } else {
                // Some providers accept speak() and then never call back (or the callback is
                // dropped during a provider restart). Without this watchdog the Reader waits
                // in "Playing" forever. First callback wins; finish() is idempotent.
                main.postDelayed({ finish(utt, false) }, LEGACY_DONE_TIMEOUT_MS)
            }
        } catch (t2: Throwable) {
            DiagLog.exception(ctx, "tts speak failed len=${task.text.length}", t2)
            main.post { task.onDone(false) }
        }
    }

    /**
     * Applies voice + rate before every synthesize/speak call, so the rate is always clamped on
     * the speak path.
     *
     * Android's `setSpeechRate` scale is already a multiplier with 1.0 = normal (0.5 = half,
     * 2.0 = double), which is the same scale as the app-wide speed pref — the mapping is
     * therefore 1:1 inside `0.5..[maxSpeed]`. Clamping here is what makes P0.6 honest: a UI
     * value of 3.0 is actually requested instead of being silently rounded to 2.0.
     */
    private fun applyVoiceAndRate(taskVoiceId: String? = null) {
        val t = tts ?: return
        try {
            t.setSpeechRate(effectiveSpeed())
            // A cast line carries its own device voice; ordinary playback keeps the saved one.
            VoiceSelection.systemVoice(taskVoiceId, voiceId)?.let { vid ->
                val v = t.voices?.firstOrNull { it.name == vid }
                if (v != null) t.voice = v
            }
        } catch (e: Throwable) {
        }
    }

    /** Player-control speed clamped to this engine's contract; NaN/corrupt pref -> 1.0. */
    private fun effectiveSpeed(): Float {
        val s = prefs.speed
        return if (s.isFinite()) s.coerceIn(MIN_SPEED, MAX_SPEED) else 1.0f
    }

    private fun novelSpeakPlayer() = NovelSpeakApp.instance.player

    /** 6 ms linear fade at both ends (the neural engine gets the same shape in PcmPlayer). */
    private fun applyEdgeFade(pcm: FloatArray, rate: Int) {
        if (pcm.size < 32) return
        val n = (rate * 6 / 1000).coerceAtMost(pcm.size / 2)
        if (n <= 1) return
        for (i in 0 until n) {
            val g = i.toFloat() / n
            pcm[i] *= g
            pcm[pcm.size - 1 - i] *= g
        }
    }

    // ------------------------------------------------------------------ TtsEngine

    override fun speak(
        text: String,
        onDone: (Boolean) -> Unit,
        onRendered: ((Boolean) -> Unit)?,
        voiceId: String?,
        trimSilence: Boolean
    ) {
        if (!isReady) {
            main.post { onRendered?.invoke(false) }
            main.post { onDone(false) }
            return
        }
        if (stopFlag) {
            stopFlag = false
            novelSpeakPlayer().reset()
        }
        queue.offer(Task(text, stopEpoch.get(), onDone, onRendered, voiceId, trimSilence))
    }

    override fun stop() {
        stopFlag = true
        stopEpoch.incrementAndGet()
        queue.clear()
        while (true) {
            val b = boundaries.poll() ?: break
            main.post { b.onDone(false) }
        }
        synchronized(pending) { pending.clear() }
        try { tts?.stop() } catch (e: Throwable) {}
        // Unblock a worker waiting on a render that stop() just cancelled.
        synchronized(renders) {
            for (r in renders.values) r.latch.countDown()
        }
        novelSpeakPlayer().stop()
    }

    override fun release() {
        stop()
        monitorRun = false
        workerRun = false
        try { monitor?.interrupt() } catch (e: Throwable) {}
        val w = worker
        worker = null
        monitor = null
        try { w?.interrupt() } catch (e: Throwable) {}
        try { w?.join(5_000) } catch (e: InterruptedException) {}
        try { tts?.shutdown() } catch (e: Throwable) {}
        tts = null
        isReady = false
    }

    override fun bufferedSeconds(): Float = NovelSpeakApp.instance.player.bufferedSeconds()

    override fun voices(): List<Pair<String, String>> {
        val t = tts ?: return emptyList()
        return try {
            (t.voices ?: emptySet<Voice>())
                .filter { it.locale != null }
                .sortedWith(compareBy({ it.locale.toLanguageTag() }, { it.name }))
                .map { it.name to "${it.locale.displayName} · ${it.name}" }
        } catch (e: Throwable) {
            emptyList()
        }
    }

    override fun setVoice(id: String) {
        voiceId = id.ifEmpty { null }
    }

    override fun currentVoiceLabel(): String {
        val saved = prefs.systemVoiceLabel
        if (saved.isNotEmpty()) return saved
        val vid = voiceId ?: return "Device default"
        return try {
            tts?.voices?.firstOrNull { it.name == vid }?.let {
                (it.locale?.displayName ?: it.locale?.toLanguageTag() ?: "") + " · " + it.name
            } ?: vid
        } catch (t: Throwable) {
            vid
        }
    }

    private companion object {
        const val SAMPLE_RATE = 24000
        const val FILE_PREFIX = "nsf-"

        /** Same 0.5..3.0 contract as the neural engine so the UI can use one range. */
        const val MIN_SPEED = 0.5f
        const val MAX_SPEED = 3.0f
        const val LEGACY_DONE_TIMEOUT_MS = 60_000L
    }
}
