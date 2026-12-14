package app.novelspeak

/**
 * Deterministic encoder for the library backup file (export-only v1; restore is a later
 * phase). Hand-rolled JSON so the format is byte-for-byte identical on device and in the
 * host harness, with no Android `org.json` dependency on the test path.
 *
 * Shape: `{"format":"novelspeak-backup","version":N,"createdAtEpochMs":X,"entries":{...}}`
 * Entry keys are emitted in sorted order. The output never exceeds [MAX_BYTES] UTF-8 bytes:
 * once the cap would be exceeded, later (sorted-last) entries are dropped deterministically
 * and the object is still closed correctly.
 *
 * Pure JVM, no Android imports — covered by `tools/backup-test/TestMain.kt`.
 */
object BackupCodec {

    /** Hard ceiling on the backup file size (1 MiB of UTF-8). */
    const val MAX_BYTES: Int = 1_048_576

    fun encode(formatVersion: Int, createdAtEpochMs: Long, entries: Map<String, String>): String {
        val sb = StringBuilder()
        sb.append("{\"format\":\"novelspeak-backup\",\"version\":")
        sb.append(formatVersion)
        sb.append(",\"createdAtEpochMs\":")
        sb.append(createdAtEpochMs)
        sb.append(",\"entries\":{")
        var bytes = sb.toString().toByteArray(Charsets.UTF_8).size + 2 // reserve closing "}}"
        var first = true
        for (key in entries.keys.sorted()) {
            val chunk = StringBuilder()
            if (!first) chunk.append(',')
            chunk.append(escape(key)).append(':').append(escape(entries[key] ?: ""))
            val chunkBytes = chunk.toString().toByteArray(Charsets.UTF_8).size
            if (bytes + chunkBytes > MAX_BYTES) break
            sb.append(chunk)
            bytes += chunkBytes
            first = false
        }
        sb.append("}}")
        return sb.toString()
    }

    /** JSON string literal (with surrounding quotes) for [value]. */
    private fun escape(value: String): String {
        val sb = StringBuilder(value.length + 2)
        sb.append('"')
        for (c in value) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c.code < 0x20) {
                    sb.append("\\u")
                    sb.append(c.code.toString(16).padStart(4, '0'))
                } else {
                    sb.append(c)
                }
            }
        }
        sb.append('"')
        return sb.toString()
    }
}
