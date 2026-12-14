package app.novelspeak.library

/**
 * Pure chain/dedupe logic for web-novel update checks.
 *
 * Given the first next-chapter URL after the latest read chapter, [newChapterUrls] follows
 * next links (via the caller's fetcher) up to a small cap, stopping on dead ends, self
 * loops and cycles. [signature] + [shouldNotify] dedupe notifications per series so a
 * series notified once stays silent until the reader advances and the first-new URL moves.
 *
 * Pure JVM (no Android imports) — covered by `tools/update-check-test`.
 */
object UpdateChecks {

    /** Default cap on chain fetches per series per check run. */
    const val MAX_CHAIN_STEPS = 3

    /**
     * Collects up to [maxSteps] new-chapter URLs starting at [firstNextUrl].
     * [follow] returns the next URL after the given one, or null at the series end.
     */
    fun newChapterUrls(
        firstNextUrl: String?,
        maxSteps: Int = MAX_CHAIN_STEPS,
        follow: (String) -> String?
    ): List<String> {
        val cap = maxSteps.coerceIn(1, 10)
        val out = ArrayList<String>(cap)
        val visited = HashSet<String>()
        var current: String? = firstNextUrl?.trim()?.takeIf { it.isNotEmpty() }
        while (current != null && out.size < cap && visited.add(current)) {
            out.add(current)
            if (out.size >= cap) break
            current = follow(current)?.trim()?.takeIf { it.isNotEmpty() }
        }
        return out
    }

    /** Stable per-series notification identity: series key + first new chapter URL. */
    fun signature(seriesKey: String, firstNewUrl: String): String =
        seriesKey.trim() + "|" + firstNewUrl.trim()

    fun shouldNotify(signature: String, notified: Set<String>): Boolean =
        signature.isNotBlank() && signature !in notified
}
