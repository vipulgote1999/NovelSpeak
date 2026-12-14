package app.novelspeak

/**
 * Deterministic encoder/decoder for the library backup file. Hand-rolled JSON so the format
 * is byte-for-byte identical on device and in the host harness, with no Android `org.json`
 * dependency on the test path. [decode] is all-or-nothing: any malformation yields null and
 * the caller writes nothing.
 *
 * Shape: `{"format":"novelspeak-backup","version":N,"createdAtEpochMs":X,"entries":{...}}`
 * Entry keys are emitted in sorted order. The output never exceeds [MAX_BYTES] UTF-8 bytes:
 * once the cap would be exceeded, later (sorted-last) entries are dropped deterministically
 * and the object is still closed correctly.
 *
 * Pure JVM, no Android imports — covered by `tools/backup-test/TestMain.kt`.
 */
object BackupCodec {

    /** Hard ceiling on the backup file size (1 MiB of UTF-8). */
    const val MAX_BYTES: Int = 1_048_576

    /** Largest input [decode] will consider (encoder output plus slack for whitespace). */
    const val MAX_DECODE_BYTES: Int = MAX_BYTES + 65_536

    /** Only backup format version this build can restore. */
    const val SUPPORTED_VERSION: Int = 1

    data class Decoded(
        val formatVersion: Int,
        val createdAtEpochMs: Long,
        val entries: Map<String, String>
    )

    /**
     * Parses a backup produced by [encode]. Returns null for oversized input, malformed
     * JSON, a wrong `format` tag, an unsupported `version`, missing/non-object `entries`,
     * non-string entry values, or trailing garbage. Unknown top-level primitive keys are
     * ignored; duplicate keys are last-wins.
     */
    fun decode(text: String): Decoded? {
        if (text.toByteArray(Charsets.UTF_8).size > MAX_DECODE_BYTES) return null
        val cursor = Cursor(text)
        var format: String? = null
        var version: Int? = null
        var createdAt: Long? = null
        var entries: Map<String, String>? = null
        if (!cursor.expect('{')) return null
        if (!cursor.skipWsConsume('}')) {
            while (true) {
                val key = cursor.parseString() ?: return null
                if (!cursor.expect(':')) return null
                when (key) {
                    "format" -> format = cursor.parseString() ?: return null
                    "version" -> version = cursor.parseNumber()?.toIntOrNull() ?: return null
                    "createdAtEpochMs" -> createdAt = cursor.parseNumber()?.toLongOrNull() ?: return null
                    "entries" -> entries = cursor.parseStringMap() ?: return null
                    else -> if (!cursor.skipPrimitive()) return null
                }
                if (cursor.skipWsConsume('}')) break
                if (!cursor.expect(',')) return null
            }
        }
        cursor.skipWs()
        if (!cursor.atEnd()) return null
        if (format != "novelspeak-backup") return null
        val v = version ?: return null
        if (v != SUPPORTED_VERSION) return null
        return Decoded(v, createdAt ?: 0L, entries ?: return null)
    }

    /** Minimal cursor over the backup text; every failure path returns null/false. */
    private class Cursor(private val text: String) {
        private var pos = 0

        fun atEnd(): Boolean = pos >= text.length

        fun skipWs() {
            while (pos < text.length && text[pos].isWhitespace()) pos++
        }

        fun skipWsConsume(c: Char): Boolean {
            skipWs()
            return if (pos < text.length && text[pos] == c) {
                pos++
                true
            } else {
                false
            }
        }

        fun expect(c: Char): Boolean = skipWsConsume(c)

        fun parseString(): String? {
            skipWs()
            if (pos >= text.length || text[pos] != '"') return null
            pos++
            val sb = StringBuilder()
            while (pos < text.length) {
                val c = text[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= text.length) return null
                        when (val e = text[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > text.length) return null
                                val hex = text.substring(pos, pos + 4)
                                val code = hex.toIntOrNull(16) ?: return null
                                sb.append(code.toChar())
                                pos += 4
                            }
                            else -> return null
                        }
                    }
                    else -> {
                        if (c.code < 0x20) return null
                        sb.append(c)
                    }
                }
            }
            return null
        }

        /** Reads a JSON number token (optional minus, digits, optional fraction/exponent). */
        fun parseNumber(): String? {
            skipWs()
            val start = pos
            if (pos < text.length && text[pos] == '-') pos++
            var digits = 0
            while (pos < text.length && text[pos].isDigit()) {
                pos++
                digits++
            }
            if (digits == 0) return null
            if (pos < text.length && text[pos] == '.') {
                pos++
                var frac = 0
                while (pos < text.length && text[pos].isDigit()) {
                    pos++
                    frac++
                }
                if (frac == 0) return null
            }
            if (pos < text.length && (text[pos] == 'e' || text[pos] == 'E')) {
                pos++
                if (pos < text.length && (text[pos] == '+' || text[pos] == '-')) pos++
                var exp = 0
                while (pos < text.length && text[pos].isDigit()) {
                    pos++
                    exp++
                }
                if (exp == 0) return null
            }
            return text.substring(start, pos)
        }

        /** Skips a string/number/true/false/null primitive; objects/arrays are rejected. */
        fun skipPrimitive(): Boolean {
            skipWs()
            if (pos >= text.length) return false
            return when (text[pos]) {
                '"' -> parseString() != null
                't' -> consumeLiteral("true")
                'f' -> consumeLiteral("false")
                'n' -> consumeLiteral("null")
                else -> parseNumber() != null
            }
        }

        private fun consumeLiteral(literal: String): Boolean {
            if (!text.regionMatches(pos, literal, 0, literal.length)) return false
            pos += literal.length
            return true
        }

        fun parseStringMap(): Map<String, String>? {
            if (!expect('{')) return null
            val out = LinkedHashMap<String, String>()
            if (skipWsConsume('}')) return out
            while (true) {
                val key = parseString() ?: return null
                if (!expect(':')) return null
                val value = parseString() ?: return null
                out[key] = value
                if (skipWsConsume('}')) return out
                if (!expect(',')) return null
            }
        }
    }

    fun encode(formatVersion: Int, createdAtEpochMs: Long, entries: Map<String, String>): String {
        val sb = StringBuilder()
        sb.append("{\"format\":\"novelspeak-backup\",\"version\":")
        sb.append(formatVersion)
        sb.append(",\"createdAtEpochMs\":")
        sb.append(createdAtEpochMs)
        sb.append(",\"entries\":{")
        var bytes = sb.toString().toByteArray(Charsets.UTF_8).size + 2 // reserve closing "}}"
        var first = true
        for (key in entries.keys.sorted()) {
            val chunk = StringBuilder()
            if (!first) chunk.append(',')
            chunk.append(escape(key)).append(':').append(escape(entries[key] ?: ""))
            val chunkBytes = chunk.toString().toByteArray(Charsets.UTF_8).size
            if (bytes + chunkBytes > MAX_BYTES) break
            sb.append(chunk)
            bytes += chunkBytes
            first = false
        }
        sb.append("}}")
        return sb.toString()
    }

    /** Stored type of one preference key, for typed restore (see [keyKind]). */
    enum class KeyKind { INT, FLOAT, BOOLEAN, STRING_SET, STRING, DENY, SKIP }

    /**
     * Classifies one preference key for restore. The registry is audited against the Prefs
     * getters (2026-12-14): snapshot values are all strings, so restore must rewrite each
     * key with its true type — a String stored under an Int key would crash the getter.
     * DENY covers the clone-clip filesystem path and one-time migration flags; unknown keys
     * are SKIP (never written), so a crafted backup cannot plant arbitrary preferences.
     * Keep in sync with `Prefs` K_* constants when adding new settings.
     */
    fun keyKind(key: String): KeyKind = when {
        key in DENY_KEYS -> KeyKind.DENY
        key.startsWith("pron_rules_site_") -> KeyKind.STRING
        key in INT_KEYS -> KeyKind.INT
        key in FLOAT_KEYS -> KeyKind.FLOAT
        key in BOOLEAN_KEYS -> KeyKind.BOOLEAN
        key in STRING_SET_KEYS -> KeyKind.STRING_SET
        key in STRING_KEYS -> KeyKind.STRING
        else -> KeyKind.SKIP
    }

    private val INT_KEYS = setOf(
        "kokoro_sid", "supertonic_style", "threads", "prefetch", "max_chars",
        "reader_font_scale", "reader_line_height", "reader_width_px",
        "tts_sentence_gap_ms", "tts_repeat_sentences", "sleep_timer_minutes",
        "update_last_check_sec"
    )

    private val FLOAT_KEYS = setOf("speed", "tts_volume_boost", "tts_pitch")

    private val BOOLEAN_KEYS = setOf(
        "nnapi", "auto_mode", "story_cast", "manga_translate", "highlight",
        "reader_mode", "autoscroll", "adblock_enabled", "adblock_cosmetic",
        "adblock_popups", "adblock_remove_params", "notifications_asked",
        "reader_word_highlight", "tts_skip_silence", "model_catalog_auto",
        "recap_before_next_chapter", "update_check_enabled"
    )

    private val STRING_SET_KEYS = setOf(
        "adblock_allow_sites", "reader_off_sites", "update_check_notified"
    )

    private val STRING_KEYS = setOf(
        "engine", "model", "zipvoice_transcript", "system_voice", "system_voice_label",
        "manga_ocr_lang", "manga_target_lang", "manga_reading_direction",
        "reader_font_family", "reader_theme", "recent_urls", "pronunciation_rules",
        "last_url", "feed_last_url", "library_v1", "cast_v1", "manga_shelf_v1"
    )

    private val DENY_KEYS = setOf("pocket_voice", "tuning_v2", "tuning_v3", "tuning_v4")

    /** JSON string literal (with surrounding quotes) for [value]. */
    private fun escape(value: String): String {
        val sb = StringBuilder(value.length + 2)
        sb.append('"')
        for (c in value) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c.code < 0x20) {
                    sb.append("\\u")
                    sb.append(c.code.toString(16).padStart(4, '0'))
                } else {
                    sb.append(c)
                }
            }
        }
        sb.append('"')
        return sb.toString()
    }
}
