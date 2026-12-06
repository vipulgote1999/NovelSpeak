package app.novelspeak.manga

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import java.util.zip.ZipFile

/** Bounds that keep a hostile or accidentally huge archive from filling the device cache. */
data class MangaArchiveLimits(
    val maxPages: Int = 400,
    val maxEntryBytes: Long = 64L * 1024 * 1024,
    val maxTotalBytes: Long = 512L * 1024 * 1024
)

data class ExtractedMangaArchive(
    val title: String,
    val pages: List<File>
)

/**
 * Extracts the page images from a CBZ/ZIP archive into a caller-owned directory.
 *
 * Entries are selected and ordered by [MangaArchive], then written as `0001.jpg`, `0002.png`,
 * and so on. Output names never come from the archive, so a `../` entry cannot escape the
 * directory (zip slip). Per-entry and total byte limits stop zip bombs, and a failed or
 * oversized import leaves no partial chapter behind unless at least one page succeeded.
 */
object MangaArchiveExtractor {

    fun extract(
        archive: File,
        outputDir: File,
        title: String = archive.name,
        limits: MangaArchiveLimits = MangaArchiveLimits()
    ): ExtractedMangaArchive? {
        if (!archive.isFile || archive.length() == 0L) return null
        if (!outputDir.isDirectory && !outputDir.mkdirs()) return null

        val names = readEntryNames(archive) ?: return null
        val pages = MangaArchive.pageEntries(names).take(limits.maxPages)
        if (pages.isEmpty()) return null

        val output = ArrayList<File>(pages.size)
        var total = 0L
        var aborted = false
        try {
            ZipFile(archive).use { zip ->
                for ((index, name) in pages.withIndex()) {
                    if (aborted) break
                    val entry = zip.getEntry(name) ?: continue
                    if (entry.isDirectory || entry.size > limits.maxEntryBytes) continue
                    val remaining = minOf(limits.maxEntryBytes, limits.maxTotalBytes - total)
                    if (remaining <= 0L) {
                        aborted = true
                        break
                    }
                    val extension = name.substringAfterLast('.', "jpg").lowercase()
                    val target = File(
                        outputDir,
                        String.format(Locale.US, "%04d.%s", index + 1, extension)
                    )
                    var copied = 0L
                    try {
                        zip.getInputStream(entry).use { input ->
                            target.outputStream().use { out ->
                                copied = copyBounded(input, out, remaining)
                            }
                        }
                    } catch (t: Throwable) {
                        copied = -1L
                    }
                    if (copied <= 0L) {
                        target.delete()
                        continue
                    }
                    total += copied
                    if (total > limits.maxTotalBytes) {
                        target.delete()
                        aborted = true
                        break
                    }
                    output.add(target)
                }
            }
        } catch (t: Throwable) {
            output.forEach { it.delete() }
            return null
        }
        if (aborted || output.isEmpty()) {
            output.forEach { it.delete() }
            return null
        }
        return ExtractedMangaArchive(title, output)
    }

    private fun readEntryNames(archive: File): List<String>? = try {
        ZipFile(archive).use { zip ->
            val names = ArrayList<String>()
            val entries = zip.entries()
            while (entries.hasMoreElements() && names.size < MAX_ENTRIES) {
                val entry = entries.nextElement()
                if (!entry.isDirectory) names.add(entry.name)
            }
            names
        }
    } catch (t: Throwable) {
        null
    }

    private fun copyBounded(input: InputStream, output: OutputStream, maxBytes: Long): Long {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) return -1L
            output.write(buffer, 0, read)
        }
        return total
    }

    private const val MAX_ENTRIES = 10_000
}
