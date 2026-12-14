package app.novelspeak.library

import android.content.Context

/**
 * [LibraryStorage] backed by one string preference, separate from the library document.
 *
 * Mirrors [PrefsCastStorage]: same `novelspeak` preference file so the existing
 * backup/clear behaviour covers the shelf, with its own key (`manga_shelf_v1`) so shelf
 * writes never touch the library document. Reads and writes are best-effort — a failure
 * returns null / is swallowed rather than crashing the reader.
 */
class PrefsMangaShelfStorage(context: Context) : LibraryStorage {

    private val prefs = context.applicationContext.getSharedPreferences(
        PREFS_FILE,
        Context.MODE_PRIVATE
    )

    override fun read(): String? = try {
        prefs.getString(KEY, null)
    } catch (t: Throwable) {
        null
    }

    override fun write(value: String) {
        try {
            prefs.edit().putString(KEY, value).apply()
        } catch (t: Throwable) {
            // Best-effort: losing a shelf update is better than interrupting reading.
        }
    }

    companion object {
        /** The single string preference holding the whole shelf document. */
        const val KEY = "manga_shelf_v1"

        /** Same preference file as [PrefsLibraryStorage] ("novelspeak"). */
        const val PREFS_FILE = "novelspeak"
    }
}
