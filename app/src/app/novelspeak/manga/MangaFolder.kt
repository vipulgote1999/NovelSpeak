package app.novelspeak.manga

/**
 * Android-free policy for local manga folders.
 *
 * Folder providers return children in arbitrary order. The reader uses the same natural path
 * comparator as CBZ/ZIP pages so `chapter2/page1` precedes `chapter10/page1`, and reuses the
 * archive junk rules (hidden files, `__MACOSX`, `Thumbs.db`, non-images).
 */
object MangaFolder {

    fun isImage(name: String, mime: String?): Boolean {
        if (name.isEmpty() || name.endsWith("/")) return false
        if (name.startsWith(".") || name.contains("/.")) return false
        if (name.startsWith("__MACOSX/") || name.contains("/__MACOSX/")) return false
        val base = name.substringAfterLast('/').substringAfterLast('\\')
        if (base.startsWith(".")) return false
        if (base.equals("Thumbs.db", ignoreCase = true)) return false
        if (mime != null && mime.startsWith("image/", ignoreCase = true)) return true
        return MangaArchive.isImageEntry(name)
    }

    fun sortedPaths(paths: List<String>): List<String> =
        paths.sortedWith(Comparator { a, b -> MangaArchive.naturalCompare(a, b) })

    /** `primary:Download/My_Manga` -> "My Manga"; empty names fall back to "Manga folder". */
    fun titleFor(treeName: String?): String {
        val raw = treeName.orEmpty().substringAfterLast('/').substringAfterLast('\\').trim()
        val decoded = try {
            java.net.URLDecoder.decode(raw, "UTF-8")
        } catch (t: Throwable) {
            raw
        }
        return decoded.replace('_', ' ').trim().ifEmpty { "Manga folder" }
    }
}
