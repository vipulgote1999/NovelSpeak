package app.novelspeak.library

import java.net.URL

/**
 * Scores anchors in raw chapter HTML to find the next-chapter link, without a WebView.
 *
 * The background update checker cannot afford a hidden WebView per series, so this is a
 * deliberately conservative heuristic over the fetched HTML: `rel=next` dominates, then
 * "next chapter/page" anchor text, then href/class hints. The best candidate must clear
 * [MIN_SCORE] or nothing is reported — pagination and share links stay below it. Sites that
 * render their next link only via JavaScript simply produce no notification.
 *
 * Pure JVM (no Android imports) — covered by `tools/update-check-test`.
 */
object NextLinkParser {

    private const val MIN_SCORE = 5

    private val ANCHOR = Regex(
        """(?is)<a\s([^>]*?)>(.*?)</a\s*>"""
    )
    private val HREF = Regex("""(?i)\bhref\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""")
    private val REL = Regex("""(?i)\brel\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""")
    private val CLASS_OR_ID = Regex("""(?i)\b(?:class|id)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""")
    private val NEXT_TEXT = Regex("""(?i)\bnext\s+(chapter|page)\b""")
    private val TAG = Regex("""(?s)<[^>]*>""")

    fun findNextUrl(html: String, baseUrl: String): String? {
        if (html.isBlank()) return null
        val base = runCatching { URL(baseUrl) }.getOrNull() ?: return null
        var bestUrl: String? = null
        var bestScore = 0
        for (match in ANCHOR.findAll(html)) {
            val attrs = match.groupValues.getOrNull(1).orEmpty()
            val href = HREF.find(attrs)?.let { it.groupValues.valueAt(1, 2, 3) }
                ?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val resolved = resolve(base, href) ?: continue
            var score = 0
            val rel = REL.find(attrs)?.let { it.groupValues.valueAt(1, 2, 3) }.orEmpty()
            if (rel.lowercase().split(WHITESPACE).any { it == "next" }) score += 10
            val text = TAG.replace(match.groupValues.getOrNull(2).orEmpty(), " ")
                .replace("&raquo;", "»").replace("&nbsp;", " ")
            if (NEXT_TEXT.containsMatchIn(text)) score += 5
            val lowerHref = href.lowercase()
            if (lowerHref.contains("next")) score += 2
            if (lowerHref.contains("chapter")) score += 1
            val classOrId = CLASS_OR_ID.find(attrs)
                ?.let { it.groupValues.valueAt(1, 2, 3) }.orEmpty().lowercase()
            if (classOrId.contains("next")) score += 2
            if (score > bestScore) {
                bestScore = score
                bestUrl = resolved
            }
        }
        return if (bestScore >= MIN_SCORE) bestUrl else null
    }

    private fun resolve(base: URL, href: String): String? {
        val resolved = runCatching { URL(base, href).toString() }.getOrNull() ?: return null
        val protocol = resolved.substringBefore(':').lowercase()
        return if (protocol == "http" || protocol == "https") resolved else null
    }

    private fun List<String>.valueAt(first: Int, second: Int, third: Int): String {
        for (index in listOf(first, second, third)) {
            val v = getOrNull(index).orEmpty()
            if (v.isNotEmpty()) return v
        }
        return ""
    }

    private val WHITESPACE = Regex("""\s+""")
}
