import app.novelspeak.library.InMemoryStorage
import app.novelspeak.library.MangaShelfStore

/**
 * Host-side harness for [MangaShelfStore]: dedupe by source uri, newest-first ordering,
 * page-progress recording with clamping, escaping round-trip, corrupt-line tolerance and
 * the entry cap.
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

    val storage = InMemoryStorage()
    val store = MangaShelfStore(storage)

    eq("empty shelf lists nothing", store.list().size, 0)
    eq("blank uri upsert is null", store.upsert("  ", MangaShelfStore.KIND_FOLDER, "X", 10, now = 100L), null)
    eq("recordPage unknown is false", store.recordPage("content://x", 3), false)
    eq("get unknown is null", store.get("content://x"), null)

    val a = store.upsert("content://a", MangaShelfStore.KIND_FOLDER, "Alpha", 20, now = 1_000L)
    check("upsert returns entry", a != null && a.title == "Alpha" && a.lastPage == 0 && a.pageCount == 20)
    store.upsert("content://b", MangaShelfStore.KIND_ARCHIVE, "Beta", 12, now = 2_000L)
    eq("newest first", store.list().map { it.title }, listOf("Beta", "Alpha"))

    // Re-import of the same source: one entry, createdAt preserved, moved to top.
    val a2 = store.upsert("content://a", MangaShelfStore.KIND_FOLDER, "Alpha", 20, now = 3_000L)
    eq("re-import dedupes", store.list().size, 2)
    eq("re-import preserves createdAt", a2?.createdAt, 1_000L)
    eq("re-import moves to top", store.list().first().sourceUri, "content://a")

    // Progress: moves to top, clamps into range.
    check("recordPage known is true", store.recordPage("content://b", 5))
    eq("recordPage moves to top", store.list().first().sourceUri, "content://b")
    eq("recordPage stores page", store.get("content://b")?.lastPage, 5)
    store.recordPage("content://b", 999)
    eq("recordPage clamps to last page", store.get("content://b")?.lastPage, 11)
    store.recordPage("content://b", -3)
    eq("recordPage clamps negative to 0", store.get("content://b")?.lastPage, 0)

    // Re-import with fewer pages clamps the stored resume page.
    store.recordPage("content://a", 19)
    val a3 = store.upsert("content://a", MangaShelfStore.KIND_FOLDER, "Alpha", 4, now = 9_000L)
    eq("re-import clamps lastPage to new pageCount", a3?.lastPage, 3)

    // Strictly increasing updatedAt even for identical timestamps.
    val s2 = MangaShelfStore(InMemoryStorage())
    val e1 = s2.upsert("content://1", MangaShelfStore.KIND_FOLDER, "One", 1, now = 500L)
    val e2 = s2.upsert("content://2", MangaShelfStore.KIND_FOLDER, "Two", 1, now = 500L)
    check("updatedAt strictly increasing", (e2?.updatedAt ?: 0L) > (e1?.updatedAt ?: Long.MAX_VALUE))

    // Escaping round-trip: tab, newline, backslash and unicode in titles/uris survive.
    val s3Storage = InMemoryStorage()
    val s3 = MangaShelfStore(s3Storage)
    val trickyTitle = "Tab\there\nNew line\\back ünïcode"
    s3.upsert("content://tricky\turi", MangaShelfStore.KIND_ARCHIVE, trickyTitle, 7, now = 10L)
    val reloaded = MangaShelfStore(s3Storage)
    eq("escaping round-trips title", reloaded.list().firstOrNull()?.title, trickyTitle)
    eq("escaping round-trips uri", reloaded.list().firstOrNull()?.sourceUri, "content://tricky\turi")

    // Corrupt lines are skipped; valid records still load.
    val corrupt = InMemoryStorage("v1\nGARBAGE\nM\tonly-one-field\nM\tcontent://ok\tfolder\tOkay\t3\t1\t10\t20\n")
    val s4 = MangaShelfStore(corrupt)
    eq("corrupt lines skipped", s4.list().map { it.title }, listOf("Okay"))

    // Cap drops the oldest entries.
    val s5 = MangaShelfStore(InMemoryStorage(), maxEntries = 3)
    for (i in 0 until 6) {
        s5.upsert("content://$i", MangaShelfStore.KIND_FOLDER, "T$i", 1, now = 100L + i)
    }
    eq("cap keeps newest", s5.list().map { it.title }, listOf("T5", "T4", "T3"))

    // Remove + clear.
    check("remove known is true", store.remove("content://a"))
    eq("remove drops entry", store.get("content://a"), null)
    check("remove unknown is false", !store.remove("content://a"))
    store.clear()
    eq("clear empties shelf", store.list().size, 0)

    if (failures > 0) {
        println("$failures FAILURES")
        kotlin.system.exitProcess(1)
    }
    println("ALL PASS ($checks checks)")
}
