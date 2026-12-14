package app.novelspeak

/**
 * Pure decisions for the repeat-each-sentence setting (0 = off, the shipped default).
 *
 * [repeatTimes] counts *extra* plays of every sentence (NaturalReader's "repeat up to 5x"):
 * 1 plays each sentence twice in total. While repeat is on, look-ahead rendering is capped
 * at the cursor ([lookAheadLimit] = 0): audio rendered ahead would otherwise sit in the
 * player queue *before* a replayed sentence and play out of order. That is an opt-in
 * latency tradeoff; with repeat off every existing path is unchanged.
 *
 * Pure JVM (no Android imports) — covered by `tools/preroll-policy-test`.
 */
object RepeatPolicy {

    /** Hard ceiling on extra plays per sentence. */
    const val MAX_REPEATS = 5

    /** Highest look-ahead the pump may request (mirrors Reader's prefetch clamp). */
    const val MAX_LOOKAHEAD = 5

    fun enabled(repeatTimes: Int): Boolean = repeatTimes.coerceIn(0, MAX_REPEATS) > 0

    /** True while the sentence that just completed must be played again. */
    fun shouldRepeat(repeatTimes: Int, repeatsDone: Int): Boolean =
        repeatsDone < repeatTimes.coerceIn(0, MAX_REPEATS)

    /**
     * Look-ahead the pump may use: none while repeating (see class doc), otherwise the
     * requested depth coerced into 0..[MAX_LOOKAHEAD].
     */
    fun lookAheadLimit(repeatTimes: Int, requested: Int): Int =
        if (enabled(repeatTimes)) 0 else requested.coerceIn(0, MAX_LOOKAHEAD)
}
