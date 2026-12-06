import app.novelspeak.manga.MangaArchive

/**
 * Host-side checks for CBZ/ZIP entry policy: archive detection, junk filtering, natural order
 * and title cleanup. No Android or zip library is needed for this layer.
 */
fun main() {
    var failures = 0
    var checks = 0
    fun check(name: String, ok: Boolean, detail: String = "") {
        checks++
        if (ok) println("PASS $name") else {
            failures++
            println("FAILED $name $detail")
        }
    }

    check("archive-cbz", MangaArchive.isArchiveName("My Manga.cbz"))
    check("archive-zip-upper", MangaArchive.isArchiveName("CHAPTER.ZIP"))
    check("archive-nested", MangaArchive.isArchiveName("books/vol 1.cbz"))
    check("archive-not-image", !MangaArchive.isArchiveName("page1.jpg"))
    check("archive-no-extension", !MangaArchive.isArchiveName("chapter"))
    check("mime-comic", MangaArchive.isArchiveMime("application/vnd.comicbook+zip"))
    check("mime-zip", MangaArchive.isArchiveMime("application/zip"))
    check("mime-not-image", !MangaArchive.isArchiveMime("image/jpeg"))

    check("image-jpg", MangaArchive.isImageEntry("page1.jpg"))
    check("image-upper", MangaArchive.isImageEntry("PAGE2.PNG"))
    check("image-nested", MangaArchive.isImageEntry("chapter1/003.webp"))
    check("image-cover", MangaArchive.isImageEntry("cover.png"))
    check("junk-macos", !MangaArchive.isImageEntry("__MACOSX/._page1.jpg"))
    check("junk-nested-macos", !MangaArchive.isImageEntry("chapter/__MACOSX/page1.jpg"))
    check("junk-hidden", !MangaArchive.isImageEntry(".hidden.jpg"))
    check("junk-hidden-nested", !MangaArchive.isImageEntry("chapter/.hidden.jpg"))
    check("junk-thumbs", !MangaArchive.isImageEntry("Thumbs.db"))
    check("junk-comicinfo", !MangaArchive.isImageEntry("ComicInfo.xml"))
    check("junk-text", !MangaArchive.isImageEntry("notes.txt"))
    check("junk-directory", !MangaArchive.isImageEntry("chapter1/"))

    val pages = listOf(
        "page10.jpg",
        "page2.jpg",
        "page1.jpg",
        "page20.jpg",
        "page3.jpg"
    )
    check(
        "natural-order",
        MangaArchive.pageEntries(pages) ==
            listOf("page1.jpg", "page2.jpg", "page3.jpg", "page10.jpg", "page20.jpg"),
        "got=${MangaArchive.pageEntries(pages)}"
    )

    val nested = listOf(
        "chapter10/p1.jpg",
        "chapter2/p10.jpg",
        "chapter2/p2.jpg",
        "chapter1/cover.png"
    )
    check(
        "nested-order",
        MangaArchive.pageEntries(nested) ==
            listOf("chapter1/cover.png", "chapter2/p2.jpg", "chapter2/p10.jpg", "chapter10/p1.jpg"),
        "got=${MangaArchive.pageEntries(nested)}"
    )

    val duplicates = listOf("page1.jpg", "page1.jpg", "page2.jpg")
    check("dedupe", MangaArchive.pageEntries(duplicates).size == 2)

    check("compare-basic", MangaArchive.naturalCompare("page2", "page10") < 0)
    check("compare-reverse", MangaArchive.naturalCompare("page10", "page2") > 0)
    check("compare-equal", MangaArchive.naturalCompare("Page2", "page2") == 0)
    check("compare-case", MangaArchive.naturalCompare("page2", "Page3") < 0)

    check("title-stem", MangaArchive.titleFor("My_Manga.cbz") == "My Manga")
    check("title-path", MangaArchive.titleFor("books/Vol_1.zip") == "Vol 1")
    check("title-fallback", MangaArchive.titleFor("") == "Manga archive")

    println("$checks checks, $failures failure(s)")
    if (failures > 0) {
        println("$failures FAILURES")
        kotlin.system.exitProcess(1)
    }
    println("ALL PASS")
}
