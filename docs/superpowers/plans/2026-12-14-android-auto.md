# Android Auto Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Browse and play the library from Android Auto (Continue / Series / Recent / Manga archives), reusing the existing MediaSession and playback pipeline unchanged.

**Architecture:** Framework `MediaBrowserService` (no AndroidX, keeping the no-Gradle build) publishes PlaybackService's existing `MediaSession` token via a companion holder. Browsing logic is a new pure `AutoLibrary` over `LibraryStore` entries + manga shelf; playback delegates to the existing session callbacks plus new `onPlayFromMediaId`/`onPlayFromSearch` that launch MainActivity (library intent contract + auto-play extra) or MangaReaderActivity (archive extra).

**Tech Stack:** Kotlin 2.2+, framework Android APIs (`android.service.media.MediaBrowserService`, `android.media.browse.MediaBrowser`), host harness `tools/auto-library-test`.

**Spec:** `docs/superpowers/plans/2026-12-14-suggested-features.md` Phase 3 (B6), `big-feature-gaps-2026-12.md` §3.1 B6, `docs/GOALS.md` offline-first gate.

## Global Constraints

- Offline-first: browsing reads local stores only; playing a chapter reuses the normal extraction/TTS pipeline. No network beyond pages the user already opens. No new permissions (browser service is bound by the system/car).
- Framework-only build preserved: no AndroidX `MediaBrowserServiceCompat`.
- One file per commit. Verify `./build.sh` + `tools/test-all.sh --quick`; java-process sweep after every run.
- No DHU/device available this slice: service wiring is compile-verified + pure-logic tested; in-car behaviour is recorded unverified, not claimed.

## Review Focus

1. **Session identity:** Auto must control the *same* session PlaybackService updates (state/metadata/notification). The browser service publishes `PlaybackService.sharedSession`'s token; if the holder is stale (service destroyed), `onDestroy` clears it.
2. **FGS start from bind:** creating the session may require starting PlaybackService while bound in the background — Android 12+ can refuse; failure must degrade to an empty browse tree with a log line, never a crash.
3. **Play targets:** chapter mediaIds resolve through the *current* library entries (resume sentence from the entry); deleted entries resolve to null and play nothing.
4. **Folder manga excluded:** no folder intent extra exists in MangaReaderActivity, so Auto lists archives only (ruling below).
5. **Binder-thread discipline:** `onLoadChildren` detaches and computes on a worker thread; store reads are best-effort (exceptions → empty list).

## Rulings recorded before Task 1

- **Shared-session holder over session refactor:** PlaybackService already owns a correct session; moving ownership would risk the shipped playback path. Cost if wrong: two services to keep in sync (holder set in onCreate, cleared in onDestroy).
- **Archives only for Auto manga:** folder reopen has no activity entry point yet. Cost if wrong: folder chapters absent from the car list until an intent extra lands.
- **No MediaSession queue in v1:** browse + playFromMediaId/search only. Cost if wrong: Auto "play next" uses session skip-to-next (sentence skip), not queue advance.
- **Work on main** — established workflow.

---

### Task 1: AutoLibrary (pure browsing/play-target logic)

**Files:**
- Create: `app/src/app/novelspeak/library/AutoLibrary.kt`
- Test: `tools/auto-library-test/TestMain.kt` + `tools/host-tests.tsv` row

**Interfaces:**
- Produces: `AutoLibrary.AutoItem(mediaId: String, title: String, subtitle: String, browsable: Boolean, uri: String?)`.
- Produces: `AutoLibrary.rootItems(): List<AutoItem>` — Continue/Series/Recent/Manga browsable roots.
- Produces: `AutoLibrary.children(parentId: String, entries: List<LibraryEntry>, shelf: List<MangaShelfEntry>): List<AutoItem>` — continue = newest unfinished entry; series = latest per `SeriesGrouping` group (max 10); recent = first 10 entries; manga = archive-kind shelf entries (max 10); unknown parent → empty.
- Produces: `AutoLibrary.search(entries, query): LibraryEntry?` — title/site contains, newest `updatedAt` first.
- Produces: `AutoLibrary.PlayTarget` sealed (`Chapter(url, resumeSentence)`, `MangaArchive(uri)`) and `parsePlayTarget(mediaId, entries, shelf): PlayTarget?`.

- [ ] **Step 1: Write failing tests**: root items; continue picks newest unfinished (skips finished); series dedupes to latest per group; recent cap; manga archives-only filter; search hit/miss; parsePlayTarget chapter (with resume index), manga archive, unknown/garbage → null.
- [ ] **Step 2: Run** `tools/test-host.sh --area=auto` → RED.
- [ ] **Step 3: Implement AutoLibrary.kt.** Commit `feat(auto): add media-browser library model`.
- [ ] **Step 4: Commit tests** `test(auto): cover media-browser library model`. Run `--area=auto` → PASS.

### Task 2: Shared session holder + play-from-media-id/search in PlaybackService

**Files:**
- Modify: `app/src/app/novelspeak/PlaybackService.kt`

**Interfaces:**
- Consumes: `AutoLibrary.parsePlayTarget/search`, `LibraryStore`, `MangaShelfStore` (best-effort reads).
- Produces: companion `@Volatile var sharedSession: MediaSession?` (set after session creation, cleared in `onDestroy` before release); session callback `onPlayFromMediaId` / `onPlayFromSearch` launching MainActivity (ACTION_VIEW + `EXTRA_RESUME_SENTENCE` + `EXTRA_FROM_LIBRARY` + `EXTRA_AUTO_PLAY`) or MangaReaderActivity (`EXTRA_ARCHIVE_URI`), `FLAG_ACTIVITY_NEW_TASK`.

- [ ] **Step 1:** Add holder + callback overrides + `playAutoTarget(target)` helper.
- [ ] **Step 2:** Verify `./build.sh` exit 0. Commit `feat(auto): play media-browser selections through the shared session`.

### Task 3: AutoBrowserService + manifest + MainActivity auto-play

**Files:**
- Create: `app/src/app/novelspeak/AutoBrowserService.kt`
- Modify: `app/AndroidManifest.xml` (service, exported, `android.media.browse.MediaBrowserService` intent-filter)
- Modify: `app/src/app/novelspeak/MainActivity.kt` (auto-play after extraction when requested)
- Modify: `app/src/app/novelspeak/LibraryActivity.kt` (`EXTRA_AUTO_PLAY` const beside the other intent extras)

**Interfaces:**
- Consumes: `AutoLibrary`, `PlaybackService.sharedSession`, `PlaybackService.start`-equivalent refresh start.
- Produces: `AutoBrowserService.onGetRoot` → root; `onLoadChildren` detach+worker; `onCreate` publishes session token (starting PlaybackService with ACTION_REFRESH first, failure logged).

- [ ] **Step 1:** Implement service + manifest entry.
- [ ] **Step 2:** MainActivity: read `EXTRA_AUTO_PLAY` in the VIEW-intent branch into a field; after extraction resume handling, `reader.play()` when set (cleared after use).
- [ ] **Step 3: Verify** `./build.sh` exit 0 (dex contains AutoBrowserService), `tools/test-all.sh --quick` exit 0, java sweep clean. Commits per file. Push.
