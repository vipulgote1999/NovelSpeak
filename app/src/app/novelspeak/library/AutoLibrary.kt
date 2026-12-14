package app.novelspeak.library

/**
 * Pure browse/play model behind the Android Auto media browser.
 *
 * The tree is intentionally shallow (Auto limits depth): four roots — Continue (newest
 * unfinished chapter), Series (latest chapter per grouped series), Recent (newest entries)
 * and Manga (archive imports only; folder imports have no activity entry point yet).
 * Playable items carry `chapter:<url>` / `manga:<sourceUri>` media ids that resolve back
 * through [parsePlayTarget] against the *current* stores, so deleted entries play nothing.
 *
 * Pure JVM (no Android imports) — the framework `MediaBrowserService` maps these items to
 * `MediaBrowser.MediaItem`s in `AutoBrowserService`. Covered by `tools/auto-library-test`.
 */
object AutoLibrary {

    const val ROOT = "root"
    const val ROOT_CONTINUE = "continue"
    const val ROOT_SERIES = "series"
    const val ROOT_RECENT = "recent"
    const val ROOT_MANGA = "manga"

    private const val MAX_ITEMS = 10
    private const val MAX_TITLE_LENGTH = 200

    data class AutoItem(
        val mediaId: String,
        val title: String,
        val subtitle: String,
        val browsable: Boolean,
        val uri: String? = null
    )

    sealed class PlayTarget {
        data class Chapter(val url: String, val resumeSentence: Int) : PlayTarget()
        data class MangaArchive(val uri: String) : PlayTarget()
    }

    fun rootItems(): List<AutoItem> = listOf(
        AutoItem(ROOT_CONTINUE, "Continue reading", "Your current chapter", browsable = true),
        AutoItem(ROOT_SERIES, "Series", "Latest chapter of each story", browsable = true),
        AutoItem(ROOT_RECENT, "Recent chapters", "Recently opened", browsable = true),
        AutoItem(ROOT_MANGA, "Manga", "Downloaded archives", browsable = true)
    )

    fun children(
        parentId: String,
        entries: List<LibraryEntry>,
        shelf: List<MangaShelfEntry>
    ): List<AutoItem> = when (parentId) {
        ROOT_CONTINUE -> {
            val resume = entries.firstOrNull { !it.finished }
            if (resume == null) emptyList() else listOf(chapterItem(resume))
        }
        ROOT_SERIES -> SeriesGrouping.group(entries)
            .take(MAX_ITEMS)
            .map { chapterItem(it.latest) }
        ROOT_RECENT -> entries.take(MAX_ITEMS).map { chapterItem(it) }
        ROOT_MANGA -> shelf
            .filter { it.kind == MangaShelfStore.KIND_ARCHIVE }
            .take(MAX_ITEMS)
            .map { mangaItem(it) }
        else -> emptyList()
    }

    /** Newest entry whose title or site contains [query] (case-insensitive); null on miss/blank. */
    fun search(entries: List<LibraryEntry>, query: String): LibraryEntry? {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return null
        return entries
            .filter {
                it.title.lowercase().contains(q) || it.site.lowercase().contains(q)
            }
            .maxByOrNull { it.updatedAt }
    }

    /** Resolves a media id against the current stores; null when unknown or deleted. */
    fun parsePlayTarget(
        mediaId: String,
        entries: List<LibraryEntry>,
        shelf: List<MangaShelfEntry>
    ): PlayTarget? {
        val separator = mediaId.indexOf(':')
        if (separator <= 0) return null
        val kind = mediaId.substring(0, separator)
        val rest = mediaId.substring(separator + 1)
        return when (kind) {
            "chapter" -> entries.firstOrNull { it.url == rest }
                ?.let { PlayTarget.Chapter(it.url, it.sentenceIndex.coerceAtLeast(0)) }
            "manga" -> shelf.firstOrNull {
                it.sourceUri == rest && it.kind == MangaShelfStore.KIND_ARCHIVE
            }?.let { PlayTarget.MangaArchive(it.sourceUri) }
            else -> null
        }
    }

    private fun chapterItem(entry: LibraryEntry): AutoItem {
        val subtitle = listOf(entry.site, "${entry.percent}%").filter { it.isNotBlank() }.joinToString(" · ")
        return AutoItem(
            mediaId = "chapter:" + entry.url,
            title = clamp(entry.title.ifBlank { entry.url }),
            subtitle = subtitle,
            browsable = false,
            uri = entry.url
        )
    }

    private fun mangaItem(entry: MangaShelfEntry): AutoItem = AutoItem(
        mediaId = "manga:" + entry.sourceUri,
        title = clamp(entry.title.ifBlank { entry.sourceUri }),
        subtitle = "Archive · ${entry.pageCount} pages",
        browsable = false,
        uri = entry.sourceUri
    )

    private fun clamp(value: String): String =
        if (value.length <= MAX_TITLE_LENGTH) value else value.substring(0, MAX_TITLE_LENGTH)
}
