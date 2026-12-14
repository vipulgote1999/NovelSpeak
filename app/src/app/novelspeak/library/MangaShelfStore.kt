package app.novelspeak.library

/** Bounds keep one pathological import from bloating the preference document. */
private const val MAX_SOURCE_URI_LENGTH = 2000
private const val MAX_TITLE_LENGTH = 300

/**
 * One imported manga chapter on the shelf: where it came from (folder tree or archive file),
 * how many pages it had, and the page the reader last reached. [lastPage] is 0-based.
 */
data class MangaShelfEntry(
    val sourceUri: String,
    val kind: String,
    val title: String,
    val pageCount: Int,
    val lastPage: Int,
    val createdAt: Long,
    val updatedAt: Long
)

/**
 * Persistent shelf of imported manga chapters (folders and CBZ/ZIP archives), newest first.
 *
 * Semantics mirror [LibraryStore]: one entry per exact source uri, re-importing refreshes the
 * entry in place (preserving `createdAt` and a clamped resume page) and moves it to the top,
 * at most [maxEntries] entries are kept, corrupt records are skipped on read, and
 * `updatedAt` is strictly increasing so ordering is deterministic.
 *
 * Storage is the tiny [LibraryStorage] seam with its own lines document (`v1` header, one
 * `M` record per entry, tab-separated with `\`, tab, CR and LF escaped), so the store runs
 * on a plain JVM in `tools/manga-shelf-test` without any Android class. The shipped backing
 * is [PrefsMangaShelfStorage]. All methods are thread-safe.
 */
class MangaShelfStore(
    private val storage: LibraryStorage,
    maxEntries: Int = DEFAULT_MAX_ENTRIES
) {

    /** A non-positive cap is treated as 1 so a caller cannot accidentally disable the shelf. */
    private val capacity: Int = maxEntries.coerceAtLeast(1)

    /**
     * Inserts or refreshes one imported chapter and returns the stored entry, or null for a
     * blank [sourceUri]. A re-import keeps the original `createdAt` and the previous resume
     * page (clamped into the new page count); a blank [title] keeps the previous title.
     */
    fun upsert(
        sourceUri: String,
        kind: String,
        title: String,
        pageCount: Int,
        now: Long = System.currentTimeMillis()
    ): MangaShelfEntry? {
        val uri = sourceUri.trim().take(MAX_SOURCE_URI_LENGTH)
        if (uri.isEmpty()) return null
        val pages = pageCount.coerceAtLeast(0)
        synchronized(lock) {
            val entries = readAll().toMutableList()
            val previous = entries.firstOrNull { it.sourceUri == uri }
            val resolvedTitle = clampText(
                title.takeIf { it.isNotBlank() } ?: previous?.title ?: "",
                MAX_TITLE_LENGTH
            )
            val entry = MangaShelfEntry(
                sourceUri = uri,
                kind = kind.ifBlank { previous?.kind ?: KIND_FOLDER },
                title = resolvedTitle,
                pageCount = pages,
                lastPage = clampPage(previous?.lastPage ?: 0, pages),
                createdAt = previous?.createdAt ?: now,
                updatedAt = nextTimestamp(entries.maxOfOrNull { it.updatedAt } ?: 0L, now)
            )
            entries.removeAll { it.sourceUri == uri }
            entries.add(0, entry)
            writeAll(entries.take(capacity))
            return entry
        }
    }

    /**
     * Records the page currently being read for [sourceUri] and moves the entry to the top.
     * Returns false for a blank/unknown uri. The page is clamped to the known page count.
     */
    fun recordPage(sourceUri: String, pageIndex: Int): Boolean {
        val uri = sourceUri.trim()
        if (uri.isEmpty()) return false
        synchronized(lock) {
            val entries = readAll().toMutableList()
            val index = entries.indexOfFirst { it.sourceUri == uri }
            if (index < 0) return false
            val previous = entries[index]
            val updated = previous.copy(
                lastPage = clampPage(pageIndex, previous.pageCount),
                updatedAt = nextTimestamp(
                    entries.maxOfOrNull { it.updatedAt } ?: 0L,
                    System.currentTimeMillis()
                )
            )
            entries.removeAt(index)
            entries.add(0, updated)
            writeAll(entries.take(capacity))
            return true
        }
    }

    /** All entries, most recently updated first. */
    fun list(): List<MangaShelfEntry> = synchronized(lock) {
        readAll().sortedByDescending { it.updatedAt }.take(capacity)
    }

    /** One entry by exact source uri, or null. */
    fun get(sourceUri: String): MangaShelfEntry? {
        val uri = sourceUri.trim()
        if (uri.isEmpty()) return null
        return synchronized(lock) { readAll().firstOrNull { it.sourceUri == uri } }
    }

    /** Removes one source uri; true when an entry was actually removed. */
    fun remove(sourceUri: String): Boolean {
        val uri = sourceUri.trim()
        if (uri.isEmpty()) return false
        synchronized(lock) {
            val entries = readAll().toMutableList()
            val before = entries.size
            entries.removeAll { it.sourceUri == uri }
            val removed = entries.size != before
            if (removed) writeAll(entries)
            return removed
        }
    }

    /** Removes every shelf entry. */
    fun clear() {
        synchronized(lock) { writeAll(emptyList()) }
    }

    private fun clampPage(page: Int, pageCount: Int): Int =
        if (pageCount <= 0) 0 else page.coerceIn(0, pageCount - 1)

    private fun readAll(): MutableList<MangaShelfEntry> {
        val raw = try {
            storage.read()
        } catch (t: Throwable) {
            null
        } ?: return mutableListOf()
        val lines = raw.split('\n')
        if (lines.isEmpty() || lines[0] != HEADER) return mutableListOf()
        val out = mutableListOf<MangaShelfEntry>()
        for (line in lines.drop(1)) {
            parseRecord(line)?.let { out.add(it) }
        }
        return out
    }

    private fun writeAll(entries: List<MangaShelfEntry>) {
        val sb = StringBuilder(HEADER.length + 8 + entries.size * 128)
        sb.append(HEADER).append('\n')
        for (e in entries) {
            sb.append('M').append('\t')
                .append(escape(e.sourceUri)).append('\t')
                .append(escape(e.kind)).append('\t')
                .append(escape(e.title)).append('\t')
                .append(e.pageCount).append('\t')
                .append(e.lastPage).append('\t')
                .append(e.createdAt).append('\t')
                .append(e.updatedAt).append('\n')
        }
        try {
            storage.write(sb.toString())
        } catch (t: Throwable) {
            // Best-effort: losing a shelf update must never interrupt the reader.
        }
    }

    private fun parseRecord(line: String): MangaShelfEntry? {
        if (line.isEmpty()) return null
        val parts = splitEscaped(line)
        if (parts.size != 8 || parts[0] != "M") return null
        val uri = unescape(parts[1])
        if (uri.isBlank()) return null
        val pageCount = parts[4].toIntOrNull() ?: return null
        val lastPage = parts[5].toIntOrNull() ?: return null
        val createdAt = parts[6].toLongOrNull() ?: return null
        val updatedAt = parts[7].toLongOrNull() ?: return null
        return MangaShelfEntry(
            sourceUri = uri.take(MAX_SOURCE_URI_LENGTH),
            kind = unescape(parts[2]).ifBlank { KIND_FOLDER },
            title = clampText(unescape(parts[3]), MAX_TITLE_LENGTH),
            pageCount = pageCount.coerceAtLeast(0),
            lastPage = clampPage(lastPage, pageCount.coerceAtLeast(0)),
            createdAt = createdAt,
            updatedAt = updatedAt
        )
    }

    private fun escape(value: String): String {
        val sb = StringBuilder(value.length + 8)
        for (c in value) {
            when (c) {
                '\\' -> sb.append("\\\\")
                '\t' -> sb.append("\\t")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    /** Splits on unescaped tabs, keeping escape pairs intact for [unescape]. */
    private fun splitEscaped(line: String): List<String> {
        val out = ArrayList<String>(8)
        val current = StringBuilder()
        var i = 0
        while (i < line.length) {
            val c = line[i]
            if (c == '\\' && i + 1 < line.length) {
                current.append(c).append(line[i + 1])
                i += 2
            } else if (c == '\t') {
                out.add(current.toString())
                current.setLength(0)
                i++
            } else {
                current.append(c)
                i++
            }
        }
        out.add(current.toString())
        return out
    }

    private fun unescape(value: String): String {
        if (!value.contains('\\')) return value
        val sb = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c == '\\' && i + 1 < value.length) {
                sb.append(
                    when (value[i + 1]) {
                        't' -> '\t'
                        'n' -> '\n'
                        'r' -> '\r'
                        else -> value[i + 1]
                    }
                )
                i += 2
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }

    private fun clampText(value: String, maxLength: Int): String =
        if (value.length <= maxLength) value else value.substring(0, maxLength)

    companion object {
        const val KIND_FOLDER = "folder"
        const val KIND_ARCHIVE = "archive"

        /** Default shelf size; enough for a long serial list, small enough for one preference. */
        const val DEFAULT_MAX_ENTRIES = 200

        private const val HEADER = "v1"
        private val lock = Any()
    }
}

/** Strictly increasing wall-clock stamp (same rule as LibraryStore). */
private fun nextTimestamp(latest: Long, now: Long): Long = when {
    now > latest -> now
    latest == Long.MAX_VALUE -> latest
    else -> latest + 1L
}
