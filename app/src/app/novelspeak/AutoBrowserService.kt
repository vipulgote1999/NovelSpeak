package app.novelspeak

import android.content.Intent
import android.media.browse.MediaBrowser
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.service.media.MediaBrowserService
import app.novelspeak.library.AutoLibrary
import app.novelspeak.library.LibraryEntry
import app.novelspeak.library.LibraryStore
import app.novelspeak.library.MangaShelfEntry
import app.novelspeak.library.MangaShelfStore
import app.novelspeak.library.PrefsLibraryStorage
import app.novelspeak.library.PrefsMangaShelfStorage

/**
 * Android Auto media browser over the existing library.
 *
 * Framework `MediaBrowserService` (no AndroidX, keeping the hermetic build). It publishes
 * PlaybackService's live `MediaSession` token, so the car dashboard drives the one session
 * the notification and headset controls already use — no second player, no queue fork.
 * Browsing reads the local stores on a worker thread (`onLoadChildren` detaches); playback
 * selection resolves through `AutoLibrary.parsePlayTarget` in the session callback.
 *
 * PlaybackService is started with ACTION_REFRESH (session creation only, no playback) when
 * the car binds; on Android 12+ that background FGS start can be refused, in which case we
 * log and serve an empty tree instead of crashing.
 */
class AutoBrowserService : MediaBrowserService() {

    override fun onCreate() {
        super.onCreate()
        try {
            val intent = Intent(this, PlaybackService::class.java)
                .setAction(PlaybackService.ACTION_REFRESH)
            if (Build.VERSION.SDK_INT >= 26) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
        } catch (t: Throwable) {
            DiagLog.exception(this, "auto playback service start rejected", t)
        }
        publishSessionToken()
    }

    override fun onGetRoot(
        clientPackageName: String,
        clientUid: Int,
        rootHints: Bundle?
    ): BrowserRoot {
        publishSessionToken()
        return BrowserRoot(AutoLibrary.ROOT, null)
    }

    override fun onLoadChildren(
        parentId: String,
        result: Result<MutableList<MediaBrowser.MediaItem>>
    ) {
        result.detach()
        Thread({
            val items = try {
                AutoLibrary.children(parentId, autoEntries(), autoShelf())
                    .map { toMediaItem(it) }
                    .toMutableList()
            } catch (t: Throwable) {
                DiagLog.exception(this, "auto browse failed", t)
                mutableListOf()
            }
            result.sendResult(items)
        }, "ns-auto-browse").start()
    }

    private fun publishSessionToken() {
        val token = PlaybackService.sharedSession?.sessionToken
        if (token != null) {
            try {
                setSessionToken(token)
            } catch (t: Throwable) {
                DiagLog.exception(this, "auto setSessionToken failed", t)
            }
        } else {
            DiagLog.line(this, "auto session token unavailable at bind time")
        }
    }

    private fun autoEntries(): List<LibraryEntry> = try {
        LibraryStore(PrefsLibraryStorage(this)).listEntries()
    } catch (t: Throwable) {
        DiagLog.exception(this, "auto library read failed", t)
        emptyList()
    }

    private fun autoShelf(): List<MangaShelfEntry> = try {
        MangaShelfStore(PrefsMangaShelfStorage(this)).list()
    } catch (t: Throwable) {
        DiagLog.exception(this, "auto shelf read failed", t)
        emptyList()
    }

    private fun toMediaItem(item: AutoLibrary.AutoItem): MediaBrowser.MediaItem {
        val builder = android.media.MediaDescription.Builder()
            .setMediaId(item.mediaId)
            .setTitle(item.title)
            .setSubtitle(item.subtitle)
        if (!item.uri.isNullOrBlank()) {
            builder.setMediaUri(Uri.parse(item.uri))
        }
        val flags = if (item.browsable) {
            MediaBrowser.MediaItem.FLAG_BROWSABLE
        } else {
            MediaBrowser.MediaItem.FLAG_PLAYABLE
        }
        return MediaBrowser.MediaItem(builder.build(), flags)
    }
}
