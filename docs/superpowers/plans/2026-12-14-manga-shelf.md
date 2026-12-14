# Manga Series Shelf MVP Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Persist imported manga (folder + CBZ/ZIP archive) as a reopenable shelf with resume position, per GOALS #1 and the Phase 2 ruling in `2026-12-14-suggested-features.md`.

**Architecture:** New pure-JVM `MangaShelfStore` (manual escaped-line document, modelled on `LibraryStore`/`CastStore` patterns) over the existing `LibraryStorage` seam, with a thin `PrefsMangaShelfStorage`. `MangaReaderActivity` upserts on successful folder/archive import, records the page from `onHighlight`, and reopens via the existing `importFolder`/`importArchive` paths. No playback-pipeline or OCR changes.

**Tech Stack:** Kotlin 2.2+, framework-only Android (no Gradle/AndroidX), host harness `tools/manga-shelf-test`.

**Spec:** `docs/superpowers/plans/2026-12-14-suggested-features.md` (Phase 2 ruling), `docs/competitive-analysis/big-feature-gaps-2026-12.md` §3.1/§5 B1, `docs/GOALS.md` (manga shelf + offline-first gate).

## Global Constraints

- Offline-first gate: shelf reads/writes are local files only; reopening uses the already-permitted SAF/archive paths; no network, no new permissions, no playback latency (progress writes are tiny preference writes on page change, throttled by page-change only).
- One file per commit by default, repo commit style. Host tests are plain Kotlin harnesses registered in `tools/host-tests.tsv`.
- Browser chapters are out of MVP scope (ruling below); folder + archive imports only — matching GOALS wording "keep imported chapters".

## Review Focus

1. **Reopen after permission loss:** an archive picked via VIEW intent may lack persistable permission — reopen must fail soft (toast + keep/remove entry), never crash. Folder trees take persistable permission already (`handlePickedFolder`).
2. **Resume page out of range:** a re-imported folder with fewer pages must clamp `lastPage` instead of scrolling past the end.
3. **Corrupt shelf document:** any malformed line is skipped; a fully corrupt document reads as an empty shelf and is overwritten on next write (LibraryStore semantics).
4. **Duplicate upserts:** re-importing the same source updates one entry (dedupe by exact `sourceUri`) and moves it to the top; `createdAt` is preserved.
5. **Progress write storms:** record only when the highlighted page actually changes — never per chunk/sentence.

## Scope ruling

Browser/provider chapters excluded from MVP: reopening them needs MainActivity's extractor, a separate task. Folder/archive reopen reuses the proven import paths unchanged. `lastPage` resume scrolls the feed on reopen; chunk-level resume waits for a later slice.

---

### Task 1: MangaShelfStore (pure) + prefs storage

**Files:**
- Create: `app/src/app/novelspeak/library/MangaShelfStore.kt`
- Create: `app/src/app/novelspeak/library/PrefsMangaShelfStorage.kt`
- Test: `tools/manga-shelf-test/TestMain.kt` + `tools/host-tests.tsv` row

**Interfaces:**
- Produces: `data class MangaShelfEntry(sourceUri: String, kind: String, title: String, pageCount: Int, lastPage: Int, createdAt: Long, updatedAt: Long)` with `KIND_FOLDER="folder"`, `KIND_ARCHIVE="archive"` constants on the store companion.
- Produces: `MangaShelfStore(storage: LibraryStorage, maxEntries: Int = 200)` with `upsert(sourceUri, kind, title, pageCount, now: Long = System.currentTimeMillis()): MangaShelfEntry?` (null on blank uri; preserves `createdAt` and clamped `lastPage` on re-import; strictly-increasing `updatedAt`), `recordPage(sourceUri, pageIndex): Boolean` (false when unknown/blank; clamps to `pageCount-1`; moves to top), `list(): List<MangaShelfEntry>` (newest `updatedAt` first), `get(sourceUri)`, `remove(sourceUri): Boolean`, `clear()`.
- Document format: header line `v1`, records `M\t<uri>\t<kind>\t<title>\t<pageCount>\t<lastPage>\t<createdAt>\t<updatedAt>` with `\`, tab, CR, LF escaped as `\\`, `\t`, `\r`, `\n`. Title clamped to 300 chars, uri to 2000. Malformed lines skipped.
- Produces: `PrefsMangaShelfStorage(context)` — `LibraryStorage` on key `manga_shelf_v1`, mirroring `PrefsCastStorage`.

- [ ] **Step 1: Write the failing harness** `tools/manga-shelf-test/TestMain.kt` (InMemoryStorage): upsert dedupe+top, recordPage moves top and clamps, unknown recordPage=false, blank uri upsert=null, re-import preserves lastPage (clamped when pageCount shrinks), remove, corrupt lines skipped, escaping round-trip (title with tab/newline/backslash), cap drops oldest, strictly-increasing updatedAt for equal `now`. Register `manga-shelf-test	manga,library` in `tools/host-tests.tsv`; run `tools/test-host.sh --check` then `--area=manga` → RED (unresolved `MangaShelfStore`).
- [ ] **Step 2: Implement MangaShelfStore.kt.** Commit `feat(manga): add shelf store`.
- [ ] **Step 3: Run** `tools/test-host.sh --area=manga` → PASS. Commit tests `test(manga): cover the shelf store` (TestMain.kt + host-tests.tsv).
- [ ] **Step 4: Add PrefsMangaShelfStorage.kt.** Commit `feat(manga): persist the shelf in preferences`.

### Task 2: Wire the shelf into MangaReaderActivity

**Files:**
- Modify: `app/src/app/novelspeak/MangaReaderActivity.kt`

**Interfaces:**
- Consumes: `MangaShelfStore(PrefsMangaShelfStorage(this))` (Task 1), `importFolder(treeUri)`, `importArchive(uri, displayName)`, `feedView.scrollToPage(page, smooth)`.
- Produces (private): `shelfStore`, `shelfSourceUri: String?`, `showShelfDialog()`, `reopenShelfEntry(entry)`, `recordShelfPage(pageIndex)` (page-change only).

- [ ] **Step 1: Track + upsert on import** — folder success sets `shelfSourceUri = treeUri.toString()` and upserts (`KIND_FOLDER`, folder title, page count); archive success (result non-null) upserts (`KIND_ARCHIVE`, `uri.toString()`, result title/pages). Worker-thread writes go through the store only; UI state updates stay on the existing `runOnUiThread` paths.
- [ ] **Step 2: Record progress** — in `onHighlight`, after `activePage` is set, call `recordShelfPage(cue.pageIndex)`; implementation no-ops unless the page changed since the last recorded page.
- [ ] **Step 3: Shelf dialog** — "Shelf" action beside "Open"; rows show title, kind label, page count, last page, date; tap reopens (folder → `importFolder(Uri.parse(sourceUri))`, archive → `importArchive(Uri.parse(sourceUri), title)`), then scrolls to clamped `lastPage` after pages load; per-row "Remove" deletes the entry. Empty shelf shows a plain message. Dialog is dismissed before reopening (threading rules).
- [ ] **Step 4: Verify** — `./build.sh` (desktop env per README) exit 0; `tools/test-host.sh --area=manga,library` PASS. Commit `feat(manga): shelf for imported chapters with resume`.
- [ ] **Step 5: Full gate** — `tools/test-all.sh --quick` exit 0 before any completion claim; push.
