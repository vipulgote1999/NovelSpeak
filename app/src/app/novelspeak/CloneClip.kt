package app.novelspeak

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * Validation and encoding for voice-clone reference clips (Pocket / ZipVoice).
 *
 * A reference clip is only accepted when [WavReader.readForCloning] — the exact cleanup
 * chain the engine applies (`24 kHz mono → peak-normalize → 80 Hz high-pass → trim →
 * peak-normalize`, capped at 30 s) — yields at least a few seconds of speech. Anything
 * else (non-WAV containers, silence, oversized files) is rejected with a user-facing reason
 * *before* it can become the reference voice, so a bad import can never silently degrade
 * every cloned sentence.
 *
 * Pure JVM (no Android imports) so the policy is covered by the host harness.
 */
object CloneClip {

    /** Hard cap on an imported/recorded clip file; the Settings copy loop enforces it too. */
    const val MAX_CLIP_BYTES: Int = 10 * 1024 * 1024

    /** Minimum cleaned speech a reference clip must contain to clone reliably. */
    const val MIN_CLEANED_SECONDS: Float = 2f

    data class Inspection(
        val valid: Boolean,
        val reason: String,
        /** Seconds of cleaned speech (0 when invalid). */
        val cleanedSeconds: Float = 0f
    )

    fun inspect(file: File): Inspection {
        if (!file.isFile) return Inspection(false, "Clip file is missing")
        if (file.length() > MAX_CLIP_BYTES) {
            return Inspection(false, "Clip is larger than 10 MB")
        }
        val cleaned = WavReader.readForCloning(file)
            ?: return Inspection(false, "Could not read that file as WAV audio. Choose a .wav clip.")
        val seconds = cleaned.size.toFloat() / WavReader.TARGET_RATE
        if (seconds < MIN_CLEANED_SECONDS) {
            return Inspection(
                false,
                "Clip is too short after cleanup (about ${seconds.toInt()}s of speech; " +
                    "record at least a few seconds, close to the microphone)."
            )
        }
        return Inspection(true, "", seconds)
    }

    /**
     * Canonical 44-byte WAV header + mono PCM16 little-endian samples in [-1, 1] (clamped).
     * Used for recordings so the produced file round-trips through [WavReader.parse].
     */
    fun wavBytes(samples: FloatArray, sampleRateHz: Int): ByteArray {
        val rate = sampleRateHz.coerceAtLeast(8000)
        val dataBytes = samples.size * 2
        val buffer = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("RIFF".toByteArray(Charsets.US_ASCII))
        buffer.putInt(36 + dataBytes)
        buffer.put("WAVE".toByteArray(Charsets.US_ASCII))
        buffer.put("fmt ".toByteArray(Charsets.US_ASCII))
        buffer.putInt(16) // fmt chunk size
        buffer.putShort(1) // PCM
        buffer.putShort(1) // mono
        buffer.putInt(rate)
        buffer.putInt(rate * 2) // byte rate
        buffer.putShort(2) // block align
        buffer.putShort(16) // bits per sample
        buffer.put("data".toByteArray(Charsets.US_ASCII))
        buffer.putInt(dataBytes)
        for (s in samples) {
            val clamped = s.coerceIn(-1f, 1f)
            buffer.putShort((clamped * 32767f).roundToInt().coerceIn(-32768, 32767).toShort())
        }
        return buffer.array()
    }
}
