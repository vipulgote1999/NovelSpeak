import app.novelspeak.library.AutoLibrary
import app.novelspeak.library.LibraryEntry
import app.novelspeak.library.MangaShelfEntry
import app.novelspeak.library.MangaShelfStore

/**
 * Host-side harness for [AutoLibrary]: browse-tree construction (Continue/Series/Recent/
 * Manga), play-target parsing and voice-search matching for Android Auto.
 *
 * Exit 0 = all checks pass. Any failure prints FAILED and exits 1.
 */
fun main() {
    var failures = 0
    var checks = 0
    fun check(name: String, cond: Boolean, detail: String = "") {
        checks++
        if (cond) println("PASS $name") else {
            failures++
            println("FAILED $name ${detail}")
        }
    }
    fun eq(name: String, actual: Any?, expected: Any?) =
        check(name, actual == expected, "expected=<$expected> actual=<$actual>")

    fun entry(url: String, title: String, site: String, updatedAt: Long, finished: Boolean = false, sentence: Int = 0) =
        LibraryEntry(url, title, site, sentence, 100, updatedAt, finished)

    val newest = entry("https://rr/fiction/1/s/chapter/12/x", "Series Chapter 12", "Royal Road", 300L, sentence = 42)
    val older = entry("https://rr/fiction/1/s/chapter/11/x", "Series Chapter 11", "Royal Road", 200L)
    val finishedNewest = entry("https://ex/done", "Finished Tale", "Ex", 400L, finished = true)
    val entries = listOf(finishedNewest, newest, older)

    val roots = AutoLibrary.rootItems()
    eq("roots are browsable", roots.map { it.mediaId }, listOf("continue", "series", "recent", "manga"))
    check("roots all browsable", roots.all { it.browsable })

    val cont = AutoLibrary.children(AutoLibrary.ROOT_CONTINUE, entries, emptyList())
    eq("continue picks newest unfinished", cont.size, 1)
    eq("continue item is newest", cont.firstOrNull()?.mediaId, "chapter:${newest.url}")
    check("continue item playable", cont.firstOrNull()?.browsable == false)
    eq("continue uri is url", cont.firstOrNull()?.uri, newest.url)

    val series = AutoLibrary.children(AutoLibrary.ROOT_SERIES, entries, emptyList())
    eq("series has one row per story", series.size, 2)
    check("series rows include latest RR chapter", series.any { it.uri == newest.url }, series.map { it.uri }.toString())

    val recent = AutoLibrary.children(AutoLibrary.ROOT_RECENT, entries, emptyList())
    eq("recent keeps order and cap", recent.take(2).map { it.uri }, listOf(finishedNewest.url, newest.url))

    val shelf = listOf(
        MangaShelfEntry("content://archive/1", MangaShelfStore.KIND_ARCHIVE, "Archived Tale", 30, 4, 10L, 20L),
        MangaShelfEntry("content://tree/1", MangaShelfStore.KIND_FOLDER, "Folder Tale", 10, 0, 10L, 30L)
    )
    val manga = AutoLibrary.children(AutoLibrary.ROOT_MANGA, entries, shelf)
    eq("manga lists archives only", manga.map { it.title }, listOf("Archived Tale"))
    eq("manga media id", manga.firstOrNull()?.mediaId, "manga:content://archive/1")

    eq("unknown parent is empty", AutoLibrary.children("nope", entries, shelf), emptyList<AutoLibrary.AutoItem>())

    // Search: newest match wins, case-insensitive, title or site.
    eq("search by title", AutoLibrary.search(entries, "chapter 11")?.url, older.url)
    eq("search by site newest match", AutoLibrary.search(entries, "royal")?.url, newest.url)
    eq("search miss is null", AutoLibrary.search(entries, "zzz-no-match"), null)
    eq("search blank is null", AutoLibrary.search(entries, "  "), null)

    // Play targets.
    eq(
        "parse chapter target carries resume",
        AutoLibrary.parsePlayTarget("chapter:${newest.url}", entries, shelf),
        AutoLibrary.PlayTarget.Chapter(newest.url, 42)
    )
    eq(
        "parse manga target",
        AutoLibrary.parsePlayTarget("manga:content://archive/1", entries, shelf),
        AutoLibrary.PlayTarget.MangaArchive("content://archive/1")
    )
    eq("parse deleted chapter is null", AutoLibrary.parsePlayTarget("chapter:https://gone/1", entries, shelf), null)
    eq("parse folder manga is null", AutoLibrary.parsePlayTarget("manga:content://tree/1", entries, shelf), null)
    eq("parse garbage is null", AutoLibrary.parsePlayTarget("continue", entries, shelf), null)
    eq("parse blank is null", AutoLibrary.parsePlayTarget("", entries, shelf), null)

    if (failures > 0) {
        println("$failures FAILURES")
        kotlin.system.exitProcess(1)
    }
    println("ALL PASS ($checks checks)")
}
