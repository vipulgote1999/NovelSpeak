import app.novelspeak.adblock.AdBlockEngine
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
        val engine = AdBlockEngine.build(parsed.network, parsed.cosmetic)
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
