import app.novelspeak.RecapBuilder

/**
 * Host-side harness for the extractive recap builder: glossary extraction from capitalized
 * names and salience-based sentence selection for "Previously on …" recaps.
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

    val sentences = listOf(
        "The rain fell over the road.",
        "Mara Quinn looked at the map and frowned.",
        "Nothing moved in the dark forest ahead of them.",
        "Mara Quinn whispered that the bridge was broken.",
        "Tom Ellery laughed and shouldered his pack.",
        "The bridge had fallen weeks ago, Mara Quinn said grimly.",
        "Tom Ellery tied a rope around the old oak.",
        "By dawn the whole valley was flooded."
    )

    // Glossary: repeated mid-sentence and multiword names win; openers do not.
    val glossary = RecapBuilder.extractGlossary(sentences)
    val names = glossary.map { it.name to it.count }
    check("glossary finds Mara Quinn x3", names.contains("Mara Quinn" to 3), names.toString())
    check("glossary finds Tom Ellery x2 (min 3 default excludes)", !names.contains("Tom Ellery" to 2), names.toString())
    val glossary2 = RecapBuilder.extractGlossary(sentences, minCount = 2)
    check(
        "glossary minCount=2 finds Tom Ellery",
        glossary2.map { it.name to it.count }.contains("Tom Ellery" to 2),
        glossary2.toString()
    )
    check("glossary excludes sentence-initial singles", glossary.none { it.name == "The" || it.name == "Nothing" }, glossary.toString())
    check("glossary first index tracked", glossary.firstOrNull { it.name == "Mara Quinn" }?.firstSentenceIndex == 1)
    check("glossary sorted by count desc", glossary.zipWithNext().all { (a, b) -> a.count >= b.count })

    // Recap: header + salient sentences in original order, nothing beyond the input.
    val recap = RecapBuilder.recapSentences("Mara Quinn - Chapter 4: The Bridge", sentences)
    check("recap non-empty", recap.isNotEmpty())
    eq("recap header uses base title", recap.firstOrNull(), "Previously on Mara Quinn.")
    val body = recap.drop(1)
    check("recap body sentences come from input", body.all { it in sentences }, body.toString())
    check("recap keeps original order", body == body.sortedBy { sentences.indexOf(it) }, body.toString())
    check("recap includes a name-dense sentence", body.any { it.contains("Mara Quinn") }, body.toString())
    check("recap within max", body.size <= 5, "${body.size}")

    // Degenerate inputs.
    eq("recap of two sentences is empty", RecapBuilder.recapSentences("X Chapter 1", sentences.take(2)), emptyList<String>())
    eq("recap of nothing is empty", RecapBuilder.recapSentences("X", emptyList()), emptyList<String>())
    eq(
        "recap header falls back without a title",
        RecapBuilder.recapSentences("", sentences).firstOrNull(), "Previously."
    )

    if (failures > 0) {
        println("$failures FAILURES")
        kotlin.system.exitProcess(1)
    }
    println("ALL PASS ($checks checks)")
}
