import app.novelspeak.manga.MangaFolder

/** Host checks for local manga folder filtering, natural order and title cleanup. */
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

    check("image-jpg", MangaFolder.isImage("001.jpg", "image/jpeg"))
    check("image-png", MangaFolder.isImage("page.png", "image/png"))
    check("image-extensionless-mime", MangaFolder.isImage("001", "image/webp"))
    check("image-extension-only", MangaFolder.isImage("PAGE2.JPG", null))
    check("junk-hidden", !MangaFolder.isImage(".hidden.jpg", "image/jpeg"))
    check("junk-nested-hidden", !MangaFolder.isImage("chapter/.hidden.jpg", "image/jpeg"))
    check("junk-macos", !MangaFolder.isImage("__MACOSX/._page.jpg", "image/jpeg"))
    check("junk-nested-macos", !MangaFolder.isImage("chapter/__MACOSX/page.jpg", "image/jpeg"))
    check("junk-thumbs", !MangaFolder.isImage("Thumbs.db", null))
    check("junk-text", !MangaFolder.isImage("notes.txt", "text/plain"))
    check("junk-directory", !MangaFolder.isImage("chapter/", null))

    val shuffled = listOf(
        "chapter10/page1.jpg",
        "chapter2/page10.jpg",
        "chapter2/page2.jpg",
        "chapter1/cover.png",
        "001.jpg",
        "010.jpg",
        "002.jpg"
    )
    check(
        "natural-order",
        MangaFolder.sortedPaths(shuffled) ==
            listOf(
                "001.jpg",
                "002.jpg",
                "010.jpg",
                "chapter1/cover.png",
                "chapter2/page2.jpg",
                "chapter2/page10.jpg",
                "chapter10/page1.jpg"
            ),
        "got=${MangaFolder.sortedPaths(shuffled)}"
    )

    check("title-plain", MangaFolder.titleFor("primary:Download/My_Manga") == "My Manga")
    check("title-encoded", MangaFolder.titleFor("primary:Download/My%20Manga") == "My Manga")
    check("title-fallback", MangaFolder.titleFor("") == "Manga folder")

    println("$checks checks, $failures failure(s)")
    if (failures > 0) {
        println("$failures FAILURES")
        kotlin.system.exitProcess(1)
    }
    println("ALL PASS")
}
