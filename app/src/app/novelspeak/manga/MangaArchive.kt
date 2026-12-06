package app.novelspeak.manga

/**
 * Android-free rules for local manga archives (CBZ/ZIP).
 *
 * Archives in the wild contain pages in arbitrary order, nested series folders, macOS resource
 * forks and occasional non-page junk. The extractor asks this object which entries are pages
 * and in what order, so the policy is covered by the host suite instead of a device.
 */
object MangaArchive {

    private val ARCHIVE_EXTENSIONS = setOf("cbz", "zip")
    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "avif")

    /** True for a `.cbz` or `.zip` display name (case-insensitive). */
    fun isArchiveName(name: String?): Boolean {
        val base = name?.substringAfterLast('/')?.substringAfterLast('\\') ?: return false
        if (!base.contains('.')) return false
        return base.substringAfterLast('.').lowercase() in ARCHIVE_EXTENSIONS
    }

    /** True for the MIME types document pickers use for comic archives. */
    fun isArchiveMime(mime: String?): Boolean =
        when (mime?.lowercase()) {
            "application/zip",
            "application/vnd.comicbook+zip",
            "application/x-cbz",
            "application/x-comicbook+zip" -> true
            else -> false
        }

    /**
     * True when an archive entry is a page image. Directory entries, macOS resource forks,
     * hidden files and known metadata files are rejected; cover images are kept.
     */
    fun isImageEntry(name: String): Boolean {
        if (name.isEmpty() || name.endsWith("/") || name.endsWith("\\")) return false
        if (name.startsWith("__MACOSX/") || name.contains("/__MACOSX/")) return false
        if (name.startsWith(".") || name.contains("/.")) return false
        val base = name.substringAfterLast('/').substringAfterLast('\\')
        if (base.isEmpty()) return false
        if (base.equals("Thumbs.db", ignoreCase = true)) return false
        if (base.equals("ComicInfo.xml", ignoreCase = true)) return false
        if (!base.contains('.')) return false
        return base.substringAfterLast('.').lowercase() in IMAGE_EXTENSIONS
    }

    /**
     * The archive's page entries in natural order. `page2` sorts before `page10`, and
     * `chapter2/page1` sorts before `chapter10/page1`.
     */
    fun pageEntries(entries: List<String>): List<String> =
        entries.asSequence()
            .filter(::isImageEntry)
            .distinct()
            .sortedWith(Comparator { a, b -> naturalCompare(a, b) })
            .toList()

    /**
     * Case-insensitive natural comparison with digit runs compared by value. Leading zeros do
     * not change the value; equal values fall back to the shorter run first.
     */
    fun naturalCompare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                var aEnd = i
                while (aEnd < a.length && a[aEnd].isDigit()) aEnd++
                var bEnd = j
                while (bEnd < b.length && b[bEnd].isDigit()) bEnd++
                val aDigits = a.substring(i, aEnd)
                val bDigits = b.substring(j, bEnd)
                val aValue = aDigits.trimStart('0').ifEmpty { "0" }
                val bValue = bDigits.trimStart('0').ifEmpty { "0" }
                val byValue = if (aValue.length != bValue.length) {
                    aValue.length - bValue.length
                } else {
                    aValue.compareTo(bValue)
                }
                if (byValue != 0) return byValue
                if (aDigits.length != bDigits.length) return aDigits.length - bDigits.length
                i = aEnd
                j = bEnd
            } else {
                val byChar = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (byChar != 0) return byChar
                i++
                j++
            }
        }
        return (a.length - i) - (b.length - j)
    }

    /** "My_Manga.cbz" -> "My Manga"; an unknown name keeps its text. */
    fun titleFor(fileName: String): String {
        val base = fileName.substringAfterLast('/').substringAfterLast('\\')
        val stem = if (isArchiveName(base)) base.substringBeforeLast('.') else base
        return stem.replace('_', ' ').trim().ifEmpty { "Manga archive" }
    }
}
