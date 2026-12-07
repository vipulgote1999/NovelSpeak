import app.novelspeak.adblock.AdBlockEngine
import app.novelspeak.adblock.AdBlockPicker
import app.novelspeak.adblock.AdBlockSelfTest
import app.novelspeak.adblock.FilterParser
import app.novelspeak.adblock.PublicSuffixList
import app.novelspeak.adblock.RequestInfo
import app.novelspeak.adblock.ResourceType
import app.novelspeak.adblock.UrlTools
import java.io.File

/**
 * Host-side harness for the pure-Kotlin engine. Not part of the APK.
 *
 *   kotlinc app/src/app/novelspeak/adblock tools/adblock-test/TestMain.kt \
 *     -include-runtime -d /tmp/adblock-test.jar
 *   java -jar /tmp/adblock-test.jar app/assets/adblock --stats
 */
fun main(args: Array<String>) {
    val base = if (args.isNotEmpty() && !args[0].startsWith("--")) args[0] else "app/assets/adblock"
    PublicSuffixList.load(File("$base/public_suffix_list.dat").readText())

    var failures = 0
    var checks = 0
    fun check(name: String, ok: Boolean, detail: String = "") {
        checks++
        if (ok) println("PASS $name") else {
            failures++
            println("FAILED $name $detail")
        }
    }

    println(AdBlockSelfTest.run())

    // Sec-Fetch-Dest is the reliable resource type in modern WebView; Accept is only a fallback.
    check(
        "type-dest-script",
        UrlTools.typeFromHeaders("text/css", "https://x.example/a", "script") == ResourceType.SCRIPT
    )
    check(
        "type-dest-style",
        UrlTools.typeFromHeaders(null, "https://x.example/a", "style") == ResourceType.STYLESHEET
    )
    check(
        "type-dest-image",
        UrlTools.typeFromHeaders(null, "https://x.example/a", "image") == ResourceType.IMAGE
    )
    check(
        "type-dest-font",
        UrlTools.typeFromHeaders(null, "https://x.example/a", "font") == ResourceType.FONT
    )
    check(
        "type-dest-iframe",
        UrlTools.typeFromHeaders(null, "https://x.example/a", "iframe") == ResourceType.SUBDOCUMENT
    )
    check(
        "type-dest-audio",
        UrlTools.typeFromHeaders(null, "https://x.example/a", "audio") == ResourceType.MEDIA
    )
    check(
        "type-dest-empty",
        UrlTools.typeFromHeaders("text/html", "https://x.example/a", "empty") == ResourceType.OTHER
    )
    check(
        "type-fallback-css",
        UrlTools.typeFromHeaders("text/css", "https://x.example/a") == ResourceType.STYLESHEET
    )
    check(
        "type-fallback-js",
        UrlTools.typeFromHeaders(null, "https://x.example/app.js") == ResourceType.SCRIPT
    )

    // Hosts-file lines are translated into host-anchored block rules.
    val hosts = FilterParser.parse(
        listOf(
            "0.0.0.0 ads.example.com",
            "127.0.0.1 tracker.example.org",
            "::1 bad.example.net",
            ":: zero.example",
            "0.0.0.0 first.hosts.example second.hosts.example",
            "# 0.0.0.0 commented.example"
        )
    )
    val hostsEngine = AdBlockEngine.build(hosts.network, hosts.cosmetic)
    fun hostsBlocked(url: String): Boolean = hostsEngine.check(
        RequestInfo(url, "https://news.example/", ResourceType.SCRIPT, "GET", false)
    ).block
    check("hosts-v4", hostsBlocked("https://ads.example.com/ad.js"))
    check("hosts-v4-loopback", hostsBlocked("https://tracker.example.org/pixel"))
    check("hosts-v6", hostsBlocked("https://bad.example.net/x"))
    check("hosts-v6-any", hostsBlocked("https://zero.example/x"))
    check("hosts-multi", hostsBlocked("https://first.hosts.example/x"))
    check("hosts-multi-2", hostsBlocked("https://second.hosts.example/x"))
    check("hosts-unrelated", !hostsBlocked("https://example.com/x"))
    check("hosts-comment", !hostsBlocked("https://commented.example/x"))

    fun engineFor(vararg lines: String): AdBlockEngine {
        val p = FilterParser.parse(lines.toList())
        return AdBlockEngine.build(p.network, p.cosmetic, p.removeParams)
    }

    fun blocked(
        engine: AdBlockEngine,
        url: String,
        doc: String = "https://news.test/chapter/1",
        type: Int = ResourceType.SCRIPT
    ): Boolean = engine.check(RequestInfo(url, doc, type, "GET", false)).block

    val deny = engineFor("*\$script,third-party,denyallow=cdn.example")
    check("denyallow-block", blocked(deny, "https://ads.test/x.js"))
    check("denyallow-allow", !blocked(deny, "https://cdn.example/x.js"))
    check("denyallow-unrelated", !blocked(deny, "https://cdn.example/x.js", "https://cdn.example/page"))

    val toFrom = engineFor("*\$script,to=cdn.example,from=news.example")
    check("to-from-hit", blocked(toFrom, "https://cdn.example/x.js", "https://news.example/chapter"))
    check("to-miss", !blocked(toFrom, "https://other.example/x.js", "https://news.example/chapter"))
    check("from-miss", !blocked(toFrom, "https://cdn.example/x.js", "https://other.example/chapter"))

    val entity = engineFor("*\$script,domain=example.*")
    check("entity-domain-hit", blocked(entity, "https://ads.test/x.js", "https://news.example.co.uk/chapter"))
    check("entity-domain-miss", !blocked(entity, "https://ads.test/x.js", "https://news.other.test/chapter"))

    val genericblock = engineFor(
        "@@||news.example^\$genericblock",
        "||ads.test^\$script"
    )
    check("genericblock-off", !blocked(genericblock, "https://ads.test/x.js", "https://news.example/chapter"))
    check("genericblock-other", blocked(genericblock, "https://ads.test/x.js", "https://other.example/chapter"))

    val specifichide = engineFor(
        "@@||news.example^\$specifichide",
        "news.example##.specific-ad",
        "##.generic-ad"
    )
    val cosmetic = specifichide.cosmeticFor("news.example")
    check("specifichide-removed", !cosmetic.hideSelectors.contains(".specific-ad"))
    check(
        "specifichide-generic-kept",
        specifichide.genericSelectorsFor(listOf("generic-ad"), emptyList(), "news.example")
            .contains(".generic-ad")
    )

    val redirectRule = engineFor(
        "||ads.test^\$script",
        "||ads.test^\$script,redirect-rule=noop.js"
    )
    val redirectDecision = redirectRule.check(
        RequestInfo("https://ads.test/x.js", "https://news.test/chapter", ResourceType.SCRIPT, "GET", false)
    )
    check("redirect-rule-block", redirectDecision.block)
    check("redirect-rule-target", redirectDecision.redirect == "noop.js", "got=${redirectDecision.redirect}")

    val redirectOnly = engineFor("||ads.test^\$script,redirect-rule=noop.js")
    check("redirect-rule-alone", !blocked(redirectOnly, "https://ads.test/x.js"))

    val empty = engineFor("||ads.test^\$script,empty")
    val emptyDecision = empty.check(
        RequestInfo("https://ads.test/x.js", "https://news.test/chapter", ResourceType.SCRIPT, "GET", false)
    )
    check("empty-block", emptyDecision.block)
    check("empty-target", emptyDecision.redirect == "empty", "got=${emptyDecision.redirect}")

    val mp4 = engineFor("||ads.test^\$media,mp4")
    val mp4Decision = mp4.check(
        RequestInfo("https://ads.test/x.mp4", "https://news.test/chapter", ResourceType.MEDIA, "GET", false)
    )
    check("mp4-block", mp4Decision.block)
    check("mp4-target", mp4Decision.redirect == "mp4", "got=${mp4Decision.redirect}")

    val remove = engineFor("*\$removeparam=utm_source")
    check(
        "removeparam-basic",
        remove.cleanUrl(
            "https://news.test/a?utm_source=x&id=2#frag",
            "https://news.test/chapter"
        ) == "https://news.test/a?id=2#frag"
    )
    check(
        "removeparam-no-change",
        remove.cleanUrl("https://news.test/a?id=2", "https://news.test/chapter") == null
    )
    check(
        "removeparam-no-query",
        remove.cleanUrl("https://news.test/a", "https://news.test/chapter") == null
    )

    val removeAll = engineFor("*\$removeparam")
    check(
        "removeparam-all",
        removeAll.cleanUrl(
            "https://news.test/a?utm_source=x&fbclid=y",
            "https://news.test/chapter"
        ) == "https://news.test/a"
    )

    val removeException = engineFor(
        "*\$removeparam=fbclid",
        "@@||keep.test^\$removeparam=fbclid"
    )
    check(
        "removeparam-exception-news",
        removeException.cleanUrl("https://news.test/a?fbclid=y&id=1", "https://news.test/") ==
            "https://news.test/a?id=1"
    )
    check(
        "removeparam-exception-keep",
        removeException.cleanUrl("https://keep.test/a?fbclid=y&id=1", "https://keep.test/") == null
    )

    val removeRegex = engineFor("*\$removeparam=/^utm_/")
    check(
        "removeparam-regex",
        removeRegex.cleanUrl(
            "https://news.test/a?utm_source=x&utm_medium=y&id=1",
            "https://news.test/"
        ) == "https://news.test/a?id=1"
    )

    val removeInvert = engineFor("*\$removeparam=~keep")
    check(
        "removeparam-invert",
        removeInvert.cleanUrl("https://news.test/a?a=1&keep=2", "https://news.test/") ==
            "https://news.test/a?keep=2"
    )

    val removeDomain = engineFor("*\$removeparam=utm_source,domain=news.test")
    check(
        "removeparam-domain-hit",
        removeDomain.cleanUrl("https://news.test/a?utm_source=x&id=1", "https://news.test/") ==
            "https://news.test/a?id=1"
    )
    check(
        "removeparam-domain-miss",
        removeDomain.cleanUrl("https://other.test/a?utm_source=x&id=1", "https://other.test/") == null
    )

    val removeTo = engineFor("*\$removeparam=ref,to=cdn.test")
    check(
        "removeparam-to-hit",
        removeTo.cleanUrl("https://cdn.test/a?ref=x&id=1", "https://news.test/") ==
            "https://cdn.test/a?id=1"
    )
    check(
        "removeparam-to-miss",
        removeTo.cleanUrl("https://other.test/a?ref=x&id=1", "https://news.test/") == null
    )

    val scriptlets = engineFor(
        "example.com##+js(json-prune, ads)",
        "example.com##+js(prevent-fetch, /ads\\.js/)",
        "example.com##+js(prevent-xhr, tracker)",
        "example.com##+js(no-setTimeout-if, /sponsor/)",
        "example.com##+js(set-cookie, seen, 1)",
        "example.com##+js(prevent-dialog, sponsored)"
    ).cosmeticFor("example.com").scriptlets
    check("scriptlet-json-prune", scriptlets.any { it.contains("JSON.parse") })
    check("scriptlet-prevent-fetch", scriptlets.any { it.contains("window.fetch") })
    check("scriptlet-prevent-xhr", scriptlets.any { it.contains("XMLHttpRequest") })
    check("scriptlet-timer", scriptlets.any { it.contains("setTimeout") })
    check("scriptlet-cookie", scriptlets.any { it.contains("document.cookie") })
    check("scriptlet-dialog", scriptlets.any { it.contains("window.alert") })

    val scriptletException = engineFor(
        "example.com##+js(set-constant, ads, false)",
        "example.com#@#+js(set-constant, ads, false)"
    ).cosmeticFor("example.com")
    check(
        "scriptlet-exception",
        scriptletException.scriptlets.none { it.contains("ads") }
    )

    val cosmeticException = engineFor(
        "example.com##.ad-box",
        "example.com#@#.ad-box"
    ).cosmeticFor("example.com")
    check("cosmetic-exception", !cosmeticException.hideSelectors.contains(".ad-box"))

    check("picker-id", AdBlockPicker.validSelector("#ad-slot"))
    check("picker-path", AdBlockPicker.validSelector("div.ad > span:nth-of-type(2)"))
    check("picker-newline", !AdBlockPicker.validSelector("div\nbody"))
    check("picker-separator", !AdBlockPicker.validSelector("div##body"))
    check("picker-empty", !AdBlockPicker.validSelector(""))
    check("picker-rule", AdBlockPicker.rule("example.com", ".ad") == "example.com##.ad")
    check("picker-rule-host", AdBlockPicker.rule("../evil", ".ad") == null)
    check("picker-rule-injection", AdBlockPicker.rule("example.com", "div#@#body") == null)
    check(
        "picker-sanitize",
        AdBlockPicker.sanitizeFilters("! comment\n\nexample.com##.ad\n" + "x".repeat(301))
            .let { it.size == 2 && it[0] == "! comment" && it[1] == "example.com##.ad" }
    )

    if (args.contains("--stats")) {
        val files = listOf(
            "easylist.txt",
            "easyprivacy.txt",
            "ublock-filters.txt",
            "ublock-annoyances.txt",
            "ublock-badware.txt",
            "novelspeak.txt"
        )
        val lines = ArrayList<String>(180_000)
        for (f in files) {
            File("$base/$f").forEachLine { lines.add(it) }
        }
        val t0 = System.currentTimeMillis()
        val parsed = FilterParser.parse(lines)
        val t1 = System.currentTimeMillis()
        val engine = AdBlockEngine.build(parsed.network, parsed.cosmetic, parsed.removeParams)
        val t2 = System.currentTimeMillis()
        println("parsed network=${parsed.network.size} cosmetic=${parsed.cosmetic.size} skipped=${parsed.skipped} in ${t1 - t0}ms")
        println("built in ${t2 - t1}ms")
        println(engine.debugInfo())
        println("stats=${engine.stats().networkRules}/${engine.stats().cosmeticRules} scriptlets=${engine.stats().scriptletRules}")

        fun probe(name: String, url: String, doc: String, type: Int) {
            val d = engine.check(app.novelspeak.adblock.RequestInfo(url, doc, type, "GET", false))
            println("$name -> block=${d.block} rule=${d.rule?.raw ?: "-"}")
        }
        probe("ad.doubleclick", "https://ad.doubleclick.net/ads.js", "https://empirenovel.com/chapter/1", app.novelspeak.adblock.ResourceType.SCRIPT)
        probe("doubleclick-popup", "https://doubleclick.net/popup", "https://empirenovel.com/chapter/1", app.novelspeak.adblock.ResourceType.DOCUMENT)
        println("popup document blocked=" + engine.shouldBlockDocument("https://doubleclick.net/popup", "https://empirenovel.com/chapter/1"))
        probe("googletagmanager", "https://www.googletagmanager.com/gtm.js", "https://empirenovel.com/chapter/1", app.novelspeak.adblock.ResourceType.SCRIPT)
        probe("google-analytics", "https://www.google-analytics.com/analytics.js", "https://empirenovel.com/chapter/1", app.novelspeak.adblock.ResourceType.SCRIPT)
        probe("first-party", "https://empirenovel.com/chapter/2", "https://empirenovel.com/chapter/1", app.novelspeak.adblock.ResourceType.SUBDOCUMENT)
        probe("cdn", "https://cdn.jsdelivr.net/npm/jquery/dist/jquery.min.js", "https://empirenovel.com/chapter/1", app.novelspeak.adblock.ResourceType.SCRIPT)

        // Target-page regression: first-party popunder script and its two ad containers.
        val target = "https://www.empirenovel.com/novel/my-werewolf-system/67"
        val popunder = engine.check(
            app.novelspeak.adblock.RequestInfo(
                "https://www.empirenovel.com/po.js", target,
                app.novelspeak.adblock.ResourceType.SCRIPT, "GET", false
            )
        )
        check(popunder.block) { "target popunder script was not blocked" }
        val hide = engine.cosmeticFor("www.empirenovel.com").hideSelectors
        check(hide.contains(".pub")) { "target .pub slot was not hidden" }
        check(hide.contains("#reader-bottom")) { "target #reader-bottom slot was not hidden" }
        println("target-page probes: ok")
    }

    println("$checks checks, $failures failure(s)")
    if (failures > 0) {
        println("$failures FAILURES")
        kotlin.system.exitProcess(1)
    }
    println("ALL PASS")
}
