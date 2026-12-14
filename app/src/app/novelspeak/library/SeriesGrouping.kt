package app.novelspeak.library

/**
 * Groups library chapters into series without any network or storage changes.
 *
 * Serialised-novel titles are inconsistent: "My Series Chapter 12", "Chapter 12: Awakening"
 * and a bare "Chapter 12" all occur, often with a different subtitle per chapter. Grouping
 * therefore keys on (site, URL-pattern) first — the URL path up to its chapter segment with
 * numeric ids normalised away — and only falls back to the pre-marker title text when the
 * URL is opaque. Marker-leading titles ("Chapter 12: …") carry no series name, so they
 * group only via their URL pattern; identical bare titles on different paths stay separate.
 *
 * Pure JVM (no Android imports), covered by `tools/library-test`.
 */
object SeriesGrouping {

    private val MARKER = Regex("""(?i)\b(?:chapter|chap|ch)\.?\s*#?\s*(\d{1,6})\b""")
    private val WHITESPACE = Regex("""\s+""")
    private const val EDGE_SEPARATORS = " \t-:–—|/·•_"

    /** One series: a site plus every grouped chapter, ordered by chapter number. */
    data class SeriesGroup(
        val site: String,
        val baseTitle: String,
        val entries: List<LibraryEntry>
    ) {
        /** The most recently read entry — the resume target for the whole series. */
        val latest: LibraryEntry
            get() = entries.maxByOrNull { it.updatedAt } ?: entries.first()

        /** Highest parsed chapter number, or null when no entry carries one. */
        val maxChapter: Int?
            get() = entries.mapNotNull { chapterNumber(it) }.maxOrNull()

        val chapterCount: Int get() = entries.size
    }

    /** Chapter number from the title marker ("Chapter 12", "Ch. 7 - …"), if present. */
    fun chapterNumber(title: String): Int? =
        MARKER.find(title)?.groupValues?.getOrNull(1)?.toIntOrNull()

    /**
     * Title marker first; otherwise the numeric segment after a `chapter…` URL segment
     * (Royal Road style `…/chapter/678/slug`), else a trailing all-digit path segment.
     */
    fun chapterNumber(entry: LibraryEntry): Int? {
        chapterNumber(entry.title)?.let { return it }
        val segments = pathSegments(entry.url)
        val chapterIndex = segments.indexOfFirst { it.lowercase().startsWith("chapter") }
        if (chapterIndex >= 0) {
            segments.getOrNull(chapterIndex + 1)
                ?.takeIf { it.all { c -> c.isDigit() } }
                ?.toIntOrNull()
                ?.let { return it }
        }
        val last = segments.lastOrNull() ?: return null
        return if (last.all { it.isDigit() }) last.toIntOrNull() else null
    }

    /**
     * Display title text before the chapter marker, separators trimmed and whitespace
     * collapsed. Marker-leading titles have no series name before the marker, so the full
     * (collapsed) title is returned — grouping such entries relies on [urlSeriesKey].
     */
    fun baseTitle(title: String): String {
        val before = preMarker(title)
        return if (before.isNotBlank()) before else collapse(title.trim())
    }

    /**
     * URL path pattern with chapter numbering normalised away, or null for opaque paths.
     * With a `chapter…` segment the key ends at that segment plus `#` for each following
     * all-digit segment; otherwise a trailing all-digit segment becomes `#`.
     */
    fun urlSeriesKey(url: String): String? {
        val segments = pathSegments(url)
        if (segments.isEmpty()) return null
        val chapterIndex = segments.indexOfFirst { it.lowercase().startsWith("chapter") }
        val key: List<String> = if (chapterIndex >= 0) {
            val head = segments.take(chapterIndex + 1)
            val tail = segments.drop(chapterIndex + 1).takeWhile { it.all { c -> c.isDigit() } }
            head + List(tail.size) { "#" }
        } else if (segments.size >= 3 && segments.last().all { it.isDigit() }) {
            // Two-segment paths (…/post/1) are opaque ids, not chapter numbering: keying on
            // them would merge every post on the site into one series.
            segments.dropLast(1) + "#"
        } else {
            return null
        }
        return key.joinToString("/").lowercase()
    }

    /** Groups [entries] into series, newest series first (by latest `updatedAt`). */
    fun group(entries: List<LibraryEntry>): List<SeriesGroup> {
        val byKey = LinkedHashMap<String, MutableList<LibraryEntry>>()
        for (entry in entries) {
            byKey.getOrPut(keyOf(entry)) { mutableListOf() }.add(entry)
        }
        return byKey.values.map { members ->
            val ordered = members.sortedWith(
                compareBy<LibraryEntry> { chapterNumber(it) ?: Int.MAX_VALUE }
                    .thenBy { it.updatedAt }
            )
            val displayBase = ordered.firstOrNull { preMarker(it.title).isNotBlank() }
                ?.let { preMarker(it.title) }
                ?: ordered.maxByOrNull { it.updatedAt }?.title?.trim().orEmpty()
            SeriesGroup(
                site = ordered.first().site,
                baseTitle = displayBase,
                entries = ordered
            )
        }.sortedByDescending { it.latest.updatedAt }
    }

    private fun keyOf(entry: LibraryEntry): String {
        val site = entry.site.trim().lowercase()
        val urlKey = urlSeriesKey(entry.url)
        val preMarker = preMarker(entry.title)
        val titleKey = (preMarker.ifBlank { collapse(entry.title.trim()) }).lowercase()
        val tail = urlKey ?: ("t:" + titleKey)
        return site + "|" + tail
    }

    /** Text before the chapter marker with edge separators trimmed; blank if marker-leading. */
    private fun preMarker(title: String): String {
        val match = MARKER.find(title) ?: return ""
        return collapse(title.substring(0, match.range.first).trim { it in EDGE_SEPARATORS })
    }

    private fun pathSegments(url: String): List<String> {
        val noQuery = url.substringBefore('?').substringBefore('#')
        val afterScheme = noQuery.substringAfter("://", noQuery)
        val path = afterScheme.substringAfter('/', "")
        return path.split('/').filter { it.isNotEmpty() }
    }

    private fun collapse(value: String): String = value.replace(WHITESPACE, " ").trim()
}
