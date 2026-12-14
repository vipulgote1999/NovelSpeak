import app.novelspeak.library.NextLinkParser
import app.novelspeak.library.UpdateChecks

/**
 * Host-side harness for web-novel update checks: next-chapter link scoring over raw HTML
 * and the bounded chain/dedupe logic the background job drives.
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

    val base = "https://rr/fiction/1/s/chapter/10/awake"

    val relNext = """
        <html><body>
        <a href="/fiction/1/s/chapter/9/prev">Previous</a>
        <a rel="next" href="/fiction/1/s/chapter/11/battle">Chapter 11</a>
        <a href="?page=2">2</a>
        </body></html>
    """.trimIndent()
    eq("rel=next wins", NextLinkParser.findNextUrl(relNext, base), "https://rr/fiction/1/s/chapter/11/battle")

    val textNext = """
        <html><body>
        <a href="?page=2">2</a><a href="?page=3">3</a>
        <a class="btn nav-next" href="../11/battle">Next Chapter &raquo;</a>
        </body></html>
    """.trimIndent()
    eq("text+class next wins", NextLinkParser.findNextUrl(textNext, base), "https://rr/fiction/1/s/chapter/11/battle")

    val paginationOnly = """
        <html><body><a href="?page=2">2</a><a href="?page=3">3</a>
        <a href="/about">About</a></body></html>
    """.trimIndent()
    eq("pagination only is null", NextLinkParser.findNextUrl(paginationOnly, base), null)

    val weakChapterHref = """<a href="/fiction/1/s/chapter/11">Continue reading</a>"""
    eq("bare chapter href below threshold", NextLinkParser.findNextUrl(weakChapterHref, base), null)

    eq(
        "javascript href rejected",
        NextLinkParser.findNextUrl("""<a rel="next" href="javascript:void(0)">Next Chapter</a>""", base),
        null
    )
    eq(
        "inner tags stripped from anchor text",
        NextLinkParser.findNextUrl(
            """<a href="/n"><span>Next</span> Chapter</a>""", base
        ),
        "https://rr/n"
    )
    eq("empty html is null", NextLinkParser.findNextUrl("", base), null)

    // Chain following: cap, cycle, self-loop, dead end.
    eq(
        "chain stops at cap",
        UpdateChecks.newChapterUrls("u1") { u -> "u" + (u.removePrefix("u").toInt() + 1) },
        listOf("u1", "u2", "u3")
    )
    eq(
        "chain stops on cycle",
        UpdateChecks.newChapterUrls("a") { u -> if (u == "a") "b" else "a" },
        listOf("a", "b")
    )
    eq("chain stops on self loop", UpdateChecks.newChapterUrls("a") { "a" }, listOf("a"))
    eq("chain empty without first", UpdateChecks.newChapterUrls(null) { "x" }, emptyList<String>())
    eq("chain dead end", UpdateChecks.newChapterUrls("a") { null }, listOf("a"))

    // Notification dedupe signatures.
    val sig = UpdateChecks.signature("site|series", "https://rr/chapter/11")
    eq("signature shape", sig, "site|series|https://rr/chapter/11")
    check("shouldNotify fresh", UpdateChecks.shouldNotify(sig, emptySet()))
    check("shouldNotify seen is false", !UpdateChecks.shouldNotify(sig, setOf(sig)))
    check("shouldNotify blank is false", !UpdateChecks.shouldNotify("", emptySet()))

    if (failures > 0) {
        println("$failures FAILURES")
        kotlin.system.exitProcess(1)
    }
    println("ALL PASS ($checks checks)")
}
