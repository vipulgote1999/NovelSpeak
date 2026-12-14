import app.novelspeak.library.FeedParser

/**
 * Host-side harness for [FeedParser]: RSS 2.0, Atom and OPDS acquisition parsing against
 * inline XML fixtures, including hostile-input bounds (DOCTYPE, oversize, item cap).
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

    val rss = """
        <?xml version="1.0" encoding="UTF-8"?>
        <rss version="2.0"><channel>
          <title>Example Serial</title>
          <item><title>Chapter 2: Battle</title><link>https://ex.com/story/2</link>
            <author>Jane Author</author></item>
          <item><title>Chapter 1</title><link>/story/1</link></item>
          <item><title>Bad scheme</title><link>javascript:alert(1)</link></item>
          <item><title>No link</title></item>
        </channel></rss>
    """.trimIndent()
    val rssItems = FeedParser.parse(rss, "https://ex.com/feed.xml")
    eq("rss keeps linkable items only", rssItems.size, 2)
    eq("rss first title", rssItems.getOrNull(0)?.title, "Chapter 2: Battle")
    eq("rss first link", rssItems.getOrNull(0)?.link, "https://ex.com/story/2")
    eq("rss first author", rssItems.getOrNull(0)?.author, "Jane Author")
    eq("rss relative link resolved", rssItems.getOrNull(1)?.link, "https://ex.com/story/1")
    check("rss has no epub urls", rssItems.all { it.epubUrl == null })

    val atom = """
        <?xml version="1.0" encoding="utf-8"?>
        <feed xmlns="http://www.w3.org/2005/Atom">
          <title>Atom Blog</title>
          <entry><title>Post One</title><id>urn:1</id>
            <link rel="self" href="https://blog.example/atom/1"/>
            <link rel="alternate" href="https://blog.example/post/1"/>
            <author><name>Bob</name></author></entry>
          <entry><title>Post Two</title><id>urn:2</id>
            <link href="post/2"/></entry>
        </feed>
    """.trimIndent()
    val atomItems = FeedParser.parse(atom, "https://blog.example/atom.xml")
    eq("atom items", atomItems.size, 2)
    eq("atom prefers alternate link", atomItems.getOrNull(0)?.link, "https://blog.example/post/1")
    eq("atom author name", atomItems.getOrNull(0)?.author, "Bob")
    eq("atom bare link resolved", atomItems.getOrNull(1)?.link, "https://blog.example/post/2")

    val opds = """
        <?xml version="1.0" encoding="utf-8"?>
        <feed xmlns="http://www.w3.org/2005/Atom" xmlns:opds="http://opds-spec.org/2010/catalog">
          <title>Catalog</title>
          <entry><title>Sample Book</title><id>urn:book:1</id>
            <author><name>Carol Writer</name></author>
            <link rel="http://opds-spec.org/acquisition" type="application/epub+zip" href="/books/1.epub"/>
            <link rel="http://opds-spec.org/acquisition" type="application/pdf" href="/books/1.pdf"/>
          </entry>
          <entry><title>Web Only</title><id>urn:book:2</id>
            <link rel="alternate" type="text/html" href="https://cat.example/read/2"/>
          </entry>
        </feed>
    """.trimIndent()
    val opdsItems = FeedParser.parse(opds, "https://cat.example/opds")
    eq("opds items", opdsItems.size, 2)
    eq("opds epub url resolved", opdsItems.getOrNull(0)?.epubUrl, "https://cat.example/books/1.epub")
    eq("opds author", opdsItems.getOrNull(0)?.author, "Carol Writer")
    check("opds web-only has no epub", opdsItems.getOrNull(1)?.epubUrl == null)
    eq("opds web-only link", opdsItems.getOrNull(1)?.link, "https://cat.example/read/2")

    // Hostile / malformed inputs never throw and never yield items.
    eq("doctype rejected", FeedParser.parse("<!DOCTYPE rss [<!ENTITY xxe SYSTEM \"file:///etc/passwd\">]><rss><channel><item><title>&xxe;</title><link>https://x/1</link></item></channel></rss>", "https://x/").size, 0)
    eq("malformed rejected", FeedParser.parse("<rss><channel><item>", "https://x/").size, 0)
    eq("empty rejected", FeedParser.parse("", "https://x/").size, 0)
    eq("garbage rejected", FeedParser.parse("not xml at all", "https://x/").size, 0)

    // Item cap: 201 generated items parse to exactly 200.
    val many = buildString {
        append("<rss version=\"2.0\"><channel>")
        for (i in 0 until 201) {
            append("<item><title>T$i</title><link>https://x/$i</link></item>")
        }
        append("</channel></rss>")
    }
    eq("item cap 200", FeedParser.parse(many, "https://x/").size, 200)

    if (failures > 0) {
        println("$failures FAILURES")
        kotlin.system.exitProcess(1)
    }
    println("ALL PASS ($checks checks)")
}
