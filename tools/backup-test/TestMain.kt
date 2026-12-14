import app.novelspeak.BackupCodec

/**
 * Host-side harness for the library backup encoder ([BackupCodec]): deterministic,
 * sorted-key JSON with proper string escaping and a hard size cap.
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

    // Empty entries still encode a valid, recognisable skeleton.
    val empty = BackupCodec.encode(1, 42L, emptyMap())
    eq(
        "empty skeleton",
        empty,
        "{\"format\":\"novelspeak-backup\",\"version\":1,\"createdAtEpochMs\":42,\"entries\":{}}"
    )

    // Keys are sorted regardless of map iteration order.
    val sorted = BackupCodec.encode(1, 7L, mapOf("zeta" to "2", "alpha" to "1", "mid" to "3"))
    check(
        "keys sorted",
        sorted.indexOf("\"alpha\"") < sorted.indexOf("\"mid\"") &&
            sorted.indexOf("\"mid\"") < sorted.indexOf("\"zeta\""),
        sorted
    )

    // Escaping: quote, backslash, newline, tab, and a raw control char.
    val escaped = BackupCodec.encode(1, 1L, mapOf("k\"ey" to "a\"b\\c\nd\tef"))
    check("quote escaped", escaped.contains("a\\\"b"), escaped)
    check("backslash escaped", escaped.contains("b\\\\c"), escaped)
    check("newline escaped", escaped.contains("c\\nd"), escaped)
    check("tab escaped", escaped.contains("d\\te"), escaped)
    check("control char escaped", escaped.contains("e\\u0001f"), escaped)
    check("key escaped", escaped.contains("\"k\\\"ey\""), escaped)

    // Size cap: output never exceeds MAX_BYTES (UTF-8), and the drop order is
    // deterministic (sorted keys; later keys dropped first).
    val big = linkedMapOf<String, String>()
    for (i in 0 until 40) big["k%02d".format(i)] = "x".repeat(50_000)
    val capped = BackupCodec.encode(3, 9L, big)
    val cappedBytes = capped.toByteArray(Charsets.UTF_8).size
    check("cap respected", cappedBytes <= BackupCodec.MAX_BYTES, "bytes=$cappedBytes")
    check("cap keeps earliest sorted keys", capped.contains("\"k00\""), capped.take(120))
    check("cap drops latest sorted keys", !capped.contains("\"k39\""))
    check("cap output still closes", capped.endsWith("}}"))

    // ---- decode: round-trip and rejections ----
    val original = mapOf("b" to "two \"quoted\" \\ slash\nnewlinetab", "a" to "ünïcödé")
    val encoded = BackupCodec.encode(1, 123456789L, original)
    val decoded = BackupCodec.decode(encoded)
    check("decode round-trips", decoded != null)
    eq("decode version", decoded?.formatVersion, 1)
    eq("decode createdAt", decoded?.createdAtEpochMs, 123456789L)
    eq("decode entries", decoded?.entries, original)
    check("decode tolerates whitespace", BackupCodec.decode("  \n$encoded  ") != null)
    check("decode rejects wrong format", BackupCodec.decode(encoded.replace("novelspeak-backup", "other")) == null)
    check("decode rejects future version", BackupCodec.decode(encoded.replace("\"version\":1", "\"version\":2")) == null)
    check("decode rejects truncated", BackupCodec.decode(encoded.dropLast(10)) == null)
    check("decode rejects trailing garbage", BackupCodec.decode("$encoded xyz") == null)
    check(
        "decode rejects non-string entry",
        BackupCodec.decode("{\"format\":\"novelspeak-backup\",\"version\":1,\"createdAtEpochMs\":1,\"entries\":{\"a\":5}}") == null
    )
    check(
        "decode rejects missing entries",
        BackupCodec.decode("{\"format\":\"novelspeak-backup\",\"version\":1,\"createdAtEpochMs\":1}") == null
    )
    check("decode rejects empty", BackupCodec.decode("") == null)
    check("decode rejects garbage", BackupCodec.decode("not json") == null)
    val oversized = " ".repeat(BackupCodec.MAX_DECODE_BYTES + 16) + encoded
    check("decode rejects oversized input", BackupCodec.decode(oversized) == null)

    // ---- key classification (registry audited against Prefs getters) ----
    fun kind(key: String) = BackupCodec.keyKind(key)
    eq("kind int", kind("threads"), BackupCodec.KeyKind.INT)
    eq("kind kokoro_sid int", kind("kokoro_sid"), BackupCodec.KeyKind.INT)
    eq("kind float", kind("speed"), BackupCodec.KeyKind.FLOAT)
    eq("kind bool", kind("nnapi"), BackupCodec.KeyKind.BOOLEAN)
    eq("kind set", kind("adblock_allow_sites"), BackupCodec.KeyKind.STRING_SET)
    eq("kind reader_off_sites set", kind("reader_off_sites"), BackupCodec.KeyKind.STRING_SET)
    eq("kind string engine", kind("engine"), BackupCodec.KeyKind.STRING)
    eq("kind string doc", kind("library_v1"), BackupCodec.KeyKind.STRING)
    eq("kind string cast doc", kind("cast_v1"), BackupCodec.KeyKind.STRING)
    eq("kind string shelf doc", kind("manga_shelf_v1"), BackupCodec.KeyKind.STRING)
    eq("kind site rules prefix", kind("pron_rules_site_example.com"), BackupCodec.KeyKind.STRING)
    eq("kind pocket path denied", kind("pocket_voice"), BackupCodec.KeyKind.DENY)
    eq("kind tuning denied", kind("tuning_v3"), BackupCodec.KeyKind.DENY)
    eq("kind unknown skipped", kind("some_future_key"), BackupCodec.KeyKind.SKIP)
    eq("kind feed url string", kind("feed_last_url"), BackupCodec.KeyKind.STRING)
    eq("kind recap bool", kind("recap_before_next_chapter"), BackupCodec.KeyKind.BOOLEAN)
    eq("kind update enabled bool", kind("update_check_enabled"), BackupCodec.KeyKind.BOOLEAN)
    eq("kind update last-run int", kind("update_last_check_sec"), BackupCodec.KeyKind.INT)
    eq("kind update notified set", kind("update_check_notified"), BackupCodec.KeyKind.STRING_SET)

    if (failures > 0) {
        println("$failures FAILURES")
        kotlin.system.exitProcess(1)
    }
    println("ALL PASS ($checks checks)")
}
