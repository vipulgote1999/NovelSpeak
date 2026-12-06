package app.novelspeak.manga

/**
 * HTML parsing for the providers whose page list is easiest to read from the server response:
 *
 *  - Webtoons puts every page in `img._images[data-url]`;
 *  - Tapas puts every page in `img.content__img[data-src]`;
 *  - WeebCentral renders every page in the `#chapter-images` section returned by
 *    `/chapters/<id>/images`;
 *  - Comizy (including MangaBuddy redirects) embeds a serialized `"pages"` array in the
 *    chapter HTML.
 *
 * Parsing the response avoids relying on a WebView renderer and works even when the mobile
 * page shows an "open in the app" notice. Kept Android-free so the fixtures run in the host
 * suite.
 */
object MangaHtmlParser {

    private val IMG_TAG = Regex("""(?is)<img\b[^>]*>""")
    private val TITLE_TAG = Regex("""(?is)<title[^>]*>(.*?)</title>""")
    private val WEEB_SECTION = Regex(
        """(?is)<section\b[^>]*\sid\s*=\s*["']chapter-images["'][^>]*>(.*?)</section>"""
    )
    private val PAGE_ALT = Regex("""(?i)\bpage\s+\d+\b""")
    private val JSON_URL = Regex("""(?is)"url"\s*:\s*"([^"]+)"""")
    private val RAW_URL = Regex("""https?://[^"'\\\s]+""")

    fun webtoonPageUrls(html: String): List<String> {
        val out = ArrayList<String>()
        for (tag in IMG_TAG.findAll(html)) {
            val text = tag.value
            if (!classNames(text).contains("_images")) continue
            val url = attr(text, "data-url") ?: attr(text, "src") ?: continue
            addImage(out, url)
        }
        if (out.isNotEmpty()) return out
        // Fallback for a server-rendered page where the class is on a parent element.
        for (tag in IMG_TAG.findAll(html)) {
            val url = attr(tag.value, "data-url") ?: continue
            if (url.contains("webtoon-phinf", ignoreCase = true)) addImage(out, url)
        }
        return out
    }

    fun tapasPageUrls(html: String): List<String> {
        val out = ArrayList<String>()
        for (tag in IMG_TAG.findAll(html)) {
            val text = tag.value
            val cls = classNames(text)
            if (!cls.contains("content__img") && !cls.contains("js-lazy")) continue
            addImage(out, attr(text, "data-src") ?: attr(text, "data-url") ?: attr(text, "src"))
        }
        if (out.isNotEmpty()) return out
        // Fallback for lazy attributes outside the known class.
        val re = Regex("""(?is)data-(?:src|url)\s*=\s*["']([^"']*us-a\.tapas\.io[^"']*)["']""")
        for (match in re.findAll(html)) addImage(out, match.groupValues[1])
        return out
    }

    /** Pages from WeebCentral's server-rendered `#chapter-images` section. */
    fun weebCentralPageUrls(html: String): List<String> {
        val out = ArrayList<String>()
        val section = WEEB_SECTION.find(html)?.groupValues?.get(1)
        if (section != null) {
            collectWeebPages(out, section)
            if (out.isNotEmpty()) return out
        }
        // The images fragment is normally the section itself; a full chapter page only renders
        // page 1. Fall back to any explicitly labelled page image so the resolver still works if
        // the section id changes.
        collectWeebPages(out, html)
        return out
    }

    private fun collectWeebPages(out: MutableList<String>, html: String) {
        for (tag in IMG_TAG.findAll(html)) {
            val text = tag.value
            val alt = attr(text, "alt").orEmpty()
            if (!PAGE_ALT.containsMatchIn(alt) && !classNames(text).contains("max-w-full")) continue
            addImage(out, attr(text, "src") ?: attr(text, "data-src"))
        }
    }

    /** Pages from Comizy's serialized `"pages"` (or `"images"`) array. */
    fun comizyPageUrls(html: String): List<String> {
        val normalized = html.replace("&quot;", "\"").replace("\\/", "/")
        val array = jsonArray(normalized, "pages") ?: jsonArray(normalized, "images")
            ?: return emptyList()
        val out = ArrayList<String>()
        for (match in JSON_URL.findAll(array)) addImage(out, match.groupValues[1])
        if (out.isNotEmpty()) return out
        // Some builds serialize the page list as an array of URL strings rather than objects.
        for (match in RAW_URL.findAll(array)) addImage(out, match.value)
        return out
    }

    fun webtoonTitle(html: String): String? {
        val raw = title(html) ?: return null
        // "Tower of God - [Season 1] Ep. 0" is already readable.
        val parts = raw.split(" | ").map { it.trim() }.filter { it.isNotEmpty() }
        return if (parts.size >= 2) {
            // Desktop pages use "[Episode] | Series".
            "${parts.last()} · ${parts.first()}"
        } else {
            raw
        }
    }

    fun tapasTitle(html: String): String? {
        val raw = title(html) ?: return null
        val match = Regex("""^Read\s+(.*?)\s*::\s*(.*?)\s*\|.*$""").find(raw)
        if (match != null) {
            return "${match.groupValues[1].trim()} · ${match.groupValues[2].trim()}"
        }
        return raw
    }

    fun weebCentralTitle(html: String): String? {
        val raw = title(html) ?: return null
        // "Episode 285 | Series | Weeb Central" -> "Series · Episode 285".
        val parts = raw.split(" | ").map { it.trim() }.filter { it.isNotEmpty() }
        return if (parts.size >= 2) "${parts[1]} · ${parts[0]}" else raw
    }

    fun comizyTitle(html: String): String? {
        val raw = title(html) ?: return null
        // "Radiant - Chapter 153 - Comizy" -> "Radiant · Chapter 153".
        val parts = raw.split(" - ").map { it.trim() }.filter { it.isNotEmpty() }
        return if (parts.size >= 3) "${parts[0]} · ${parts[1]}" else raw
    }

    private fun title(html: String): String? {
        val raw = TITLE_TAG.find(html)?.groupValues?.get(1)?.let { decode(it).trim() }
        return raw?.takeIf { it.isNotEmpty() }
    }

    /** Returns the raw contents of the first `"key":[ ... ]` array, including nested objects. */
    private fun jsonArray(html: String, key: String): String? {
        val marker = Regex("""(?is)"${Regex.escape(key)}"\s*:\s*\[""").find(html) ?: return null
        var depth = 1
        var i = marker.range.last + 1
        var inString = false
        var escaped = false
        while (i < html.length) {
            val c = html[i]
            if (inString) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
            } else {
                when (c) {
                    '"' -> inString = true
                    '[' -> depth++
                    ']' -> {
                        depth--
                        if (depth == 0) return html.substring(marker.range.last + 1, i)
                    }
                }
            }
            i++
        }
        return null
    }

    private fun classNames(tag: String): String =
        attr(tag, "class")?.lowercase().orEmpty()

    private fun attr(tag: String, name: String): String? {
        val match = Regex(
            """(?is)(?:^|[\s"'])${Regex.escape(name)}\s*=\s*(?:"([^"]*)"|'([^']*)')"""
        ).find(tag) ?: return null
        val value = match.groupValues[1].ifEmpty { match.groupValues[2] }
        return decode(value).trim().ifEmpty { null }
    }

    private fun addImage(out: MutableList<String>, raw: String?) {
        if (raw.isNullOrBlank()) return
        val clean = decode(raw).trim()
        val path = clean.substringBefore('?').substringBefore('#').lowercase()
        if (!path.endsWith(".jpg") && !path.endsWith(".jpeg") &&
            !path.endsWith(".png") && !path.endsWith(".webp") &&
            !path.endsWith(".gif")
        ) {
            return
        }
        if (out.none { it == clean }) out.add(clean)
    }

    private fun decode(value: String): String = value
        .replace("&amp;", "&")
        .replace("&#38;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
}
