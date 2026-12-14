package app.novelspeak.library

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.StringReader
import java.net.URL
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource

/**
 * Bounded, hardened parser for RSS 2.0, Atom and OPDS acquisition feeds.
 *
 * Feeds are untrusted input: any `<!DOCTYPE` is rejected outright, DTD features are
 * disabled on the factory (the EpubImporter pattern), input is capped, and at most
 * [MAX_ITEMS] items survive. Only http/https links are kept; relative links resolve
 * against the feed URL. OPDS acquisition links (`rel` containing "acquisition" with an
 * EPUB type) surface as [FeedItem.epubUrl] for download into the library.
 *
 * Pure JVM (no Android imports) — covered by `tools/feed-test`.
 */
object FeedParser {

    data class FeedItem(
        val title: String,
        val link: String,
        val author: String,
        val epubUrl: String? = null
    )

    private const val MAX_INPUT_CHARS = 1_100_000
    private const val MAX_ITEMS = 200
    private const val MAX_TITLE_LENGTH = 300
    private const val MAX_LINK_LENGTH = 2000
    private const val MAX_AUTHOR_LENGTH = 200

    fun parse(xml: String, baseUrl: String): List<FeedItem> {
        if (xml.isBlank() || xml.length > MAX_INPUT_CHARS) return emptyList()
        if (xml.contains("<!doctype", ignoreCase = true)) return emptyList()
        val root = try {
            val factory = DocumentBuilderFactory.newInstance()
            factory.isNamespaceAware = true
            factory.isXIncludeAware = false
            factory.isExpandEntityReferences = false
            runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { factory.setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            factory.newDocumentBuilder().parse(InputSource(StringReader(xml))).documentElement
        } catch (t: Throwable) {
            return emptyList()
        } ?: return emptyList()

        val base = runCatching { URL(baseUrl) }.getOrNull() ?: return emptyList()
        var nodes = root.getElementsByTagNameNS("*", "item")
        if (nodes.length == 0) nodes = root.getElementsByTagName("item")
        if (nodes.length == 0) nodes = root.getElementsByTagNameNS("*", "entry")
        if (nodes.length == 0) nodes = root.getElementsByTagName("entry")

        val out = ArrayList<FeedItem>(minOf(nodes.length, MAX_ITEMS))
        for (i in 0 until nodes.length) {
            if (out.size >= MAX_ITEMS) break
            val element = nodes.item(i) as? Element ?: continue
            parseItem(element, base)?.let { out.add(it) }
        }
        return out
    }

    private fun parseItem(element: Element, base: URL): FeedItem? {
        val title = clamp(collapse(childText(element, "title")), MAX_TITLE_LENGTH)
        if (title.isBlank()) return null

        val linkEls = children(element, "link")
        val textLink = linkEls.firstOrNull { it.getAttribute("href").isBlank() }
            ?.let { collapse(it.textContent) }
            ?.takeIf { it.isNotBlank() }
        val hrefLinks = linkEls.mapNotNull { el ->
            val href = el.getAttribute("href").trim()
            if (href.isEmpty()) null else el to href
        }
        val webHref = hrefLinks.firstOrNull { it.first.getAttribute("rel") == "alternate" }?.second
            ?: hrefLinks.firstOrNull { it.first.getAttribute("rel").isBlank() }?.second
            ?: hrefLinks.firstOrNull {
                val rel = it.first.getAttribute("rel")
                !rel.contains("acquisition") && !rel.contains("self")
            }?.second
        val epubHref = hrefLinks.firstOrNull {
            val rel = it.first.getAttribute("rel")
            rel.contains("acquisition") && it.first.getAttribute("type").contains("epub")
        }?.second

        val epubUrl = epubHref?.let { resolve(base, it) }
        val link = resolve(base, textLink ?: webHref ?: epubHref ?: return null) ?: return null

        val authorRaw = childText(element, "author").ifBlank { childText(element, "creator") }
        val author = clamp(collapse(authorRaw), MAX_AUTHOR_LENGTH)
        return FeedItem(title, clamp(link, MAX_LINK_LENGTH), author, epubUrl?.let { clamp(it, MAX_LINK_LENGTH) })
    }

    private fun resolve(base: URL, raw: String): String? {
        val resolved = runCatching { URL(base, raw.trim()).toString() }.getOrNull() ?: return null
        val protocol = resolved.substringBefore(':').lowercase()
        return if (protocol == "http" || protocol == "https") resolved else null
    }

    private fun children(element: Element, localName: String): List<Element> {
        val out = ArrayList<Element>()
        val kids = element.childNodes
        for (i in 0 until kids.length) {
            val node = kids.item(i)
            if (node.nodeType == Node.ELEMENT_NODE && node.localName == localName) {
                (node as? Element)?.let { out.add(it) }
            }
        }
        return out
    }

    private fun childText(element: Element, localName: String): String {
        val child = children(element, localName).firstOrNull() ?: return ""
        val direct = child.textContent?.trim().orEmpty()
        if (direct.isNotEmpty()) return direct
        // Atom puts the display name one level down: <author><name>Bob</name></author>.
        return children(child, "name").firstOrNull()?.textContent?.trim().orEmpty()
    }

    private fun collapse(value: String): String = value.replace(WHITESPACE, " ").trim()

    private fun clamp(value: String, maxLength: Int): String =
        if (value.length <= maxLength) value else value.substring(0, maxLength)

    private val WHITESPACE = Regex("""\s+""")
}
