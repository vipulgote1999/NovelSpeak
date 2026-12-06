package app.novelspeak.manga

import android.util.Log
import java.net.HttpURLConnection
import java.net.URL

/**
 * Fetches a provider's reader response and lets [MangaHtmlParser] pull the page list out of it.
 *
 * Webtoons, Tapas, WeebCentral and Comizy all render their page list server-side. Reading that
 * response directly is more reliable than depending on a WebView renderer: Tapas' heavy mobile
 * page has crashed the emulator's Chromium renderer, Webtoons serves a mobile "open in the app"
 * notice inside some WebViews, and WeebCentral's chapter page deliberately renders only the
 * first image before JavaScript fills the rest. The WebView remains the browser; this is only
 * the chapter resolver.
 */
object MangaHtmlResolver {

    data class Result(val title: String, val urls: List<String>)

    private const val TAG = "NovelSpeakMangaHtml"
    private const val MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
    private const val DESKTOP_UA =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

    fun resolve(kind: MangaProvider.Kind, url: String, cookie: String?): Result? =
        when (kind) {
            MangaProvider.Kind.WEBTOONS -> resolveWebtoons(url, cookie)
            MangaProvider.Kind.TAPAS -> resolveTapas(url, cookie)
            MangaProvider.Kind.WEEBCENTRAL -> resolveWeebCentral(url, cookie)
            MangaProvider.Kind.COMIZY -> resolveComizy(url, cookie)
            else -> null
        }

    private fun resolveWebtoons(url: String, cookie: String?): Result? {
        val target = webtoonDesktopUrl(url)
        val html = fetch(target, DESKTOP_UA, cookie) ?: return null
        val urls = MangaHtmlParser.webtoonPageUrls(html)
        if (urls.isEmpty()) {
            Log.i(TAG, "webtoons no pages target=${target.take(100)} bytes=${html.length}")
            return null
        }
        val title = MangaHtmlParser.webtoonTitle(html) ?: "Manga chapter"
        Log.i(TAG, "webtoons pages=${urls.size} title=${title.take(80)}")
        return Result(title, urls)
    }

    private fun resolveTapas(url: String, cookie: String?): Result? {
        val target = tapasUrl(url)
        val html = fetch(target, MOBILE_UA, cookie) ?: return null
        val urls = MangaHtmlParser.tapasPageUrls(html)
        if (urls.isEmpty()) {
            Log.i(TAG, "tapas no pages target=${target.take(100)} bytes=${html.length}")
            return null
        }
        val title = MangaHtmlParser.tapasTitle(html) ?: "Manga chapter"
        Log.i(TAG, "tapas pages=${urls.size} title=${title.take(80)}")
        return Result(title, urls)
    }

    /**
     * WeebCentral renders one page in the chapter document and serves the complete strip from
     * `/chapters/<id>/images`. Fetch both so the title and page list come from the same chapter.
     */
    private fun resolveWeebCentral(url: String, cookie: String?): Result? {
        val chapterId = MangaProvider.weebCentralChapterId(url) ?: return null
        val chapterUrl = "https://weebcentral.com/chapters/$chapterId"
        val imagesHtml = fetch("$chapterUrl/images", DESKTOP_UA, cookie) ?: return null
        val urls = MangaHtmlParser.weebCentralPageUrls(imagesHtml)
        if (urls.isEmpty()) {
            Log.i(TAG, "weebcentral no pages id=$chapterId bytes=${imagesHtml.length}")
            return null
        }
        val chapterHtml = fetch(chapterUrl, DESKTOP_UA, cookie)
        val title = chapterHtml?.let { MangaHtmlParser.weebCentralTitle(it) }
            ?: "WeebCentral chapter"
        Log.i(TAG, "weebcentral pages=${urls.size} title=${title.take(80)}")
        return Result(title, urls)
    }

    /**
     * Comizy embeds the full chapter in its HTML; MangaBuddy URLs redirect there, so following
     * redirects is enough to support both hostnames.
     */
    private fun resolveComizy(url: String, cookie: String?): Result? {
        val html = fetch(url, DESKTOP_UA, cookie) ?: return null
        val urls = MangaHtmlParser.comizyPageUrls(html)
        if (urls.isEmpty()) {
            Log.i(TAG, "comizy no pages url=${url.take(100)} bytes=${html.length}")
            return null
        }
        val title = MangaHtmlParser.comizyTitle(html) ?: "Manga chapter"
        Log.i(TAG, "comizy pages=${urls.size} title=${title.take(80)}")
        return Result(title, urls)
    }

    /** The desktop response carries the `_imageList` data-url tags; the mobile one does not. */
    private fun webtoonDesktopUrl(url: String): String {
        var fixed = url
            .replace("://m.webtoons.com/", "://www.webtoons.com/", ignoreCase = true)
            .replace("&webtoon-platform-redirect=true", "", ignoreCase = true)
            .replace("?webtoon-platform-redirect=true&", "?", ignoreCase = true)
            .replace("?webtoon-platform-redirect=true", "", ignoreCase = true)
        if (fixed.endsWith("?")) fixed = fixed.dropLast(1)
        return fixed
    }

    private fun tapasUrl(url: String): String =
        url.replace("://m.tapas.io/", "://tapas.io/", ignoreCase = true)

    private fun fetch(url: String, userAgent: String, cookie: String?): String? {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 25000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty(
                    "Accept",
                    "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"
                )
                setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                if (!cookie.isNullOrBlank()) setRequestProperty("Cookie", cookie)
            }
            val code = connection.responseCode
            if (code !in 200..299) {
                Log.w(TAG, "HTTP $code for ${url.take(100)}")
                return null
            }
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            if (body.length > 4_000_000) body.substring(0, 4_000_000) else body
        } catch (t: Throwable) {
            Log.w(TAG, "fetch failed ${url.take(100)}: ${t.message}")
            null
        } finally {
            connection?.disconnect()
        }
    }
}
