package app.novelspeak.adblock

/**
 * Pure policy for user-authored rules and the element picker. Kept Android-free so the
 * sanitisation rules that protect the filter file live in the host suite.
 */
object AdBlockPicker {

    private val HOST = Regex("[a-z0-9.-]{1,120}")
    private val FILTER_SEPARATORS = arrayOf("##", "#@#", "#?#", "#%#", "#$#")

    fun validSelector(selector: String): Boolean {
        val s = selector.trim()
        if (s.isEmpty() || s.length > 300) return false
        if (s.any { it == '\n' || it == '\r' || it == '\u0000' }) return false
        for (sep in FILTER_SEPARATORS) if (s.contains(sep)) return false
        return true
    }

    /** Returns `host##selector` or null when either half is unsafe. */
    fun rule(host: String, selector: String): String? {
        val cleanHost = host.trim().lowercase().trimEnd('.')
        val cleanSelector = selector.trim()
        if (!HOST.matches(cleanHost)) return null
        if (!validSelector(cleanSelector)) return null
        return "$cleanHost##$cleanSelector"
    }

    /** Drops empty, control-character and oversized lines and caps the file at 500 rules. */
    fun sanitizeFilters(text: String): List<String> {
        val out = ArrayList<String>(64)
        for (line in text.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.length > 300) continue
            if (trimmed.any { it.code < 0x20 && it != '\t' }) continue
            out.add(trimmed)
            if (out.size >= 500) break
        }
        return out
    }
}
