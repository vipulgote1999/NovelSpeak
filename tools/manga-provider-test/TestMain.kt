import app.novelspeak.manga.MangaHtmlParser
import app.novelspeak.manga.MangaProvider

/**
 * Host-side checks for provider URL detection and MangaDex page URL building.
 *
 *   kotlinc app/src/app/novelspeak/manga/MangaProvider.kt \
 *     tools/manga-provider-test/TestMain.kt -include-runtime -d /tmp/manga-provider-test.jar
 *   java -jar /tmp/manga-provider-test.jar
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

    val md = "https://mangadex.org/chapter/6A0A63C1-3F57-4685-BE6C-14E3CA7EB180/1"
    check("detect-mangadex", MangaProvider.detect(md) == MangaProvider.Kind.MANGADEX)
    check(
        "chapter-id",
        MangaProvider.mangaDexChapterId(md) == "6a0a63c1-3f57-4685-be6c-14e3ca7eb180"
    )
    check(
        "chapter-id-query",
        MangaProvider.mangaDexChapterId("$md?foo=bar#page") ==
            "6a0a63c1-3f57-4685-be6c-14e3ca7eb180"
    )
    check("reject-generic", MangaProvider.detect("https://weebcentral.com/chapters/abc") == MangaProvider.Kind.GENERIC)
    check("reject-other", MangaProvider.detect("https://webtoons.com/viewer?title_no=95") == MangaProvider.Kind.GENERIC)
    check("reject-null", MangaProvider.detect(null) == MangaProvider.Kind.GENERIC)
    check(
        "detect-webtoons",
        MangaProvider.detect(
            "https://www.webtoons.com/en/fantasy/tower-of-god/season-1-ep-0/viewer?episode_no=1&title_no=95"
        ) == MangaProvider.Kind.WEBTOONS
    )
    check(
        "detect-tapas",
        MangaProvider.detect("https://m.tapas.io/episode/1959019") == MangaProvider.Kind.TAPAS
    )
    check(
        "reject-tapas-series",
        MangaProvider.detect("https://tapas.io/series/Amalon") == MangaProvider.Kind.GENERIC
    )

    check(
        "detect-webtoons-trailing-slash",
        MangaProvider.detect(
            "https://www.webtoons.com/en/fantasy/tower-of-god/season-1-ep-0/viewer/?title_no=95&episode_no=1"
        ) == MangaProvider.Kind.WEBTOONS
    )
    check(
        "detect-webtoons-uppercase-host",
        MangaProvider.detect(
            "https://WWW.WEBTOONS.COM/en/fantasy/tower-of-god/season-1-ep-0/viewer?title_no=95"
        ) == MangaProvider.Kind.WEBTOONS
    )
    check(
        "reject-webtoons-decoy",
        MangaProvider.detect(
            "https://example.com/redirect?next=https://www.webtoons.com/en/fantasy/tower-of-god/season-1-ep-0/viewer?title_no=95"
        ) == MangaProvider.Kind.GENERIC
    )
    check(
        "detect-tapas-trailing-slash",
        MangaProvider.detect("https://tapas.io/episode/1959019/") == MangaProvider.Kind.TAPAS
    )
    check(
        "detect-tapas-query",
        MangaProvider.detect("https://www.tapas.io/episode/1959019?utm_source=x") ==
            MangaProvider.Kind.TAPAS
    )
    check(
        "reject-tapas-lookalike",
        MangaProvider.detect("https://nottapas.io/episode/1959019") == MangaProvider.Kind.GENERIC
    )
    check(
        "detect-mangadex-page",
        MangaProvider.detect("https://mangadex.org/chapter/6A0A63C1-3F57-4685-BE6C-14E3CA7EB180/2") ==
            MangaProvider.Kind.MANGADEX
    )
    check(
        "detect-mangadex-uppercase-host",
        MangaProvider.detect("https://MANGADEX.ORG/chapter/6A0A63C1-3F57-4685-BE6C-14E3CA7EB180") ==
            MangaProvider.Kind.MANGADEX
    )
    check(
        "reject-mangadex-decoy",
        MangaProvider.detect(
            "https://example.com/redirect?next=https://mangadex.org/chapter/6A0A63C1-3F57-4685-BE6C-14E3CA7EB180"
        ) == MangaProvider.Kind.GENERIC
    )
    check(
        "reject-mangadex-lookalike",
        MangaProvider.detect(
            "https://notmangadex.org/chapter/6A0A63C1-3F57-4685-BE6C-14E3CA7EB180"
        ) == MangaProvider.Kind.GENERIC
    )

    val weeb = "https://weebcentral.com/chapters/01M8N6J0N49PH6YH9EP8KQJ6RG"
    check("detect-weebcentral", MangaProvider.detect(weeb) == MangaProvider.Kind.WEEBCENTRAL)
    check(
        "detect-weebcentral-images",
        MangaProvider.detect("$weeb/images?is_prev=False") == MangaProvider.Kind.WEEBCENTRAL
    )
    check(
        "weebcentral-id",
        MangaProvider.weebCentralChapterId("$weeb/images") == "01M8N6J0N49PH6YH9EP8KQJ6RG"
    )
    check(
        "detect-weebcentral-www",
        MangaProvider.detect(
            "https://www.weebcentral.com/chapters/01M8N6J0N49PH6YH9EP8KQJ6RG/"
        ) == MangaProvider.Kind.WEEBCENTRAL
    )
    check(
        "detect-weebcentral-scheme-less",
        MangaProvider.detect("weebcentral.com/chapters/01M8N6J0N49PH6YH9EP8KQJ6RG") ==
            MangaProvider.Kind.WEEBCENTRAL
    )
    check(
        "detect-weebcentral-protocol-relative",
        MangaProvider.detect("//weebcentral.com/chapters/01M8N6J0N49PH6YH9EP8KQJ6RG") ==
            MangaProvider.Kind.WEEBCENTRAL
    )
    check(
        "reject-weebcentral-series",
        MangaProvider.detect(
            "https://weebcentral.com/series/01J76XYDMTRNJZJH9G1ADMPJQC/The-Great-Mage"
        ) == MangaProvider.Kind.GENERIC
    )

    check(
        "detect-comizy",
        MangaProvider.detect("https://comizy.io/radiant/chapter-153") ==
            MangaProvider.Kind.COMIZY
    )
    check(
        "detect-mangabuddy",
        MangaProvider.detect("https://mangabuddy.com/radiant/chapter-153?utm_source=x") ==
            MangaProvider.Kind.COMIZY
    )
    check(
        "detect-comizy-decimal",
        MangaProvider.detect("https://comizy.io/radiant/chapter-153.5") ==
            MangaProvider.Kind.COMIZY
    )
    check(
        "detect-comizy-page-suffix",
        MangaProvider.detect("https://comizy.io/radiant/chapter-153/2") ==
            MangaProvider.Kind.COMIZY
    )
    check(
        "reject-comizy-series",
        MangaProvider.detect("https://comizy.io/radiant") == MangaProvider.Kind.GENERIC
    )
    check(
        "reject-comizy-lookalike",
        MangaProvider.detect("https://notcomizy.io/radiant/chapter-153") ==
            MangaProvider.Kind.GENERIC
    )

    check(
        "detect-anime-planet",
        MangaProvider.detect("https://www.anime-planet.com/manga/our-sunny-days/chapters/1") ==
            MangaProvider.Kind.ANIMEPLANET
    )
    check(
        "detect-anime-planet-query",
        MangaProvider.detect(
            "https://anime-planet.com/manga/fullmetal-alchemist/chapters/1?foo=bar"
        ) == MangaProvider.Kind.ANIMEPLANET
    )
    check(
        "detect-anime-planet-trailing",
        MangaProvider.detect(
            "https://www.anime-planet.com/manga/the-apothecary-diaries/chapters/1/"
        ) == MangaProvider.Kind.ANIMEPLANET
    )
    check(
        "reject-anime-planet-series",
        MangaProvider.detect("https://www.anime-planet.com/manga/our-sunny-days") ==
            MangaProvider.Kind.GENERIC
    )
    check(
        "reject-anime-planet-chapters-list",
        MangaProvider.detect("https://www.anime-planet.com/manga/our-sunny-days/chapters") ==
            MangaProvider.Kind.GENERIC
    )

    val pages = MangaProvider.pageUrls(
        "https://cmdxd98sb0x3yprd.mangadex.network/",
        "35092a1304efdb2a09fae552550773d6",
        listOf("x1-abc.png", "/x2-def.png", ""),
    )
    check("page-count", pages.size == 2, "got=$pages")
    check(
        "page-url",
        pages[0] == "https://cmdxd98sb0x3yprd.mangadex.network/data/35092a1304efdb2a09fae552550773d6/x1-abc.png",
        "got=${pages.getOrNull(0)}"
    )
    check(
        "page-trim",
        pages[1].endsWith("/x2-def.png"),
        "got=${pages.getOrNull(1)}"
    )
    val saver = MangaProvider.pageUrls("https://x/", "h", listOf("p.jpg"), dataSaver = true)
    check("page-saver", saver.single() == "https://x/data-saver/h/p.jpg", "got=$saver")
    check("page-empty", MangaProvider.pageUrls("", "h", listOf("p.jpg")).isEmpty())
    check("page-hash", MangaProvider.pageUrls("https://x", "", listOf("p.jpg")).isEmpty())
    check("page-null-hash", MangaProvider.pageUrls("https://x", "null", listOf("p.jpg")).isEmpty())
    check("page-null-base", MangaProvider.pageUrls("null", "h", listOf("p.jpg")).isEmpty())


    // Provider HTML: Webtoons page images live in img._images[data-url].
    val webtoonHtml = """
        <html><head><title>Tower of God - [Season 1] Ep. 0 | WEBTOON</title></head><body>
        <div id="_imageList">
          <img src="https://webtoons-static.pstatic.net/image/bg_transparency.png"
               width="700" height="1140" class="_images"
               data-url="https://webtoon-phinf.pstatic.net/a/page1.jpg?type=q90">
          <img src="https://webtoons-static.pstatic.net/image/bg_transparency.png"
               width="700" height="1140" class="_images"
               data-url="https://webtoon-phinf.pstatic.net/b/page2.jpg?type=q90">
        </div>
        <img src="https://webtoon-phinf.pstatic.net/thumb.jpg" class="_thumbnailImages"
             data-url="https://webtoon-phinf.pstatic.net/thumb.jpg">
        </body></html>
    """.trimIndent()
    val webtoonPages = MangaHtmlParser.webtoonPageUrls(webtoonHtml)
    check("webtoon-pages", webtoonPages.size == 2, "got=$webtoonPages")
    check("webtoon-order", webtoonPages[0].contains("page1") && webtoonPages[1].contains("page2"))
    check("webtoon-title", MangaHtmlParser.webtoonTitle(webtoonHtml)!!.contains("Tower of God"))

    // Tapas page images live in img.content__img[data-src]; tokens keep the &amp; entity.
    val tapasHtml = """
        <html><head><title>Read Amalon :: Episode 2 | Tapas Community</title></head><body>
        <img class="content__img js-lazy" data-src="https://us-a.tapas.io/c/01/one.jpg?__token__=a&amp;version=v4">
        <img class="content__img js-lazy" data-src="https://us-a.tapas.io/c/02/two.png?__token__=b&amp;version=v4">
        <img class="logo" data-src="https://us-a.tapas.io/logo.jpg">
        </body></html>
    """.trimIndent()
    val tapasPages = MangaHtmlParser.tapasPageUrls(tapasHtml)
    check("tapas-pages", tapasPages.size == 2, "got=$tapasPages")
    check("tapas-entity", tapasPages[0].contains("&version=v4") && !tapasPages[0].contains("&amp;"))
    check("tapas-title", MangaHtmlParser.tapasTitle(tapasHtml) == "Amalon · Episode 2", "got=${MangaHtmlParser.tapasTitle(tapasHtml)}")

    // WeebCentral serves the whole strip from `/chapters/<id>/images`; the section is the
    // authoritative page list and site chrome outside it must not leak in.
    val weebHtml = """
        <html><head><title>Episode 285 | The Archmage Returns After 4000 Years | Weeb Central</title></head><body>
        <section id="chapter-images" class="w-full flex-1">
          <img src="https://scans.lastation.us/manga/x/0285-001.png"
               class="max-w-full h-auto mx-auto" alt="Page 1" loading="lazy">
          <img src="https://scans.lastation.us/manga/x/0285-002.png"
               class="max-w-full h-auto mx-auto" alt="Page 2" loading="lazy">
          <img src="https://scans.lastation.us/manga/x/0285-003.png"
               class="max-w-full h-auto mx-auto" alt="Page 3" loading="lazy">
        </section>
        <img src="https://weebcentral.com/static/images/brand.png" alt="Weeb Central Logo">
        </body></html>
    """.trimIndent()
    val weebPages = MangaHtmlParser.weebCentralPageUrls(weebHtml)
    check("weebcentral-pages", weebPages.size == 3, "got=$weebPages")
    check(
        "weebcentral-order",
        weebPages[0].endsWith("0285-001.png") && weebPages[2].endsWith("0285-003.png"),
        "got=$weebPages"
    )
    check(
        "weebcentral-title",
        MangaHtmlParser.weebCentralTitle(weebHtml) ==
            "The Archmage Returns After 4000 Years · Episode 285",
        "got=${MangaHtmlParser.weebCentralTitle(weebHtml)}"
    )

    // Comizy embeds the complete chapter in a serialized `pages` array; MangaBuddy URLs
    // redirect to the same host and response.
    val comizyHtml = """
        <html><head><title>Radiant - Chapter 153 - Comizy</title></head><body>
        <img data-reader-page="" src="https://x3.cmzcdn.org/e/a.webp" alt="Page 1">
        <script>{"pages":[{"url":"https:\/\/x3.cmzcdn.org\/e\/a.webp","width":1227},{"url":"https://x4.cmzcdn.org/e/b.webp","width":1227},{"url":"https://x5.cmzcdn.org/e/c.webp","width":1227}]}</script>
        <img src="https://x1.cmzcdn.org/e/logo.webp" alt="Logo">
        </body></html>
    """.trimIndent()
    val comizyPages = MangaHtmlParser.comizyPageUrls(comizyHtml)
    check("comizy-pages", comizyPages.size == 3, "got=$comizyPages")
    check(
        "comizy-order",
        comizyPages[0].endsWith("/a.webp") && comizyPages[1].endsWith("/b.webp") &&
            comizyPages[2].endsWith("/c.webp"),
        "got=$comizyPages"
    )
    check(
        "comizy-title",
        MangaHtmlParser.comizyTitle(comizyHtml) == "Radiant · Chapter 153",
        "got=${MangaHtmlParser.comizyTitle(comizyHtml)}"
    )
    check(
        "comizy-escaped-pages",
        MangaHtmlParser.comizyPageUrls(comizyHtml.replace("\"", "&quot;")).size == 3
    )

    println("$checks checks, $failures failure(s)")
    if (failures > 0) {
        println("$failures FAILURES")
        kotlin.system.exitProcess(1)
    }
    println("ALL PASS")
}
