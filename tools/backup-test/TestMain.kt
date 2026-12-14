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

    if (failures > 0) {
        println("$failures FAILURES")
        kotlin.system.exitProcess(1)
    }
    println("ALL PASS ($checks checks)")
}
