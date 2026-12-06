package app.novelspeak.manga

import java.net.URI

/**
 * Provider detection and URL building that does not need Android or the network.
 *
 * Most sites are handled by the generic DOM/payload extractor. MangaDex, Webtoons, Tapas,
 * WeebCentral and Comizy get small adapters so their chapter URLs can be resolved from an API
 * or the server response before the reader page renders in the WebView.
 *
 * Detection is host- and path-based rather than substring-based: a redirect URL that merely
 * contains a MangaDex or Webtoons URL must not open that chapter.
 */
object MangaProvider {

    enum class Kind { GENERIC, MANGADEX, WEBTOONS, TAPAS, WEEBCENTRAL, COMIZY, ANIMEPLANET }

    private val SCHEME = Regex("""^[a-zA-Z][a-zA-Z0-9+.-]*://""")
    private val MANGA_DEX_CHAPTER = Regex(
        """/chapter/([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})(?:/|$)""",
        RegexOption.IGNORE_CASE
    )
    private val TAPAS_EPISODE = Regex("""^/episode/\d+(?:/.*)?$""", RegexOption.IGNORE_CASE)
    private val WEEBCENTRAL_CHAPTER =
        Regex("""^/chapters/([A-Za-z0-9]{10,})(?:/images)?/?$""")
    // Comizy (the current MangaBuddy host) uses /<series>/chapter-<number>.
    private val COMIZY_CHAPTER =
        Regex("""^/.+/chapter-\d+(?:\.\d+)?(?:/.*)?$""", RegexOption.IGNORE_CASE)
    // Anime-Planet serves hosted chapters from /manga/<series>/chapters/<n>.
    private val ANIME_PLANET_CHAPTER =
        Regex("""^/manga/[^/]+/chapters/\d+(?:/.*)?$""", RegexOption.IGNORE_CASE)

    fun detect(url: String?): Kind {
        val uri = parse(url) ?: return Kind.GENERIC
        val host = host(uri) ?: return Kind.GENERIC
        val path = uri.path.orEmpty()
        return when {
            isHost(host, "mangadex.org") && chapterId(path) != null -> Kind.MANGADEX
            isHost(host, "webtoons.com") && isWebtoonsViewer(path) -> Kind.WEBTOONS
            isHost(host, "tapas.io") && TAPAS_EPISODE.matches(path) -> Kind.TAPAS
            isHost(host, "weebcentral.com") && weebCentralId(path) != null -> Kind.WEEBCENTRAL
            isComizyHost(host) && COMIZY_CHAPTER.matches(path) -> Kind.COMIZY
            isHost(host, "anime-planet.com") && ANIME_PLANET_CHAPTER.matches(path) -> Kind.ANIMEPLANET
            else -> Kind.GENERIC
        }
    }

    /** Extracts the chapter UUID from a MangaDex reader URL, ignoring query/fragment. */
    fun mangaDexChapterId(url: String?): String? {
        val uri = parse(url) ?: return null
        if (!isHost(host(uri), "mangadex.org")) return null
        return chapterId(uri.path.orEmpty())
    }

    /**
     * Extracts the chapter id from a WeebCentral reader URL (including its `/images` fragment),
     * ignoring query/fragment.
     */
    fun weebCentralChapterId(url: String?): String? {
        val uri = parse(url) ?: return null
        if (!isHost(host(uri), "weebcentral.com")) return null
        return weebCentralId(uri.path.orEmpty())
    }

    /**
     * Builds the image URLs returned by `/at-home/server/{chapter}`. MangaDex serves original
     * pages under `/data/` and compressed ones under `/data-saver/`; both use the same hash and
     * file names.
     */
    fun pageUrls(
        baseUrl: String,
        hash: String,
        files: List<String>,
        dataSaver: Boolean = false
    ): List<String> {
        if (baseUrl.isBlank() || hash.isBlank() || hash.trim() == "null") return emptyList()
        val root = baseUrl.trim().trimEnd('/')
        if (root.isEmpty() || root == "null") return emptyList()
        val hashValue = hash.trim()
        val mode = if (dataSaver) "data-saver" else "data"
        return files.asSequence()
            .map { it.trim().trimStart('/') }
            .filter { it.isNotEmpty() && it != "null" }
            .filter { !it.contains("..") }
            .map { "$root/$mode/$hashValue/$it" }
            .toList()
    }

    private fun chapterId(path: String): String? =
        MANGA_DEX_CHAPTER.find(path)?.groupValues?.get(1)?.lowercase()

    private fun weebCentralId(path: String): String? =
        WEEBCENTRAL_CHAPTER.find(path)?.groupValues?.get(1)

    private fun isWebtoonsViewer(path: String): Boolean {
        val clean = path.trimEnd('/')
        if (!clean.endsWith("/viewer", ignoreCase = true)) return false
        return clean.length > "/viewer".length
    }

    private fun isComizyHost(host: String): Boolean =
        isHost(host, "comizy.io") || isHost(host, "mangabuddy.com")

    private fun isHost(host: String?, domain: String): Boolean =
        host != null && (host == domain || host.endsWith(".$domain"))

    /** Parses absolute, scheme-less and protocol-relative URLs without throwing. */
    private fun parse(url: String?): URI? {
        val raw = url?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val absolute = when {
            raw.startsWith("//") -> "https:$raw"
            SCHEME.containsMatchIn(raw) -> raw
            else -> "https://$raw"
        }
        return try {
            URI(absolute)
        } catch (t: Throwable) {
            null
        }
    }

    private fun host(uri: URI): String? {
        val direct = uri.host
        if (!direct.isNullOrBlank()) return direct.lowercase().trimEnd('.')
        // java.net.URI rejects some hostnames that a browser would accept (for example a host
        // containing an underscore); fall back to the authority so detection stays forgiving.
        val authority = uri.rawAuthority ?: return null
        val hostPort = authority.substringAfterLast('@')
        val value = if (hostPort.startsWith("[")) {
            hostPort.substringBefore(']') + "]"
        } else {
            hostPort.substringBefore(':')
        }
        return value.lowercase().trimEnd('.').takeIf { it.isNotBlank() }
    }
}
