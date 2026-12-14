package app.novelspeak

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.Uri
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.speech.tts.TextToSpeech
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import app.novelspeak.adblock.AdBlockSelfTest
import java.io.File

/**
 * Engine + model + voice settings, styled as the same dark "reader" system as MainActivity.
 *
 * All existing controls are preserved: engine choice, model install/delete/use, voices,
 * reader/playback tuning, install progress and notification permission.
 */
class SettingsActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var container: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var status: TextView
    private var installing = false
    private var adblockUpdating = false
    private var diagnosing = false
    private val ui = Handler(Looper.getMainLooper())
    private var installStartedAt = 0L
    private var lastMessage = ""
    private var wake: PowerManager.WakeLock? = null
    private var ticker: Runnable? = null

    /** Inline per-model progress. Only one install runs at a time, so one live bar suffices. */
    private var installModelId: String = ""
    private var installPct: Int = -1
    private var installPhase: String = ""
    private var activeBar: android.widget.ProgressBar? = null
    private var activeBarLabel: TextView? = null
    private lateinit var preview: VoicePreview
    private var systemVoices: List<Pair<String, String>> = emptyList()
    private var allSystemVoices: List<Pair<String, String>> = emptyList()
    private var systemVoicesLoading = false
    private var systemVoicesLoaded = false
    private val voiceRows = ArrayList<ChoiceRow>()

    /** Voice-clone recording state; non-null only while a take is running. */
    private var cloneRecorder: AudioRecord? = null
    private var cloneRecordThread: Thread? = null
    @Volatile private var cloneRecording = false
    @Volatile private var cloneRecordRate = 24000
    private var cloneBuffer = FloatArray(0)
    private var cloneBufferCount = 0

    private val KEY_PAGE = "settings_page"
    private val KEY_STACK = "settings_stack"

    private enum class Page(val title: String) {
        HUB("Settings"),
        ENGINE("Engine & models"),
        VOICES("Voices & previews"),
        PLAYBACK("Playback & sleep"),
        READING("Reading & display"),
        PRIVACY("Privacy & data"),
        ADVANCED("Advanced")
    }

    private var page = Page.HUB
    private val pageStack = ArrayDeque<Page>()
    private var resetScroll = false
    private lateinit var pageTitle: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyWindowTheme()
        prefs = Prefs(this)
        preview = VoicePreview(this, prefs)
        savedInstanceState?.getString(KEY_PAGE)?.let { name ->
            try { page = Page.valueOf(name) } catch (t: Throwable) { }
        }
        savedInstanceState?.getStringArrayList(KEY_STACK)?.forEach { name ->
            try { pageStack.addLast(Page.valueOf(name)) } catch (t: Throwable) { }
        }
        val requestedPage = if (savedInstanceState == null) {
            intent?.getStringExtra(EXTRA_PAGE)?.let { name ->
                try { Page.valueOf(name) } catch (t: Throwable) { null }
            }
        } else {
            null
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Palette.BG)
        }
        root.addView(buildTopBar())

        scroll = ScrollView(this).apply {
            isFillViewport = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(2), dp(16), dp(20))
        }
        scroll.addView(container)
        root.addView(scroll)
        setContentView(root)
        applyInsets(root)
        applyContentWidth()

        if (requestedPage != null && requestedPage != Page.HUB) {
            // A deep link from the player: keep Back going to the hub, not out of Settings.
            pageStack.addLast(Page.HUB)
            page = requestedPage
            resetScroll = true
        } else if (savedInstanceState != null && page != Page.HUB && pageStack.isEmpty()) {
            // Older saved states only carried the page name; rebuild the Back path.
            pageStack.addLast(Page.HUB)
        }
        build()
    }

    /**
     * Keep the settings content inside a readable 720 dp measure on tablets; the toolbar remains
     * full-width, like a standard app bar, while the cards center beneath it.
     */
    private fun applyContentWidth() {
        if (!::container.isInitialized) return
        val pad = dp(Design.contentPadding(resources.configuration.screenWidthDp))
        container.setPadding(pad, dp(2), pad, dp(20))
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyContentWidth()
    }

    /** Keep the top bar below the status bar and the footer above the nav bar. */
    private fun applyInsets(root: View) {
        root.setOnApplyWindowInsetsListener { v, insets ->
            val top: Int
            val bottom: Int
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                top = bars.top
                bottom = bars.bottom
            } else {
                @Suppress("DEPRECATION")
                top = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                bottom = insets.systemWindowInsetBottom
            }
            v.setPadding(0, top, 0, bottom)
            insets
        }
        root.requestApplyInsets()
    }

    private fun applyWindowTheme() {
        window.statusBarColor = Palette.BG
        window.navigationBarColor = Palette.BG
        window.setBackgroundDrawable(ColorDrawable(Palette.BG))
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = 0
    }

    private fun buildTopBar(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(16), dp(8))
        }
        val back = TextView(this).apply {
            text = "←"
            textSize = 20f
            gravity = Gravity.CENTER
            setTextColor(Palette.TEXT)
            background = ripple(Palette.SURFACE_HIGH, 24, oval = true)
            layoutParams = LinearLayout.LayoutParams(dp(Design.TOUCH_DP), dp(Design.TOUCH_DP))
            contentDescription = "Back"
            isClickable = true
            isFocusable = true
            setOnClickListener { goBack() }
        }
        bar.addView(back)
        pageTitle = TextView(this).apply {
            text = "Settings"
            textSize = 20f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Palette.TEXT)
            setPadding(dp(12), 0, 0, 0)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        bar.addView(pageTitle)
        return bar
    }

    private fun buildFooter(): LinearLayout {
        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(Palette.SURFACE, 18)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(16), 0, dp(16), dp(8)) }
        }
        status = TextView(this).apply {
            text = "Changes are saved instantly"
            textSize = 12f
            setTextColor(Palette.MUTED)
            maxLines = 3
        }
        footer.addView(status)
        footer.addView(pillButton("Reset to tuned defaults", danger = false, topMarginDp = 8) {
            prefs.speed = 1.0f
            prefs.prefetch = 4
            prefs.threads = 4
            prefs.nnapi = false
            prefs.maxSentenceChars = Prefs.DEFAULT_MAX_CHARS
            prefs.highlight = true
            prefs.autoScroll = true
            prefs.readerMode = true
            prefs.readerFontScale = 100
            prefs.readerFontFamily = "serif"
            prefs.readerTheme = "dark"
            prefs.readerLineHeight = 170
            prefs.readerWidthPx = 0
            prefs.readerWordHighlight = false
            prefs.ttsVolumeBoost = 1.0f
            prefs.ttsSkipSilence = false
            prefs.ttsPitch = 1.0f
            prefs.ttsSentenceGapMs = 0
            prefs.ttsRepeatSentenceTimes = 0
            prefs.recapBeforeNextChapter = false
            prefs.updateCheckEnabled = false
            UpdateChecker.cancel(this)
            prefs.sleepTimerMinutes = 0
            prefs.modelCatalogAuto = true
            status.text = "Defaults restored"
            build()
        })
        return footer
    }

    private fun build() {
        val entering = resetScroll
        val y = if (entering) 0 else scroll.scrollY
        resetScroll = false
        if (!entering) {
            // A toggle can rebuild the page while its entry fade is still running.
            container.animate().cancel()
            container.alpha = 1f
            container.translationY = 0f
        }
        container.removeAllViews()
        voiceRows.clear()
        // Views belong to the previous build; drop stale handles before rebuilding.
        activeBar = null
        activeBarLabel = null
        pageTitle.text = page.title

        val previousStatus = if (::status.isInitialized) status.text?.toString() else null
        status = TextView(this).apply {
            text = previousStatus?.takeIf { it.isNotBlank() } ?: "Changes are saved instantly"
            textSize = 12f
            setTextColor(Palette.MUTED)
            maxLines = 3
            setPadding(dp(4), dp(2), dp(4), dp(10))
        }
        if (page != Page.HUB) container.addView(status)

        if (page == Page.HUB) {
            buildHub()
            scroll.post { scroll.scrollTo(0, 0) }
            if (entering) animatePageEntry()
            return
        }

        if (page == Page.ENGINE) {
        section("SPEECH ENGINE")
        val engineCard = card()
        engineCard.addView(ChoiceRow(
            "Android system TTS",
            "Instant, offline, uses the device's installed voices",
            prefs.engine != Prefs.ENGINE_SHERPA
        ) {
            selectEngine(false)
        })
        engineCard.addView(divider())
        engineCard.addView(ChoiceRow(
            "Neural voices",
            "Kokoro, Supertonic, Pocket, ZipVoice via sherpa-onnx · download once",
            prefs.engine == Prefs.ENGINE_SHERPA
        ) {
            selectEngine(true)
        })
        container.addView(engineCard)
        }

        if (page == Page.ENGINE) {
        section("NEURAL MODEL")
        val modelCard = card()
        ModelManager.MODELS.forEachIndexed { index, model ->
            if (index > 0) modelCard.addView(divider())
            modelCard.addView(modelBlock(model))
        }
        val active = ModelManager.model(prefs.modelId)?.label ?: prefs.modelId
        modelCard.addView(note("Active model: $active"))
        container.addView(modelCard)
        }

        if (page == Page.ENGINE) {
            hubRow("Voices & previews", currentVoiceLabelText(), Page.VOICES, mark = "V")
            hubRow(
                "Speed, pitch & sleep",
                "%.2f× speed · ".format(prefs.speed) +
                    if (prefs.sleepTimerMinutes > 0) prefs.sleepTimerMinutes.toString() + " min sleep" else "sleep off",
                Page.PLAYBACK
            )
        }

        if (page == Page.VOICES) {
        section("VOICE")
        val voiceCard = card()
        if (prefs.engine == Prefs.ENGINE_SYSTEM) {
            if (!systemVoicesLoaded) {
                voiceCard.addView(note("Loading the device's installed voices…"))
                loadSystemVoices()
            } else if (systemVoices.isEmpty()) {
                voiceCard.addView(note("No installed system voices were reported by the device."))
            } else {
                for ((id, label) in systemVoices) addVoiceRow(voiceCard, id, label)
                if (allSystemVoices.size > systemVoices.size) {
                    voiceCard.addView(note(
                        "Showing " + (systemVoices.size - 1) + " of " +
                            (allSystemVoices.size - 1) + " installed voices."
                    ))
                    voiceCard.addView(pillButton("Browse all voices") { showAllVoicesDialog() })
                }
            }
            voiceCard.addView(note("Current voice: " + currentVoiceLabelText()))
        } else {
            val activeModel = ModelManager.model(prefs.modelId)
            val voices = currentVoices()
            when {
                activeModel == null ->
                    voiceCard.addView(note("Choose a neural model above."))
                !ModelManager.isInstalled(this, activeModel.id) ->
                    voiceCard.addView(note(
                        "Install " + activeModel.label + " above, then pick a voice here."
                    ))
                voices.isEmpty() ->
                    voiceCard.addView(note("No selectable voices for this model."))
                else -> {
                    for ((id, label) in voices) addVoiceRow(voiceCard, id, label)
                    voiceCard.addView(note("Current voice: " + currentVoiceLabelText()))
                    voiceCard.addView(note(
                        "Tap the preview button on a row to audition it. Reading pauses while " +
                            "a sample plays; your selection changes only when you tap the row."
                    ))
                    if (activeModel.family == "pocket" || activeModel.family == "zipvoice") {
                        addCloneCard(voiceCard, activeModel)
                    }
                }
            }
        }
        container.addView(voiceCard)
        }

        // Auditioning another installed model never changes the active model or voice, and the
        // active model is excluded so its voices are never listed twice.
        if (page == Page.VOICES && prefs.engine == Prefs.ENGINE_SHERPA) {
            val others = ModelManager.MODELS.filter { m ->
                m.family != "vocoder" && m.id != prefs.modelId &&
                    ModelManager.isInstalled(this, m.id)
            }
            if (others.isNotEmpty()) {
                section("PREVIEW OTHER INSTALLED MODELS")
                val otherCard = card()
                otherCard.addView(note(
                    "Hear a voice from another installed model without changing your selection."
                ))
                for (model in others) {
                    for ((id, label) in voicesForModel(model)) {
                        addOnDevicePreviewRow(otherCard, model.id, id, label, modelDisplayName(model))
                    }
                }
                container.addView(otherCard)
            }
        }

        if (page == Page.PLAYBACK) {
        section("Speed")
        val tuningCard = card()
        // P0.6: the slider ceiling follows the active engine's own limit, so a 2.0-3.0x
        // interface can never silently promise more than the engine produces.
        val maxSpeedPct = Math.round(NovelSpeakApp.instance.reader.maxSpeed() * 100f)
            .coerceIn(100, 300)
        sliderRow(
            tuningCard, "Speech speed", 50, maxSpeedPct,
            (prefs.speed * 100).toInt().coerceIn(50, maxSpeedPct),
            format = { v -> "%.2f×".format(v / 100f) }
        ) { v ->
            prefs.speed = v / 100f
        }
        tuningCard.addView(note(
            "Speech speed is capped by the active engine at " + (maxSpeedPct / 100f) + "×."
        ))
        container.addView(tuningCard)
        }

        if (page == Page.READING) {
        section("READING")
        val readingCard = card()
        toggleRow(
            readingCard, "Highlight spoken paragraph",
            "Keep the active paragraph tinted while reading", prefs.highlight
        ) { prefs.highlight = it }
        toggleRow(
            readingCard, "Auto-scroll",
            "Center the active paragraph as playback advances", prefs.autoScroll
        ) { prefs.autoScroll = it }
        toggleRow(
            readingCard, "Auto mode",
            "Read pages automatically and continue to the next chapter", prefs.autoMode
        ) { prefs.autoMode = it }
        toggleRow(
            readingCard, "Recap before next chapter",
            "In auto mode, first speak a short extractive recap of the previous chapter",
            prefs.recapBeforeNextChapter
        ) { prefs.recapBeforeNextChapter = it }
        toggleRow(
            readingCard, "Check for new chapters",
            "About twice a day on Wi-Fi, check your series for new chapters and notify you",
            prefs.updateCheckEnabled
        ) { on ->
            prefs.updateCheckEnabled = on
            if (on) UpdateChecker.schedule(this) else UpdateChecker.cancel(this)
            status.text = if (on) "New-chapter checks on (Wi-Fi only)" else "New-chapter checks off"
        }
        toggleRow(
            readingCard, "Reader mode",
            "Hide site chrome, ads and verification dialogs", prefs.readerMode
        ) { prefs.readerMode = it }
        container.addView(readingCard)
        }

        // ---- v1.2 competitive-parity sections (P1.2, P1.3, P1.5, P1.6, P1.9, P0.5, P0.10) ----

        if (page == Page.PLAYBACK) {
        section("PLAYBACK", "Settings playback")
        val playbackCard = card()
        sliderRow(
            playbackCard, "Volume boost", 100, 300,
            Math.round(prefs.ttsVolumeBoost * 100f).coerceIn(100, 300),
            format = { v -> if (v == 100) "100% (off)" else "$v%" }
        ) { v ->
            prefs.ttsVolumeBoost = v / 100f
        }
        toggleRow(
            playbackCard, "Skip silence",
            "Trim leading/trailing quiet gaps from each synthesized sentence",
            prefs.ttsSkipSilence
        ) { prefs.ttsSkipSilence = it }
        sliderRow(
            playbackCard, "Pitch", 80, 120,
            Math.round(prefs.ttsPitch * 100f).coerceIn(80, 120),
            format = { v -> if (v == 100) "100%" else "$v%" }
        ) { v ->
            prefs.ttsPitch = v / 100f
        }
        sliderRow(
            playbackCard, "Pause between sentences", 0, 20,
            (prefs.ttsSentenceGapMs / 100).coerceIn(0, 20),
            format = { v -> if (v == 0) "Off" else "${v * 100} ms" }
        ) { v ->
            prefs.ttsSentenceGapMs = v * 100
        }
        sliderRow(
            playbackCard, "Repeat each sentence", 0, 5,
            prefs.ttsRepeatSentenceTimes.coerceIn(0, 5),
            format = { v ->
                when (v) {
                    0 -> "Off"
                    1 -> "1 extra play"
                    else -> "$v extra plays"
                }
            }
        ) { v ->
            prefs.ttsRepeatSentenceTimes = v
        }
        playbackCard.addView(note(
            "While repeat is on, sentences are played one at a time without look-ahead " +
                "rendering, so repeats stay in order; sentence changes may feel slightly slower."
        ))
        playbackCard.addView(note(
            "Digital gain up to +9.5 dB, and pitch up/down 20% without changing speed where " +
                "the device supports it. Speech speed is set in Speed above."
        ))
        container.addView(playbackCard)
        }

        if (page == Page.PLAYBACK) {
        section("SLEEP TIMER", "Settings sleep timer")
        val sleepCard = card()
        val sleepOptions: List<Pair<Int, String>> = listOf(
            0 to "Off",
            15 to "15 minutes",
            30 to "30 minutes",
            45 to "45 minutes",
            60 to "60 minutes",
            -1 to "End of chapter"
        )
        val sleepLabels: List<Pair<String, String?>> = sleepOptions.map { it.second to null }
        val sleepIndex = sleepOptions.indexOfFirst { it.first == prefs.sleepTimerMinutes }
            .let { if (it < 0) 0 else it }
        choiceRows(sleepCard, sleepLabels, sleepIndex) { index ->
            prefs.sleepTimerMinutes = sleepOptions[index].first
            status.text = when (sleepOptions[index].first) {
                0 -> "Sleep timer: off"
                -1 -> "Sleep timer: end of chapter"
                else -> "Sleep timer: " + sleepOptions[index].first + " minutes"
            }
            build()
        }
        sleepCard.addView(note(
            "Default for the player's sleep button: playback fades out and then pauses. " +
                "Resuming manually clears the timer."
        ))
        container.addView(sleepCard)
        }

        if (page == Page.READING) {
        section("READER APPEARANCE", "Settings reader appearance")
        val appearanceCard = card()
        sliderRow(
            appearanceCard, "Font size",
            ReaderStyle.MIN_FONT_SCALE_PCT, ReaderStyle.MAX_FONT_SCALE_PCT, prefs.readerFontScale,
            format = { v -> "$v%" }
        ) { v ->
            prefs.readerFontScale = v
        }
        subLabel(appearanceCard, "Font family")
        val familyLabels: List<Pair<String, String?>> = listOf(
            "Serif" to "Book serif (Georgia fallback)",
            "Sans-serif" to "System sans-serif",
            "Dyslexic-friendly" to "OpenDyslexic / Atkinson fallback chain"
        )
        val familyIndex = ReaderStyle.FAMILIES.indexOf(prefs.readerFontFamily)
            .let { if (it < 0) 0 else it }
        choiceRows(appearanceCard, familyLabels, familyIndex) { index ->
            prefs.readerFontFamily = ReaderStyle.FAMILIES[index]
            status.text = "Reader font: " + familyLabels[index].first
            build()
        }
        subLabel(appearanceCard, "Theme")
        val themeLabels: List<Pair<String, String?>> = listOf(
            "Dark" to "Near-black, low glare",
            "Sepia" to "Warm paper tone",
            "Light" to "White background"
        )
        val themeIndex = ReaderStyle.THEMES.indexOf(prefs.readerTheme)
            .let { if (it < 0) 0 else it }
        choiceRows(appearanceCard, themeLabels, themeIndex) { index ->
            prefs.readerTheme = ReaderStyle.THEMES[index]
            status.text = "Reader theme: " + themeLabels[index].first
            build()
        }
        sliderRow(
            appearanceCard, "Line spacing",
            ReaderStyle.MIN_LINE_HEIGHT_PCT, ReaderStyle.MAX_LINE_HEIGHT_PCT, prefs.readerLineHeight,
            format = { v -> "$v%" }
        ) { v ->
            prefs.readerLineHeight = v
        }
        subLabel(appearanceCard, "Reading width")
        val widthOptions: List<Pair<Int, String>> = listOf(
            0 to "Automatic (760 px)",
            600 to "600 px",
            760 to "760 px",
            900 to "900 px"
        )
        val widthLabels: List<Pair<String, String?>> = widthOptions.map { it.second to null }
        val widthIndex = widthOptions.indexOfFirst { it.first == prefs.readerWidthPx }
            .let { if (it < 0) 0 else it }
        choiceRows(appearanceCard, widthLabels, widthIndex) { index ->
            prefs.readerWidthPx = widthOptions[index].first
            status.text = "Reader width: " + widthLabels[index].first
            build()
        }
        toggleRow(
            appearanceCard, "Highlight spoken word",
            "Word-level highlight when the engine reports boundaries; sentence highlight is the fallback",
            prefs.readerWordHighlight
        ) { prefs.readerWordHighlight = it }
        appearanceCard.addView(note(
            "Applies the next time a page is extracted or reloaded. Reader mode must be on."
        ))
        container.addView(appearanceCard)
        }

        if (page == Page.ADVANCED) {
        if (page == Page.ADVANCED) {
            section("Performance")
            val performanceCard = card()
            toggleRow(
                performanceCard, "Hardware acceleration (NNAPI)",
                "Falls back to CPU when the provider is unsupported", prefs.nnapi
            ) { prefs.nnapi = it }
            sliderRow(
                performanceCard, "Sentence look-ahead", 0, 5, prefs.prefetch,
                format = { v -> "$v sentence(s)" }
            ) { v ->
                prefs.prefetch = v
            }
            sliderRow(
                performanceCard, "Synthesis threads", 1,
                Runtime.getRuntime().availableProcessors(), prefs.threads,
                format = { v -> "$v thread(s)" }
            ) { v ->
                prefs.threads = v
            }
            sliderRow(
                performanceCard, "Max sentence length", 80, 400, prefs.maxSentenceChars,
                format = { v -> "$v chars" }
            ) { v ->
                prefs.maxSentenceChars = v
            }
            container.addView(performanceCard)
        }

        section("PRONUNCIATION", "Settings pronunciation")
        val pronunciationCard = card()
        val rules = PronunciationRules.parse(prefs.pronunciationRules)
        pronunciationCard.addView(note(
            "Fix names and acronyms the voices mispronounce. One replacement per line as " +
                "from=to; matching is case-insensitive and literal, and an empty replacement " +
                "deletes the phrase — use that to skip recurring banners or author notes the " +
                "extractor keeps reading, such as a translator notice repeated every chapter. " +
                "Up to " + PronunciationRules.MAX_RULES + " rules."
        ))
        if (rules.isEmpty()) {
            pronunciationCard.addView(note("No rules yet."))
        } else {
            val shown = rules.take(4).joinToString("\n") { it.from + "  →  " + it.to }
            val suffix = if (rules.size > 4) "\n… and " + (rules.size - 4) + " more" else ""
            pronunciationCard.addView(TextView(this).apply {
                text = shown + suffix
                textSize = 12f
                typeface = Typeface.MONOSPACE
                setTextColor(Palette.TEXT)
                setPadding(0, dp(8), 0, 0)
            })
        }
        val pronunciationActions = actionRow()
        pronunciationActions.addView(pillButton("Edit rules", primary = true) {
            showPronunciationDialog()
        })
        if (rules.isNotEmpty()) {
            pronunciationActions.addView(pillButton("Clear rules", danger = true) {
                AlertDialog.Builder(this)
                    .setTitle("Clear pronunciation rules?")
                    .setMessage("All " + rules.size + " rule(s) will be removed.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Clear") { _, _ ->
                        prefs.pronunciationRules = ""
                        TtsOverrides.clear()
                        status.text = "Pronunciation rules cleared"
                        build()
                    }
                    .show()
            })
        }
        pronunciationCard.addView(pronunciationActions)
        container.addView(pronunciationCard)
        }

        if (page == Page.ADVANCED) {
            section("Reset")
            val resetCard = card()
            resetCard.addView(pillButton("Reset to tuned defaults", danger = false, topMarginDp = 0) {
                resetDefaults()
            })
            resetCard.addView(note(
                "Restores playback, reader appearance and performance defaults. Installed models and " +
                    "your library are not touched."
            ))
            container.addView(resetCard)
        }

        if (page == Page.PRIVACY) {
        section("DIAGNOSTICS & PRIVACY", "Settings diagnostics")
        val diagnosticsCard = card()
        val catalog = try {
            ModelCatalog.loadBundled(this)
        } catch (t: Throwable) {
            emptyList<ModelCatalog.CatalogModel>()
        }
        diagnosticsCard.addView(note(
            "Model catalog: " + catalog.size + " entr" +
                (if (catalog.size == 1) "y" else "ies") + " · " +
                (if (catalog.isEmpty()) "none" else catalog.joinToString { it.displayName }) +
                ". OTA updates are signature-checked (RSA/SHA-256) before use; the bundled copy " +
                "stays as the offline fallback."
        ))
        toggleRow(
            diagnosticsCard, "Auto-check model catalog",
            "Checks the signed OTA catalog in the background when enabled",
            prefs.modelCatalogAuto
        ) { prefs.modelCatalogAuto = it }
        diagnosticsCard.addView(pillButton(
            "Check catalog now", primary = false, contentDescription = "Check model catalog"
        ) {
            Thread({
                val status = ModelCatalog.refreshSigned(
                    this,
                    "https://raw.githubusercontent.com/vipulgote1999/NovelSpeak/main/app/assets/model_catalog.json",
                    "https://raw.githubusercontent.com/vipulgote1999/NovelSpeak/main/app/assets/model_catalog.json.sig"
                )
                runOnUiThread {
                    Toast.makeText(this, status, Toast.LENGTH_LONG).show()
                }
            }, "ns-catalog-check").start()
        })
        diagnosticsCard.addView(note(
            "Diagnostics bundles are built on-device: build/SDK/model info, a settings snapshot " +
                "with URLs, tokens and rules redacted, the event log and the last crash. Capped " +
                "at 2 MB and shared only through the app you pick."
        ))
        val diagnosticsActions = actionRow()
        diagnosticsActions.addView(pillButton(
            "Share diagnostics", primary = true, contentDescription = "Share diagnostics"
        ) {
            shareDiagnostics()
        })
        diagnosticsActions.addView(pillButton("Open privacy", contentDescription = "Open privacy") {
            openPrivacy()
        })
        diagnosticsActions.addView(pillButton(
            "Export backup", primary = false, contentDescription = "Export backup"
        ) {
            exportBackup()
        })
        diagnosticsActions.addView(pillButton(
            "Restore backup", primary = false, contentDescription = "Restore backup"
        ) {
            startBackupRestorePicker()
        })
        diagnosticsCard.addView(diagnosticsActions)
        diagnosticsCard.addView(note(
            "Export backup saves your library, reading positions and rules to Downloads as a " +
                "JSON file. It never leaves the device unless you share the file yourself. " +
                "Restore backup applies such a file after a confirmation; path-like and " +
                "unknown entries are refused."
        ))
        diagnosticsCard.addView(note(
            "No account, no analytics, no ads. The only network use is pages you open, neural " +
                "model downloads and filter-list updates."
        ))
        container.addView(diagnosticsCard)
        }

        if (page == Page.PLAYBACK) {
        section("AUDIO", "Settings audio")
        val audioCard = card()
        audioCard.addView(note(
            "Export the chapter loaded in the reader as a WAV file (24 kHz mono 16-bit, about " +
                AudioExporter.humanSize(AudioExporter.estimatedBytes(3_600_000L)) +
                " per hour). Tap Export once to start capturing playback, then again to save it."
        ))
        val audioActions = actionRow()
        audioActions.addView(pillButton(
            "Export current chapter (WAV)", primary = true, contentDescription = "Export audio"
        ) {
            exportAudio()
        })
        audioCard.addView(audioActions)
        audioCard.addView(note(
            "Capture records what actually plays, so keep playback running; the second tap saves " +
                "the file to Downloads on Android 10+. WAV is uncompressed and framework-only."
        ))
        container.addView(audioCard)
        }

        if (page == Page.PRIVACY) {
        section("PERMISSIONS & BACKGROUND")
        val permissionsCard = card()
        notificationPermissionRow(permissionsCard)
        permissionsCard.addView(divider())
        backgroundPolicyRow(permissionsCard)
        permissionsCard.addView(note(
            "NovelSpeak requests notifications only. It does not use the microphone, camera, " +
                "location or contacts, and it does not read your files. Network, wake-lock and " +
                "media-playback permissions are normal permissions granted at install time."
        ))
        container.addView(permissionsCard)
        }

        if (page == Page.PRIVACY) {
        section("AD BLOCKING")
        val adblockCard = card()
        toggleRow(
            adblockCard, "Block ads and trackers",
            "EasyList + EasyPrivacy + uBlock lists, token-indexed matcher",
            prefs.adblockEnabled
        ) { enabled ->
            prefs.adblockEnabled = enabled
            if (enabled) AdBlocker.reload()
            status.text = AdBlocker.statusText()
        }
        toggleRow(
            adblockCard, "Hide ad containers and overlays",
            "Cosmetic filters, click-layers and fake notification nags",
            prefs.adblockCosmetic
        ) { prefs.adblockCosmetic = it }
        toggleRow(
            adblockCard, "Block popups and redirects",
            "Refuse suspicious top-level ad landing domains",
            prefs.adblockPopups
        ) { prefs.adblockPopups = it }
        toggleRow(
            adblockCard, "Strip tracking parameters",
            "Apply removeparam rules to links and address-bar loads",
            prefs.adblockRemoveParams
        ) { prefs.adblockRemoveParams = it }
        adblockCard.addView(note(AdBlocker.statusText()))

        val adblockActions = actionRow()
        adblockActions.addView(pillButton("Update lists", primary = true) {
            updateAdBlockLists()
        })
        adblockActions.addView(pillButton("Self-test") {
            status.text = AdBlockSelfTest.run()
        })
        adblockActions.addView(pillButton("Status") {
            status.text = AdBlocker.statusText()
        })
        adblockActions.addView(pillButton("Custom filters") {
            showCustomFiltersDialog()
        })
        adblockCard.addView(adblockActions)
        adblockCard.addView(note(
            "Lists: EasyList, EasyPrivacy, uBlock filters, uBlock Annoyances and uBlock " +
                "Badware. Sources and licences are in assets/adblock/NOTICE.txt. Tap “Ad” in " +
                "the browser bar to disable blocking for one site."
        ))
        container.addView(adblockCard)
        }

        // y is 0 when a page was just opened (resetScroll) and the previous offset when a
        // toggle rebuilt the same page. Apply it either way; the old `y > 0` guard left a
        // newly opened page scrolled to the hub's offset, hiding the first section.
        scroll.post { scroll.scrollTo(0, y) }
        if (entering) animatePageEntry()
    }

    private fun animatePageEntry() {
        container.animate().cancel()
        if (!MotionAndroid.animationsEnabled(this)) {
            container.alpha = 1f
            container.translationY = 0f
            return
        }
        container.alpha = 0f
        container.translationY = dp(6).toFloat()
        container.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(Motion.durationMs(Design.MOTION_FAST, 1f))
            .start()
    }

    /** Hub: one screen, four categories and About; each row navigates to a short page. */
    private fun buildHub() {
        container.addView(TextView(this).apply {
            text = "Reading, voice and privacy — grouped so common changes stay one tap away."
            textSize = 13f
            setTextColor(Palette.TEXT_SECONDARY)
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(dp(4), dp(6), dp(4), dp(10))
        })

        section("READING")
        hubRow("Reading aloud", engineSummary() + " · " + shortVoiceLabel(), Page.ENGINE, mark = "R")
        hubRow("Reading & display", readingSummary(), Page.READING, mark = "Aa")

        section("VOICE & PLAYBACK")
        hubRow("Voices & previews", voiceSummary(), Page.VOICES, mark = "V")
        hubRow(
            "Playback & sleep",
            "%.2f× speed · ".format(prefs.speed) +
                if (prefs.sleepTimerMinutes > 0) prefs.sleepTimerMinutes.toString() + " min sleep" else "sleep off",
            Page.PLAYBACK,
            mark = "P"
        )

        section("STORY")
        val castCard = card()
        toggleRow(
            castCard,
            "Story cast",
            storyCastSummary(),
            prefs.storyCast
        ) { on ->
            prefs.storyCast = on
            status.text = if (on) {
                "Story cast on · tap Cast in the reader"
            } else {
                "Story cast off · narrator only"
            }
            build()
        }
        castCard.addView(note(
            "Tap Cast in the player to analyse the current chapter. The author's words are " +
                "preserved; only speaker labels and voices are added."
        ))
        container.addView(castCard)

        section("PRIVACY & APP")
        hubRow("Privacy & data", privacySummary(), Page.PRIVACY, mark = "S")
        hubRow("Advanced", advancedSummary(), Page.ADVANCED, mark = "A")
        hubRow(
            "About NovelSpeak",
            "Privacy, licences and version",
            onClick = { startActivity(Intent(this, AboutPrivacyActivity::class.java)) },
            mark = "i"
        )

        container.addView(TextView(this).apply {
            text = "Changes are saved instantly."
            textSize = 11.5f
            setTextColor(Palette.FAINT)
            setPadding(dp(4), dp(18), dp(4), 0)
        })
    }

    private fun hubRow(
        title: String,
        subtitle: String,
        target: Page? = null,
        onClick: (() -> Unit)? = null,
        mark: String = ""
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ripple(Palette.SURFACE, 18)
            setPadding(dp(16), dp(14), dp(12), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
            isClickable = true
            isFocusable = true
            contentDescription = title
            setOnClickListener {
                if (target != null) openPage(target) else onClick?.invoke()
            }
        }
        if (mark.isNotEmpty() && resources.configuration.fontScale < 1.5f) {
            row.addView(TextView(this).apply {
                text = mark
                textSize = 13f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(Palette.ACCENT)
                gravity = Gravity.CENTER
                background = rounded(Palette.SURFACE_HIGH, 12)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginEnd = dp(12) })
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(TextView(this).apply {
            text = title
            textSize = 15.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Palette.TEXT)
        })
        texts.addView(TextView(this).apply {
            text = subtitle
            textSize = 12f
            setTextColor(Palette.MUTED)
            setPadding(0, dp(3), 0, 0)
            maxLines = if (resources.configuration.fontScale >= 1.5f) 2 else 1
        })
        row.addView(texts)
        row.addView(TextView(this).apply {
            text = "›"
            textSize = 20f
            setTextColor(Palette.FAINT)
            gravity = Gravity.CENTER
            setPadding(dp(8), 0, dp(4), 0)
        })
        container.addView(row)
    }

    private fun engineSummary(): String {
        if (prefs.engine == Prefs.ENGINE_SHERPA) {
            val model = ModelManager.model(prefs.modelId)?.label ?: "Neural"
            return "Neural · " + model.substringBefore(" (")
        }
        return "Android system TTS"
    }

    private fun shortVoiceLabel(): String {
        val label = currentVoiceLabelText()
        return label.substringAfter(" · ", label)
    }

    private fun voiceSummary(): String = currentVoiceLabelText()

    private fun storyCastSummary(): String =
        if (prefs.storyCast) "On · narrator + character voices"
        else "Off · one narrator voice"

    private fun readingSummary(): String {
        val theme = prefs.readerTheme.replaceFirstChar { it.uppercase() }
        val family = when (prefs.readerFontFamily) {
            "sans" -> "Sans"
            "dyslexic" -> "Dyslexic"
            else -> "Serif"
        }
        return theme + " · " + family + " · " + prefs.readerFontScale + "%"
    }

    private fun privacySummary(): String =
        (if (prefs.adblockEnabled) "Ads blocked" else "Ads off") + " · local only"

    private fun advancedSummary(): String =
        prefs.threads.toString() + " threads · NNAPI " + (if (prefs.nnapi) "on" else "off")

    private fun openPage(target: Page) {
        if (target == page) return
        pageStack.addLast(page)
        page = target
        resetScroll = true
        build()
    }

    private fun goBack() {
        if (page == Page.HUB || pageStack.isEmpty()) {
            finish()
            return
        }
        page = pageStack.removeLast()
        resetScroll = true
        build()
    }

    override fun onBackPressed() {
        if (page == Page.HUB) {
            super.onBackPressed()
        } else {
            goBack()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(KEY_PAGE, page.name)
        outState.putStringArrayList(KEY_STACK, ArrayList(pageStack.map { it.name }))
        super.onSaveInstanceState(outState)
    }

    /** Advanced: destructive reset moved off the global footer. */
    private fun resetDefaults() {
        prefs.speed = 1.0f
        prefs.prefetch = 4
        prefs.threads = 4
        prefs.nnapi = false
        prefs.maxSentenceChars = Prefs.DEFAULT_MAX_CHARS
        prefs.highlight = true
        prefs.autoScroll = true
        prefs.readerMode = true
        prefs.readerFontScale = 100
        prefs.readerFontFamily = "serif"
        prefs.readerTheme = "dark"
        prefs.readerLineHeight = 170
        prefs.readerWidthPx = 0
        prefs.readerWordHighlight = false
        prefs.ttsVolumeBoost = 1.0f
        prefs.ttsSkipSilence = false
        prefs.ttsPitch = 1.0f
        prefs.ttsSentenceGapMs = 0
        prefs.ttsRepeatSentenceTimes = 0
        prefs.recapBeforeNextChapter = false
        prefs.updateCheckEnabled = false
        UpdateChecker.cancel(this)
        prefs.sleepTimerMinutes = 0
        prefs.modelCatalogAuto = true
        status.text = "Defaults restored"
        build()
    }

    private fun selectEngine(sherpa: Boolean) {
        prefs.engine = if (sherpa) Prefs.ENGINE_SHERPA else Prefs.ENGINE_SYSTEM
        NovelSpeakApp.instance.reader.invalidateEngine()
        status.text = if (sherpa) "Neural engine selected" else "System TTS selected"
        build()
    }

    private fun modelBlock(m: ModelManager.Model): View {
        val block = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, dp(10))
        }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(TextView(this).apply {
            text = m.label
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Palette.TEXT)
        })
        texts.addView(TextView(this).apply {
            text = "${m.sizeMb} MB · ${m.sha256.take(8)}…"
            textSize = 12f
            setTextColor(Palette.MUTED)
            setPadding(0, dp(2), 0, 0)
        })
        top.addView(texts)
        val installed = ModelManager.isInstalled(this, m.id)
        val active = prefs.modelId == m.id
        if (installed && active) {
            top.addView(TextView(this).apply {
                text = "ACTIVE"
                textSize = 10f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(Palette.ACCENT)
                background = rounded(Palette.SURFACE_HIGH, 8)
                setPadding(dp(8), dp(3), dp(8), dp(3))
            })
        }
        block.addView(top)

        val actions = actionRow(topPaddingDp = 0)
        if (installed) {
            if (!active) {
                actions.addView(pillButton("Use", primary = true) {
                    prefs.modelId = m.id
                    NovelSpeakApp.instance.reader.invalidateEngine()
                    status.text = "Active model: ${m.label}"
                    build()
                })
            }
            actions.addView(pillButton("Delete", danger = true) {
                AlertDialog.Builder(this)
                    .setTitle("Delete ${m.label}?")
                    .setMessage(
                        "The model files (${m.sizeMb} MB) will be removed. " +
                            "Nothing else is affected; you can install it again later."
                    )
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete") { _, _ ->
                        ModelManager.delete(this, m.id)
                        if (prefs.modelId == m.id) {
                            prefs.modelId = ModelManager.preferredNeuralModel(this)
                            NovelSpeakApp.instance.reader.invalidateEngine()
                        }
                        status.text = "Deleted ${m.label}"
                        build()
                    }
                    .show()
            })
        } else if (installing && installModelId == m.id) {
            actions.addView(pillButton("Installing…", primary = true) { })
        } else {
            actions.addView(pillButton("Install", primary = true) {
                downloadModel(m)
            })
        }
        block.addView(actions)

        // Inline progress for this model: determinate while downloading, indeterminate while
        // verifying/extracting (bzip2 reports no byte total for those phases).
        if (installing && installModelId == m.id) {
            val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progress = installPct.coerceIn(0, 100)
                isIndeterminate = installPct < 0
                progressTintList = ColorStateList.valueOf(Palette.ACCENT)
                progressBackgroundTintList = ColorStateList.valueOf(Palette.SURFACE_HIGH)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(6)
                ).apply { topMargin = dp(10) }
            }
            val label = TextView(this).apply {
                text = installStatusText()
                textSize = 11.5f
                setTextColor(Palette.MUTED)
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, dp(6), 0, dp(2))
            }
            block.addView(bar)
            block.addView(label)
            activeBar = bar
            activeBarLabel = label
        }
        return block
    }

    /** One line under the inline bar: download percent (or phase text) plus elapsed time. */
    private fun installStatusText(): String {
        val phase = if (installPct >= 0) "Downloading $installPct%" else installPhase.ifEmpty { "Preparing…" }
        val s = ((System.currentTimeMillis() - installStartedAt) / 1000).toInt().coerceAtLeast(0)
        val ss = s % 60
        val clock = (s / 60).toString() + ":" + if (ss < 10) "0$ss" else ss.toString()
        return phase + "  \u00b7  " + clock
    }

    /** Repaints the live inline bar without rebuilding the page. */
    private fun updateInstallProgress() {
        val bar = activeBar ?: return
        bar.isIndeterminate = installPct < 0
        if (installPct >= 0) bar.progress = installPct.coerceIn(0, 100)
        activeBarLabel?.text = installStatusText()
    }

    private fun section(title: String, accessibilityLabel: String? = null) {
        container.addView(TextView(this).apply {
            text = title.uppercase()
            textSize = 11f
            letterSpacing = 0.08f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Palette.MUTED)
            setPadding(dp(4), dp(20), 0, dp(8))
            if (accessibilityLabel != null) contentDescription = accessibilityLabel
        })
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(Palette.SURFACE, 18)
        setPadding(dp(14), dp(8), dp(14), dp(8))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    private fun divider(): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(1)
        ).apply { setMargins(0, dp(2), 0, dp(2)) }
        setBackgroundColor(Palette.BORDER)
    }

    private fun note(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 12f
        setTextColor(Palette.MUTED)
        setPadding(0, dp(8), 0, 0)
    }

    /**
     * [format] is display-only. The change listener is attached after the initial progress is
     * set, so building the screen never writes a slider value back to prefs.
     *
     * The old single callback ran during build() to produce the initial label, which meant
     * opening Settings wrote every slider value back to prefs. That silently clamped a saved
     * 3.0x speed to the 2.0x fallback whenever the engine was not prepared yet.
     */
    private fun sliderRow(
        parent: LinearLayout,
        label: String,
        min: Int,
        max: Int,
        value: Int,
        format: (Int) -> String,
        onChange: (Int) -> Unit
    ) {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(this).apply {
            text = label
            textSize = 13f
            setTextColor(Palette.TEXT)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val valueView = TextView(this).apply {
            text = format(value)
            textSize = 13f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Palette.ACCENT)
            gravity = Gravity.END
        }
        titleRow.addView(title)
        titleRow.addView(valueView)
        wrap.addView(titleRow)
        wrap.addView(SeekBar(this).apply {
            this.max = max - min
            progress = (value - min).coerceIn(0, max - min)
            progressTintList = ColorStateList.valueOf(Palette.ACCENT)
            thumbTintList = ColorStateList.valueOf(Palette.ACCENT)
            progressBackgroundTintList = ColorStateList.valueOf(Palette.BORDER)
            splitTrack = false
            setPadding(dp(12), dp(2), dp(12), 0)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = p + min
                    valueView.text = format(v)
                    onChange(v)
                }

                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        })
        parent.addView(wrap)
    }

    private fun toggleRow(
        parent: LinearLayout,
        title: String,
        subtitle: String,
        checked: Boolean,
        onChange: (Boolean) -> Unit
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(8), dp(4), dp(8))
            minimumHeight = dp(56)
            isClickable = true
            isFocusable = true
            background = ripple(Palette.SURFACE_HIGH, 12)
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(TextView(this).apply {
            text = title
            textSize = 13f
            setTextColor(Palette.TEXT)
        })
        texts.addView(TextView(this).apply {
            text = subtitle
            textSize = 11f
            setTextColor(Palette.MUTED)
            setPadding(0, dp(1), 0, 0)
        })
        row.addView(texts)
        val sw = Switch(this).apply {
            isChecked = checked
            showText = false
            thumbTintList = switchThumbColors()
            trackTintList = switchTrackColors()
            contentDescription = title + ", " + (if (checked) "on" else "off")
            setOnCheckedChangeListener { _, b ->
                contentDescription = title + ", " + (if (b) "on" else "off")
                onChange(b)
            }
        }
        row.addView(sw)
        row.setOnClickListener { sw.toggle() }
        parent.addView(row)
    }

    private fun switchThumbColors(): ColorStateList = ColorStateList(
        arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
        intArrayOf(Palette.ACCENT, Palette.TEXT_SECONDARY)
    )

    private fun switchTrackColors(): ColorStateList = ColorStateList(
        arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
        // The off track was BORDER, which vanishes into the card; a slate tone still reads as
        // an interactive track next to the raised thumb.
        intArrayOf(Palette.SWITCH_ON_TRACK, Palette.SWITCH_OFF_TRACK)
    )

    /**
     * Horizontal at normal text, vertical at 1.5x/2x. A three-pill row otherwise squeezes its
     * last button into a one-letter-wide column on the Privacy page.
     */
    private fun actionRow(topPaddingDp: Int = 8): LinearLayout = LinearLayout(this).apply {
        orientation = if (resources.configuration.fontScale >= 1.5f) {
            LinearLayout.VERTICAL
        } else {
            LinearLayout.HORIZONTAL
        }
        setPadding(0, dp(topPaddingDp), 0, dp(4))
    }

    private fun pillButton(
        label: String,
        primary: Boolean = false,
        danger: Boolean = false,
        topMarginDp: Int = 0,
        contentDescription: String? = null,
        onClick: () -> Unit
    ): TextView = TextView(this).apply {
        text = label
        contentDescription?.let { this.contentDescription = it }
        textSize = 12f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gravity = Gravity.CENTER
        setTextColor(
            when {
                primary -> Palette.BG
                danger -> Palette.RED
                else -> Palette.TEXT
            }
        )
        background = ripple(
            if (primary) Palette.ACCENT else Palette.SURFACE_HIGH, 12
        )
        setPadding(dp(14), dp(8), dp(14), dp(8))
        minimumHeight = dp(Design.DENSE_TOUCH_DP)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            marginEnd = dp(8)
            topMargin = dp(topMarginDp + if (resources.configuration.fontScale >= 1.5f) 4 else 0)
        }
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    /**
     * Voices a model exposes. Mirrors [SherpaEngine.voices] so the picker never offers a speaker
     * index the engine does not support and never shows another family's voices.
     */
    private fun voicesForModel(model: ModelManager.Model): List<Pair<String, String>> =
        when (model.family) {
            "pocket" -> listOf("" to "Default narrator (bria clip)")
            "zipvoice" -> listOf("" to "Cloned narrator (reference clip + transcript)")
            "supertonic" -> VoiceCatalog.SUPERTONIC.map { it.id to it.label }
            "vocoder" -> emptyList()
            else -> VoiceCatalog.KOKORO.map { it.id to it.label }
        }

    private fun modelDisplayName(model: ModelManager.Model): String = when (model.family) {
        "pocket" -> "Pocket"
        "zipvoice" -> "ZipVoice"
        "supertonic" -> "Supertonic"
        else -> "Kokoro"
    }

    private fun currentVoices(): List<Pair<String, String>> {
        if (prefs.engine != Prefs.ENGINE_SHERPA) return systemVoices
        val model = ModelManager.model(prefs.modelId) ?: return emptyList()
        return voicesForModel(model)
    }

    private fun currentVoiceId(): String =
        when {
            prefs.engine != Prefs.ENGINE_SHERPA -> prefs.systemVoice
            prefs.modelId == Prefs.MODEL_POCKET || prefs.modelId == Prefs.MODEL_ZIPVOICE -> ""
            ModelManager.model(prefs.modelId)?.family == "supertonic" ->
                prefs.supertonicStyle.toString()
            else -> prefs.kokoroSid.toString()
        }

    private fun currentVoiceLabelText(): String {
        if (prefs.engine != Prefs.ENGINE_SHERPA) {
            return prefs.systemVoiceLabel.ifEmpty { "Device default" }
        }
        return when (ModelManager.model(prefs.modelId)?.family) {
            "pocket" -> "Pocket · cloned narrator"
            "zipvoice" -> "ZipVoice · cloned narrator"
            "supertonic" -> "Supertonic · " + VoiceCatalog.label(
                "supertonic", prefs.supertonicStyle.toString()
            )
            else -> "Kokoro · " + VoiceCatalog.label("kokoro", prefs.kokoroSid.toString())
        }
    }

    private fun addVoiceRow(card: LinearLayout, id: String, label: String) {
        val row = ChoiceRow(
            title = label,
            subtitle = null,
            checked = id == currentVoiceId(),
            onPreview = { previewVoice(id, label) },
            onClick = {
                applyVoice(id)
                voiceRows.forEach { it.setChecked(it.tag == id) }
                status.text = "Voice: " + label
            }
        )
        row.tag = id
        voiceRows.add(row)
        card.addView(row)
    }

    private fun addOnDevicePreviewRow(
        card: LinearLayout,
        modelId: String,
        voiceId: String,
        label: String,
        modelLabel: String
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(4), dp(8))
            background = ripple(Palette.SURFACE_HIGH, 12)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
            setOnClickListener { previewOnDevice(modelId, voiceId, label) }
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(TextView(this).apply {
            text = label
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Palette.TEXT)
        })
        texts.addView(TextView(this).apply {
            text = modelLabel + " · offline sample"
            textSize = 11.5f
            setTextColor(Palette.MUTED)
            setPadding(0, dp(2), 0, 0)
        })
        row.addView(texts)
        row.addView(TextView(this).apply {
            text = "▶"
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(Palette.ACCENT)
            background = ripple(Palette.SURFACE, 22, oval = true)
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            contentDescription = "Preview on-device voice " + label
            isClickable = true
            isFocusable = true
            setOnClickListener { previewOnDevice(modelId, voiceId, label) }
        })
        card.addView(row)
    }

    private fun previewOnDevice(modelId: String, voiceId: String, label: String) {
        if (!ModelManager.isInstalled(this, modelId)) {
            status.text = "Install " + modelId + " before previewing it"
            Toast.makeText(this, "Install the model first", Toast.LENGTH_SHORT).show()
            return
        }
        preview.previewNeural(modelId, voiceId, label) { msg ->
            runOnUiThread { status.text = msg }
        }
    }

    private fun previewVoice(id: String, label: String) {
        if (prefs.engine == Prefs.ENGINE_SHERPA &&
            !ModelManager.isInstalled(this, prefs.modelId)
        ) {
            status.text = "Install the neural model before previewing its voices"
            Toast.makeText(this, "Install the model first", Toast.LENGTH_SHORT).show()
            return
        }
        val onStatus: (String) -> Unit = { msg -> runOnUiThread { status.text = msg } }
        if (prefs.engine == Prefs.ENGINE_SHERPA) {
            preview.previewNeural(prefs.modelId, id, label, onStatus)
        } else {
            preview.previewSystem(id, label, onStatus)
        }
    }

    /** Loads installed system voices once; the list is rebuilt when ready. */
    private fun loadSystemVoices() {
        if (systemVoicesLoading || systemVoicesLoaded) return
        systemVoicesLoading = true
        var created: TextToSpeech? = null
        created = TextToSpeech(this) { status ->
            var list: List<Pair<String, String>> = emptyList()
            if (status == TextToSpeech.SUCCESS) {
                list = try {
                    (created?.voices ?: emptySet())
                        .filter { it.locale != null }
                        .sortedWith(compareBy({ it.locale.toLanguageTag() }, { it.name }))
                        .map { it.name to (it.locale.displayName + " · " + it.name) }
                } catch (t: Throwable) {
                    emptyList()
                }
            }
            try { created?.shutdown() } catch (t: Throwable) { }
            ui.post {
                allSystemVoices = if (list.isEmpty()) emptyList()
                    else listOf("" to "Device default") + list
                // Google TTS can expose 400+ voices; rendering all rows would stall the page.
                // Show a device-language/English-first shortlist and offer a full picker.
                val deviceLang = java.util.Locale.getDefault().language
                val preferred = list.filter {
                    it.second.lowercase().startsWith(java.util.Locale.getDefault().displayName.lowercase())
                        || it.second.lowercase().contains("english")
                }
                val shortlist = (preferred + list.filter { it !in preferred }).take(20)
                systemVoices = if (shortlist.isEmpty()) emptyList()
                    else listOf("" to "Device default") + shortlist
                systemVoicesLoaded = true
                systemVoicesLoading = false
                if (!isFinishing && !isDestroyed) build()
            }
        }
    }

    private fun showAllVoicesDialog() {
        val labels = allSystemVoices.map { it.second }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("System voices (" + (labels.size - 1) + ")")
            .setItems(labels) { _, which ->
                val (id, label) = allSystemVoices[which]
                applyVoice(id)
                voiceRows.forEach { it.setChecked(it.tag == id) }
                status.text = "Voice: " + label
                previewVoice(id, label)
                build()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    // ---- voice cloning (Pocket / ZipVoice reference clips) ----

    private fun addCloneCard(card: LinearLayout, model: ModelManager.Model) {
        val custom = prefs.pocketVoicePath
        val customName = if (custom.isEmpty()) null else java.io.File(custom).name
        card.addView(note(
            "Clone a voice from your own clip: reference is " +
                (customName?.let { "your clip ($it)" } ?: "the bundled sample voice") +
                ". Only record or import a voice you have permission to clone; clips " +
                "stay in this app's private storage. At least a few seconds of clear " +
                "speech are needed; the clip is cleaned up on-device before use."
        ))
        val cloneActions = actionRow()
        cloneActions.addView(pillButton(
            "Import clip (.wav)", primary = true, contentDescription = "Import reference clip"
        ) {
            startCloneImport()
        })
        cloneActions.addView(pillButton(
            if (cloneRecording) "Stop recording" else "Record clip (30s)",
            primary = false, contentDescription = "Record reference clip"
        ) {
            toggleCloneRecording()
        })
        card.addView(cloneActions)
        if (model.family == "zipvoice") {
            card.addView(note(
                "ZipVoice also needs the clip's verbatim transcript (what is actually said, " +
                    "word for word). Without it, cloning cannot start."
            ))
            card.addView(pillButton(
                "Edit transcript", primary = false, contentDescription = "Edit ZipVoice transcript"
            ) {
                showTranscriptEditor()
            })
        }
        if (custom.isNotEmpty()) {
            card.addView(pillButton(
                "Clear custom clip", danger = true, contentDescription = "Clear custom clip"
            ) {
                prefs.pocketVoicePath = ""
                NovelSpeakApp.instance.reader.invalidateEngine()
                status.text = "Custom clip cleared — back to the bundled sample voice"
                Toast.makeText(this, status.text, Toast.LENGTH_SHORT).show()
                build()
            })
        }
    }

    private fun startCloneImport() {
        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/*"
        }
        try {
            startActivityForResult(pick, REQ_CLONE_IMPORT)
        } catch (t: Throwable) {
            Toast.makeText(this, "No file picker available", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        if (requestCode == REQ_BACKUP_IMPORT) {
            data?.data?.let { startBackupRestore(it) }
            return
        }
        if (requestCode != REQ_CLONE_IMPORT) return
        val uri = data?.data ?: return
        Thread({
            val dir = java.io.File(filesDir, "clones").apply { mkdirs() }
            val dest = java.io.File(dir, "reference.wav")
            val copied = copyClipBounded(uri, dest)
            val inspection = if (copied) CloneClip.inspect(dest) else null
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (!copied) {
                    dest.delete()
                    status.text = "Clip is larger than 10 MB — import a shorter WAV"
                } else if (inspection != null && inspection.valid) {
                    applyImportedClip(dest, "Imported")
                } else {
                    dest.delete()
                    status.text = inspection?.reason ?: "Could not read that clip"
                }
                Toast.makeText(this, status.text, Toast.LENGTH_LONG).show()
                build()
            }
        }, "ns-clone-import").start()
    }

    /** Streams at most [CloneClip.MAX_CLIP_BYTES] from [uri] into [dest]; false when over. */
    private fun copyClipBounded(uri: Uri, dest: java.io.File): Boolean {
        return try {
            val input = contentResolver.openInputStream(uri) ?: return false
            var total = 0L
            var ok = true
            input.use { ins ->
                dest.outputStream().use { out ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        val n = ins.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > CloneClip.MAX_CLIP_BYTES) {
                            ok = false
                            break
                        }
                        out.write(buffer, 0, n)
                    }
                }
            }
            ok
        } catch (t: Throwable) {
            DiagLog.exception(this, "clone import copy failed", t)
            false
        }
    }

    private fun applyImportedClip(file: java.io.File, sourceLabel: String) {
        prefs.pocketVoicePath = file.absolutePath
        NovelSpeakApp.instance.reader.invalidateEngine()
        status.text = "$sourceLabel clip saved — it applies the next time the model prepares"
    }

    private fun showTranscriptEditor() {
        val input = EditText(this).apply {
            setText(prefs.zipVoiceTranscript)
            hint = "Type exactly what the clip says…"
            textSize = 14f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 3
            maxLines = 6
            contentDescription = "ZipVoice transcript"
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        wrap.addView(TextView(this).apply {
            text = "Verbatim transcript of your reference clip for ZipVoice. Words must " +
                "match the audio; punctuation is fine to approximate."
            textSize = 12f
            setTextColor(Palette.MUTED)
        })
        wrap.addView(input, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })
        AlertDialog.Builder(this)
            .setTitle("ZipVoice transcript")
            .setView(wrap)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                prefs.zipVoiceTranscript = input.text.toString().trim()
                status.text = "Transcript saved"
                Toast.makeText(this, "Transcript saved", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun toggleCloneRecording() {
        if (cloneRecording) {
            finishCloneRecording(save = true)
            return
        }
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            startCloneRecording()
        } else {
            requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), REQ_CLONE_RECORD)
        }
    }

    private fun startCloneRecording() {
        var recorder: AudioRecord? = null
        var rate = 0
        for (candidate in intArrayOf(24000, 16000, 44100, 8000)) {
            val min = AudioRecord.getMinBufferSize(
                candidate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            if (min <= 0) continue
            val attempt = try {
                AudioRecord(
                    MediaRecorder.AudioSource.MIC, candidate,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, min * 2
                )
            } catch (t: Throwable) {
                null
            }
            if (attempt != null && attempt.state == AudioRecord.STATE_INITIALIZED) {
                recorder = attempt
                rate = candidate
                break
            }
            attempt?.release()
        }
        val mic = recorder
        if (mic == null) {
            status.text = "Recording is not supported on this device — import a clip instead"
            Toast.makeText(this, status.text, Toast.LENGTH_LONG).show()
            return
        }
        cloneRecorder = mic
        cloneRecordRate = rate
        cloneBuffer = FloatArray(rate * 30)
        cloneBufferCount = 0
        cloneRecording = true
        status.text = "Recording… tap Stop when done (max 30 seconds)"
        build()
        cloneRecordThread = Thread({
            val chunk = ShortArray(4096)
            try {
                mic.startRecording()
                while (cloneRecording) {
                    val n = mic.read(chunk, 0, chunk.size)
                    if (n > 0) {
                        val room = cloneBuffer.size - cloneBufferCount
                        val take = minOf(n, room)
                        for (i in 0 until take) {
                            cloneBuffer[cloneBufferCount + i] = chunk[i] / 32768f
                        }
                        cloneBufferCount += take
                        if (room <= take) break
                    }
                }
            } catch (t: Throwable) {
                DiagLog.exception(this, "clone recording failed", t)
            } finally {
                try { mic.stop() } catch (ignored: Throwable) { }
                mic.release()
                cloneRecorder = null
            }
            val save = cloneRecordingSave
            val samples = cloneBuffer.copyOf(cloneBufferCount)
            val usedRate = cloneRecordRate
            cloneRecording = false
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (save && samples.isNotEmpty()) {
                    val dir = java.io.File(filesDir, "clones").apply { mkdirs() }
                    val dest = java.io.File(dir, "recording.wav")
                    dest.writeBytes(CloneClip.wavBytes(samples, usedRate))
                    val inspection = CloneClip.inspect(dest)
                    if (inspection.valid) {
                        applyImportedClip(dest, "Recorded")
                    } else {
                        dest.delete()
                        status.text = inspection.reason
                    }
                } else {
                    status.text = "Recording discarded"
                }
                Toast.makeText(this, status.text, Toast.LENGTH_LONG).show()
                build()
            }
        }, "ns-clone-record").apply { isDaemon = true; start() }
    }

    @Volatile private var cloneRecordingSave = true

    private fun finishCloneRecording(save: Boolean) {
        cloneRecordingSave = save
        cloneRecording = false
        status.text = if (save) "Saving clip…" else "Recording discarded"
        build()
    }

    override fun onPause() {
        if (cloneRecording) finishCloneRecording(save = false)
        super.onPause()
    }

    private fun applyVoice(id: String) {
        when {
            prefs.engine != Prefs.ENGINE_SHERPA -> {
                prefs.systemVoice = id
                prefs.systemVoiceLabel = if (id.isEmpty()) "Device default"
                    else systemVoices.firstOrNull { it.first == id }?.second ?: id
            }
            prefs.modelId == Prefs.MODEL_POCKET || prefs.modelId == Prefs.MODEL_ZIPVOICE ->
                prefs.pocketVoicePath = ""
            ModelManager.model(prefs.modelId)?.family == "supertonic" ->
                id.toIntOrNull()?.let { prefs.supertonicStyle = it }
            else -> id.toIntOrNull()?.let { prefs.kokoroSid = it }
        }
        // Update the live engine's voice and discard prerendered audio; do not reload the model.
        NovelSpeakApp.instance.reader.setVoice(id)
    }

    private fun downloadModel(m: ModelManager.Model) {
        if (installing) {
            Toast.makeText(this, "An install is already running", Toast.LENGTH_SHORT).show()
            return
        }
        // Deceptive Behavior policy 3.2: prompt and disclose the download size before any
        // additional app resource is fetched. The size is also shown on the model card, but
        // the confirmation makes the network transfer an explicit, informed action.
        AlertDialog.Builder(this)
            .setTitle("Download ${m.label}?")
            .setMessage(
                "This downloads ${m.sizeMb} MB from GitHub and unpacks about " +
                    "${m.unpackedMb} MB into this app's private storage. The archive is " +
                    "verified with SHA-256 before use. Mobile data charges may apply.\n\n" +
                    "Model licence: Apache-2.0 (upstream model card)."
            )
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Download") { _, _ -> startDownload(m) }
            .show()
    }

    private fun startDownload(m: ModelManager.Model) {
        if (installing) {
            Toast.makeText(this, "An install is already running", Toast.LENGTH_SHORT).show()
            return
        }
        installing = true
        installModelId = m.id
        installPct = -1
        installPhase = "Starting…"
        lastMessage = "Starting ${m.label}…"
        installStartedAt = System.currentTimeMillis()
        status.text = lastMessage
        build()
        DiagLog.line(this, "ui install tap model=${m.id}")

        // Long download + single-threaded bzip2 decode: keep CPU and screen alive so the install
        // cannot be suspended when the screen times out.
        try {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "novelspeak:model-install").apply {
                setReferenceCounted(false)
                acquire(20 * 60 * 1000L)
            }
        } catch (e: Throwable) {
        }
        startTicker()

        Thread {
            var lastUiUpdate = 0L
            val ok = ModelManager.install(this, m) { pct, msg ->
                lastMessage = if (pct >= 0) "Downloading ${m.label}: $msg" else "${m.label}: $msg"
                installPct = pct
                installPhase = msg
                val now = System.currentTimeMillis()
                if (now - lastUiUpdate > 200) {
                    lastUiUpdate = now
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        updateInstallProgress()
                        status.text = withElapsed(lastMessage)
                    }
                }
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) {
                    stopInstallUi()
                    return@runOnUiThread
                }
                stopInstallUi()
                DiagLog.line(this, "ui install result ok=$ok last=\"${lastMessage.take(160)}\"")
                if (ok) {
                    prefs.modelId = m.id
                    prefs.engine = Prefs.ENGINE_SHERPA
                    NovelSpeakApp.instance.reader.invalidateEngine()
                    status.text = "Installed ${m.label} — active"
                    build()
                } else {
                    status.text = lastMessage.ifEmpty { "Install failed" }
                    build()
                }
            }
        }.start()
    }

    private fun showCustomFiltersDialog() {
        val input = EditText(this).apply {
            setText(AdBlocker.userFilters())
            hint = "example.com##.ad-box"
            textSize = 13f
            setTextColor(Palette.TEXT)
            setHintTextColor(Palette.MUTED)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 8
            gravity = Gravity.TOP or Gravity.START
        }
        val scroll = ScrollView(this).apply {
            addView(input)
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        AlertDialog.Builder(this)
            .setTitle("Custom filters")
            .setMessage("One filter per line. Stored on this device and applied after Save.")
            .setView(scroll)
            .setPositiveButton("Save") { _, _ ->
                if (AdBlocker.saveUserFilters(input.text.toString())) {
                    status.text = "Custom filters saved"
                } else {
                    status.text = "Could not save custom filters"
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun updateAdBlockLists() {
        if (adblockUpdating) {
            Toast.makeText(this, "A list update is already running", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Update filter lists?")
            .setMessage(
                "This downloads about 5 MB of EasyList and uBlock Origin filter lists over " +
                    "the network. Mobile data charges may apply."
            )
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Update") { _, _ -> startAdBlockUpdate() }
            .show()
    }

    private fun startAdBlockUpdate() {
        if (adblockUpdating) {
            Toast.makeText(this, "A list update is already running", Toast.LENGTH_SHORT).show()
            return
        }
        adblockUpdating = true
        status.text = "Updating filter lists…"
        Thread {
            val ok = AdBlocker.updateLists(this) { msg ->
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) status.text = msg
                }
            }
            runOnUiThread {
                adblockUpdating = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                status.text = AdBlocker.statusText()
                Toast.makeText(
                    this,
                    if (ok) "Filter lists updated" else "List update failed — using bundled lists",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }.start()
    }

    private fun withElapsed(msg: String): String {
        if (!installing) return msg
        val s = ((System.currentTimeMillis() - installStartedAt) / 1000).toInt()
        val mm = s / 60
        val ss = s % 60
        return msg + "  ·  " + mm + ":" + if (ss < 10) "0$ss" else ss.toString()
    }

    private fun startTicker() {
        stopTicker()
        val r = object : Runnable {
            override fun run() {
                if (!installing) return
                if (isFinishing || isDestroyed) {
                    stopInstallUi()
                    return
                }
                status.text = withElapsed(lastMessage)
                // Keep the inline bar's elapsed clock moving between progress callbacks.
                updateInstallProgress()
                ui.postDelayed(this, 1000)
            }
        }
        ticker = r
        ui.postDelayed(r, 1000)
    }

    private fun stopTicker() {
        ticker?.let { ui.removeCallbacks(it) }
        ticker = null
    }

    private fun stopInstallUi() {
        installModelId = ""
        installPct = -1
        installPhase = ""
        activeBar = null
        activeBarLabel = null
        installing = false
        stopTicker()
        try {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } catch (e: Throwable) {
        }
        try {
            if (wake?.isHeld == true) wake?.release()
        } catch (e: Throwable) {
        }
        wake = null
    }

    override fun onDestroy() {
        if (!installing) stopInstallUi()
        preview.release()
        super.onDestroy()
    }

    private fun notificationPermissionRow(parent: LinearLayout) {
        val granted = AppPermissions.notificationsGranted(this)
        val channelOn = PlaybackService.channelEnabled(this)
        val wasAsked = AppPermissions.wasNotificationAsked(this)

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(10), dp(4), dp(10))
        }
        row.addView(TextView(this).apply {
            text = "Playback notification"
            textSize = 13f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Palette.TEXT)
        })
        row.addView(TextView(this).apply {
            text = AppPermissions.notificationStatus(this@SettingsActivity)
            textSize = 11f
            setTextColor(
                when {
                    !granted -> Palette.AMBER
                    !channelOn -> Palette.AMBER
                    else -> Palette.MUTED
                }
            )
            setPadding(0, dp(2), 0, 0)
        })
        row.addView(TextView(this).apply {
            text = "Channel: ${AppPermissions.notificationChannelStatus(this@SettingsActivity)}"
            textSize = 11f
            setTextColor(Palette.MUTED)
            setPadding(0, dp(2), 0, 0)
        })

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        when {
            !granted && !wasAsked -> actions.addView(pillButton(
                "Allow notifications",
                primary = true
            ) {
                AppPermissions.requestNotifications(this)
            })
            !granted -> actions.addView(pillButton(
                "Open notification settings",
                primary = true
            ) {
                AppPermissions.openNotificationSettings(this)
            })
            !channelOn -> actions.addView(pillButton(
                "Open channel settings",
                primary = true
            ) {
                AppPermissions.openPlaybackChannelSettings(this)
            })
            else -> actions.addView(pillButton("Manage notifications") {
                AppPermissions.openNotificationSettings(this)
            })
        }
        row.addView(actions)
        parent.addView(row)
    }

    private fun backgroundPolicyRow(parent: LinearLayout) {
        val playing = NovelSpeakApp.instance.reader.state().playing
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(10), dp(4), dp(10))
        }
        row.addView(TextView(this).apply {
            text = "Background playback"
            textSize = 13f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Palette.TEXT)
        })
        row.addView(TextView(this).apply {
            text = if (playing) {
                "Active · foreground media service is running"
            } else {
                "Ready · starts automatically when you tap Read"
            }
            textSize = 11f
            setTextColor(if (playing) Palette.ACCENT else Palette.MUTED)
            setPadding(0, dp(2), 0, 0)
        })
        row.addView(TextView(this).apply {
            text = "Media playback stays active with the screen off and exposes transport " +
                "controls on the lock screen and in the notification shade."
            textSize = 11f
            setTextColor(Palette.MUTED)
            setPadding(0, dp(2), 0, 0)
        })
        row.addView(TextView(this).apply {
            text = "If your device stops playback with the screen off, allow NovelSpeak in " +
                "system battery settings."
            textSize = 11f
            setTextColor(Palette.MUTED)
            setPadding(0, dp(4), 0, 0)
        })
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        actions.addView(pillButton("Battery settings") {
            AppPermissions.openBatterySettings(this)
        })
        row.addView(actions)
        parent.addView(row)
    }

    /** Small muted sub-heading inside a card (font family, theme, reading width). */
    private fun subLabel(parent: LinearLayout, title: String) {
        parent.addView(TextView(this).apply {
            text = title
            textSize = 12f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Palette.ACCENT)
            setPadding(0, dp(12), 0, dp(2))
        })
    }

    /** Radio-style choice group with dividers between rows. */
    private fun choiceRows(
        parent: LinearLayout,
        options: List<Pair<String, String?>>,
        checkedIndex: Int,
        onSelect: (Int) -> Unit
    ) {
        options.forEachIndexed { index, option ->
            if (index > 0) parent.addView(divider())
            parent.addView(ChoiceRow(option.first, option.second, index == checkedIndex) {
                onSelect(index)
            })
        }
    }

    /**
     * Multiline pronunciation editor (P1.2) with per-line validation and a live test preview.
     * Saving republishes the parsed table through TtsOverrides so the next spoken sentence uses
     * it immediately.
     */
    private fun showPronunciationDialog() {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        wrap.addView(TextView(this).apply {
            text = "One rule per line, from=to. Matching is case-insensitive and literal; " +
                "an empty replacement deletes the phrase (skip banners/notes repeated every chapter)."
            textSize = 12f
            setTextColor(Palette.MUTED)
        })
        val rulesInput = EditText(this).apply {
            setText(prefs.pronunciationRules)
            hint = "Shen Wei=Shen Way"
            textSize = 14f
            typeface = Typeface.MONOSPACE
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 5
            maxLines = 10
            gravity = Gravity.TOP or Gravity.START
            contentDescription = "Pronunciation rules"
            setTextColor(Palette.TEXT)
            setHintTextColor(Palette.MUTED)
            setBackgroundColor(Palette.SURFACE_HIGH)
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        wrap.addView(rulesInput, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })

        wrap.addView(TextView(this).apply {
            text = "Test preview"
            textSize = 12f
            setTextColor(Palette.MUTED)
            setPadding(0, dp(12), 0, dp(4))
        })
        val testInput = EditText(this).apply {
            setText("Shen Wei walked into the room.")
            textSize = 14f
            maxLines = 2
            contentDescription = "Pronunciation test sentence"
            setTextColor(Palette.TEXT)
            setHintTextColor(Palette.MUTED)
            setBackgroundColor(Palette.SURFACE_HIGH)
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        wrap.addView(testInput, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        val validationView = TextView(this).apply {
            textSize = 12f
            setTextColor(Palette.MUTED)
            setPadding(0, dp(8), 0, dp(2))
        }
        wrap.addView(validationView)
        val previewView = TextView(this).apply {
            textSize = 13f
            setTextColor(Palette.TEXT)
            contentDescription = "Pronunciation preview"
            setPadding(0, dp(2), 0, dp(2))
        }
        wrap.addView(previewView)

        val refresh = {
            val raw = rulesInput.text?.toString() ?: ""
            val parsed = PronunciationRules.parse(raw)
            val problem = PronunciationRules.validate(raw)
            if (problem != null) {
                validationView.text = "Fix: " + problem
                validationView.setTextColor(Palette.AMBER)
            } else if (parsed.isEmpty()) {
                validationView.text = "No rules yet — add one per line as from=to."
                validationView.setTextColor(Palette.MUTED)
            } else {
                validationView.text = parsed.size.toString() +
                    " rule(s) active · case-insensitive · longest first"
                validationView.setTextColor(Palette.ACCENT)
            }
            val sample = testInput.text?.toString()?.takeIf { it.isNotBlank() }
            previewView.text = if (sample == null) "" else "⇒ " + PronunciationRules.apply(sample, parsed)
        }
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                refresh()
            }
        }
        rulesInput.addTextChangedListener(watcher)
        testInput.addTextChangedListener(watcher)
        refresh()

        AlertDialog.Builder(this)
            .setTitle("Pronunciation rules")
            .setView(wrap)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val raw = rulesInput.text?.toString() ?: ""
                val parsed = PronunciationRules.parse(raw)
                prefs.pronunciationRules = raw
                TtsOverrides.set(PronunciationRules.toPairs(parsed))
                status.text = when {
                    PronunciationRules.validate(raw) != null ->
                        "Saved " + parsed.size + " rule(s); some lines were ignored"
                    parsed.isEmpty() -> "Pronunciation rules cleared"
                    else -> "Saved " + parsed.size + " pronunciation rule(s)"
                }
                build()
            }
            .show()
    }

    /** Build the local support bundle in the background, then hand it to the share sheet. */
    private fun shareDiagnostics() {
        if (diagnosing) {
            Toast.makeText(this, "A diagnostics bundle is already being built", Toast.LENGTH_SHORT).show()
            return
        }
        diagnosing = true
        status.text = "Building diagnostics bundle…"
        Thread {
            var built: File? = null
            var error = ""
            try {
                built = DiagnosticsBundle.build(this)
            } catch (t: Throwable) {
                error = t.message ?: t.javaClass.simpleName
                DiagLog.exception(this, "diagnostics bundle failed", t)
            }
            val file = built
            runOnUiThread {
                diagnosing = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (file == null) {
                    status.text = "Diagnostics failed: " + error
                    Toast.makeText(this, "Could not build the diagnostics bundle", Toast.LENGTH_SHORT)
                        .show()
                    return@runOnUiThread
                }
                val shared = DiagnosticsBundle.shareFile(this, file)
                val sizeKb = (file.length() + 1023L) / 1024L
                if (shared) {
                    status.text = "Diagnostics bundle ready · " + sizeKb + " KB"
                } else {
                    status.text = "Bundle saved to cache · " + sizeKb + " KB (sharing unavailable)"
                    Toast.makeText(
                        this, "Bundle saved; sharing is unavailable in this build", Toast.LENGTH_LONG
                    ).show()
                }
            }
        }.start()
    }

    private fun openPrivacy() {
        try {
            startActivity(Intent(this, AboutPrivacyActivity::class.java))
        } catch (t: Throwable) {
            DiagLog.exception(this, "open privacy failed", t)
            Toast.makeText(this, "Privacy screen unavailable in this build", Toast.LENGTH_SHORT).show()
        }
    }

    /** P1.6: the Reader owns capture/publish; Settings only surfaces the returned status. */
    private fun exportAudio() {
        val message = try {
            NovelSpeakApp.instance.reader.exportCurrentChapter()
        } catch (t: Throwable) {
            DiagLog.exception(this, "audio export failed", t)
            "Audio export failed"
        }
        status.text = message
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun startBackupRestorePicker() {
        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
        }
        try {
            startActivityForResult(pick, REQ_BACKUP_IMPORT)
        } catch (t: Throwable) {
            Toast.makeText(this, "No file picker available", Toast.LENGTH_SHORT).show()
        }
    }

    /** Reads (bounded) and decodes a picked backup on a worker thread, then confirms. */
    private fun startBackupRestore(uri: Uri) {
        Thread({
            val bytes = readBackupBytes(uri)
            val decoded = bytes?.let { BackupCodec.decode(String(it, Charsets.UTF_8)) }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (decoded == null) {
                    status.text = "That file is not a readable NovelSpeak backup"
                    Toast.makeText(this, status.text, Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                val whenText = if (decoded.createdAtEpochMs > 0) {
                    java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.US)
                        .format(java.util.Date(decoded.createdAtEpochMs))
                } else {
                    "unknown date"
                }
                AlertDialog.Builder(this)
                    .setTitle("Restore backup?")
                    .setMessage(
                        "Backup from $whenText with ${decoded.entries.size} entries. " +
                            "Restoring replaces your current settings, library, bookmarks " +
                            "and shelf with this file's contents. This cannot be undone."
                    )
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Restore") { _, _ ->
                        applyBackupRestore(decoded)
                    }
                    .show()
            }
        }, "ns-backup-restore").start()
    }

    private fun readBackupBytes(uri: Uri): ByteArray? {
        return try {
            val input = contentResolver.openInputStream(uri) ?: return null
            val out = java.io.ByteArrayOutputStream()
            input.use { ins ->
                val buffer = ByteArray(8192)
                while (true) {
                    val n = ins.read(buffer)
                    if (n < 0) break
                    if (out.size() + n > BackupCodec.MAX_DECODE_BYTES) return null
                    out.write(buffer, 0, n)
                }
            }
            out.toByteArray()
        } catch (t: Throwable) {
            DiagLog.exception(this, "backup restore read failed", t)
            null
        }
    }

    private fun applyBackupRestore(decoded: BackupCodec.Decoded) {
        val (applied, skipped) = prefs.restoreBackupEntries(decoded.entries)
        TtsOverrides.set(
            PronunciationRules.toPairs(PronunciationRules.parse(prefs.pronunciationRules))
        )
        NovelSpeakApp.instance.reader.invalidateEngine()
        status.text = "Restored $applied settings ($skipped skipped)"
        Toast.makeText(this, status.text, Toast.LENGTH_LONG).show()
        build()
    }

    /** Writes the versioned backup JSON to Downloads (API 29+), app-external dir below that. */
    private fun exportBackup() {
        val message = try {
            val created = System.currentTimeMillis()
            val body = BackupCodec.encode(1, created, prefs.snapshotEntries())
            val name = "novelspeak-backup-" + (created / 1000) + ".json"
            var saved: String? = null
            if (Build.VERSION.SDK_INT >= 29) {
                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.Downloads.DISPLAY_NAME, name)
                    put(android.provider.MediaStore.Downloads.MIME_TYPE, "application/json")
                    put(
                        android.provider.MediaStore.Downloads.RELATIVE_PATH,
                        android.os.Environment.DIRECTORY_DOWNLOADS
                    )
                    put(android.provider.MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = contentResolver.insert(
                    android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values
                )
                if (uri != null) {
                    contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(body.toByteArray(Charsets.UTF_8))
                    }
                    values.clear()
                    values.put(android.provider.MediaStore.Downloads.IS_PENDING, 0)
                    contentResolver.update(uri, values, null, null)
                    saved = "Downloads/$name"
                }
            }
            if (saved == null) {
                val dir = getExternalFilesDir(null) ?: filesDir
                java.io.File(dir, name).writeText(body, Charsets.UTF_8)
                saved = "saved $name"
            }
            "Backup saved to $saved"
        } catch (t: Throwable) {
            DiagLog.exception(this, "backup export failed", t)
            "Backup export failed"
        }
        status.text = message
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == AppPermissions.REQ_NOTIFICATIONS) {
            if (AppPermissions.notificationsGranted(this)) {
                PlaybackService.refresh(this)
            }
            build()
        } else if (requestCode == REQ_CLONE_RECORD) {
            val granted = grantResults.isNotEmpty() &&
                grantResults[0] == PackageManager.PERMISSION_GRANTED
            if (granted) {
                startCloneRecording()
            } else {
                status.text = "Microphone permission denied — import a clip instead"
                Toast.makeText(this, status.text, Toast.LENGTH_LONG).show()
                build()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (!installing && !adblockUpdating && ::container.isInitialized) {
            build()
        }
    }

    // ---- small design system ----

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
        }

    private fun oval(color: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
        }

    private fun ring(checked: Boolean): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.TRANSPARENT)
            setStroke(dp(2), if (checked) Palette.ACCENT else Palette.BORDER)
        }

    private fun ripple(color: Int, radiusDp: Int, oval: Boolean = false): RippleDrawable {
        val content = GradientDrawable().apply {
            setColor(color)
            if (oval) shape = GradientDrawable.OVAL else cornerRadius = dp(radiusDp).toFloat()
        }
        val mask = GradientDrawable().apply {
            setColor(Color.WHITE)
            if (oval) shape = GradientDrawable.OVAL else cornerRadius = dp(radiusDp).toFloat()
        }
        return RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), content, mask)
    }

    private inner class ChoiceRow(
        title: String,
        subtitle: String?,
        checked: Boolean,
        onPreview: (() -> Unit)? = null,
        onClick: () -> Unit
    ) : LinearLayout(this@SettingsActivity) {
        private val ringView = FrameLayout(this@SettingsActivity)
        private val dot = View(this@SettingsActivity)

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(10), dp(8), dp(10))
            minimumHeight = dp(56)
            background = ripple(Palette.SURFACE_HIGH, 12)
            isClickable = true
            isFocusable = true

            ringView.layoutParams = LayoutParams(dp(22), dp(22))
            ringView.background = ring(checked)
            dot.layoutParams = FrameLayout.LayoutParams(dp(10), dp(10), Gravity.CENTER)
            dot.background = oval(Palette.ACCENT)
            dot.visibility = if (checked) View.VISIBLE else View.INVISIBLE
            ringView.addView(dot)
            addView(ringView)

            val texts = LinearLayout(this@SettingsActivity).apply {
                orientation = VERTICAL
                setPadding(dp(12), 0, 0, 0)
                layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            texts.addView(TextView(this@SettingsActivity).apply {
                text = title
                textSize = 14f
                setTextColor(Palette.TEXT)
            })
            if (!subtitle.isNullOrEmpty()) {
                texts.addView(TextView(this@SettingsActivity).apply {
                    text = subtitle
                    textSize = 12f
                    setTextColor(Palette.MUTED)
                    setPadding(0, dp(2), 0, 0)
                })
            }
            addView(texts)
            if (onPreview != null) {
                addView(TextView(this@SettingsActivity).apply {
                    text = "▶"
                    textSize = 14f
                    gravity = Gravity.CENTER
                    setTextColor(Palette.ACCENT)
                    background = ripple(Palette.SURFACE, 20, oval = true)
                    layoutParams = LayoutParams(dp(40), dp(40))
                    contentDescription = "Preview " + title
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { onPreview.invoke() }
                })
            }
            setOnClickListener { onClick() }
        }

        fun setChecked(checked: Boolean) {
            ringView.background = ring(checked)
            dot.visibility = if (checked) View.VISIBLE else View.INVISIBLE
        }
    }

    companion object {
        /** Open Settings directly on one page, e.g. from the player's voice row. */
        const val EXTRA_PAGE = "settingsPage"
        const val PAGE_VOICES = "VOICES"
        const val PAGE_ENGINE = "ENGINE"
        const val REQ_CLONE_IMPORT = 47
        const val REQ_CLONE_RECORD = 48
        const val REQ_BACKUP_IMPORT = 49
    }
}

