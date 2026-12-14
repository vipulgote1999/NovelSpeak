package app.novelspeak

import app.novelspeak.library.SeriesGrouping

/**
 * Extractive "Previously on …" recap + character glossary over already-extracted sentences.
 *
 * No generation and no model: the glossary finds repeated capitalized names (multiword
 * names and mid-sentence capitals; sentence-initial single words are mostly ordinary
 * sentence openers and are ignored), and the recap selects the most name-dense, edge-placed
 * sentences of the previous chapter in their original order. Every recap sentence is the
 * author's own text, and the input is bounded to chapters already loaded — spoiler-safe by
 * construction.
 *
 * Pure JVM (no Android imports) — covered by `tools/recap-test`.
 */
object RecapBuilder {

    data class GlossaryEntry(
        val name: String,
        val count: Int,
        val firstSentenceIndex: Int
    )

    private val NAME = Regex("""\b[A-Z][a-z]+(?:\s+[A-Z][a-z]+)*\b""")
    private val WHITESPACE = Regex("""\s+""")

    /** First-token stopwords that start phrases but are not names ("The Bridge", "Chapter 4"). */
    private val STOP_FIRST_TOKENS = setOf("the", "a", "an", "chapter", "prologue", "epilogue", "part")

    /**
     * Repeated capitalized names in [sentences], most frequent first. Sentence-initial
     * single-word matches are excluded (ordinary openers like "Nothing"); multiword matches
     * count anywhere. Canonical casing is the most frequent exact form.
     */
    fun extractGlossary(
        sentences: List<String>,
        minCount: Int = 3,
        maxEntries: Int = 40
    ): List<GlossaryEntry> {
        val byLower = LinkedHashMap<String, MutableList<Pair<String, Int>>>()
        sentences.forEachIndexed { index, sentence ->
            for (match in NAME.findAll(sentence)) {
                val name = match.value
                val singleToken = !name.contains(' ')
                val atStart = sentence.indexOfFirst { !it.isWhitespace() } == match.range.first
                if (singleToken && atStart) continue
                if (name.substringBefore(' ').lowercase() in STOP_FIRST_TOKENS) continue
                byLower.getOrPut(name.lowercase()) { mutableListOf() }.add(name to index)
            }
        }
        val min = minCount.coerceAtLeast(1)
        return byLower.entries
            .mapNotNull { (_, hits) ->
                if (hits.size < min) return@mapNotNull null
                val canonical = hits.groupingBy { it.first }.eachCount()
                    .maxByOrNull { it.value }?.key ?: hits.first().first
                GlossaryEntry(canonical, hits.size, hits.first().second)
            }
            .sortedWith(compareByDescending<GlossaryEntry> { it.count }.thenBy { it.firstSentenceIndex })
            .take(maxEntries.coerceAtLeast(0))
    }

    /**
     * Header plus up to [maxSentences] salient sentences from [sentences] (the previous
     * chapter only), in original order. Empty when fewer than 3 sentences are available.
     */
    fun recapSentences(
        previousChapterTitle: String,
        sentences: List<String>,
        maxSentences: Int = 5
    ): List<String> {
        if (sentences.size < 3 || maxSentences <= 0) return emptyList()
        val names = extractGlossary(sentences, minCount = 2, maxEntries = 60)
            .map { it.name.lowercase() }
        val scored = sentences.mapIndexed { index, sentence ->
            var score = 0
            val lower = sentence.lowercase()
            for (name in names) {
                score += 2 * countOccurrences(lower, name)
            }
            if (index < 2 || index >= sentences.size - 2) score += 1
            if (sentence.length in 40..220) score += 1
            Triple(index, score, sentence)
        }
        val picked = scored
            .sortedWith(compareByDescending<Triple<Int, Int, String>> { it.second }.thenBy { it.first })
            .take(maxSentences)
            .sortedBy { it.first }
        if (picked.isEmpty()) return emptyList()
        val base = SeriesGrouping.baseTitle(previousChapterTitle)
        val header = if (base.isBlank()) "Previously." else "Previously on $base."
        return listOf(header) + picked.map { it.third }
    }

    private fun countOccurrences(haystack: String, needle: String): Int {
        if (needle.isEmpty()) return 0
        var count = 0
        var from = 0
        while (true) {
            val at = haystack.indexOf(needle, from)
            if (at < 0) return count
            count++
            from = at + needle.length
        }
    }
}
