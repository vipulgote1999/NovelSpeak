# Manga folder import Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Pick a folder tree from the manga reader, scan its image files recursively in natural order, and open them through the existing OCR/TTS pipeline.

**Status:** Completed and shipped in NovelSpeak 1.8.0 (versionCode 24). Verified on the API 35 emulator with a shuffled nested folder (4 pages, page 1 OCR, playback started).

**Architecture:** Add an Android-free `MangaFolder` policy for image filtering, natural path order and folder titles. `MangaReaderActivity` gets a third Open choice (`Folder`), uses `ACTION_OPEN_DOCUMENT_TREE`, walks the tree with `DocumentsContract` child queries on a worker thread, and feeds `content://` page URIs into `setPages`.

**Tech Stack:** Kotlin/JVM policy + Android Storage Access Framework, existing `MangaPageSource`/`MangaSession` pipeline.

## Global Constraints

- No Gradle, Hilt, Robolectric, Espresso or JUnit.
- One file per commit; run `tools/test-host.sh --area=manga` after policy changes.
- Cap the scan so a huge tree cannot freeze the reader; skip hidden/macOS/non-image entries.
- Folder import must not regress image-picker or CBZ/ZIP import.

## Review Focus

- **Natural order:** `001.png`, `002.png`, `010.png` must open in that order even when the provider returns them shuffled.
- **Nested folders:** `chapter2/page1.png` sorts before `chapter10/page1.png`.
- **Junk:** `.hidden`, `__MACOSX`, `Thumbs.db`, text and video entries are ignored.
- **Huge trees:** the scan stops at a page/entry cap and reports what it found.
- **Permissions:** a failed persistable grant must not crash; immediate reading still works.
- **No selection:** cancelling the picker leaves the current pages untouched.

---

### Task 1: Folder policy

**Files:**
- Create: `app/src/app/novelspeak/manga/MangaFolder.kt`
- Create: `tools/manga-folder-test/TestMain.kt`
- Modify: `tools/host-tests.tsv`

**Interfaces:**
- Produces: `MangaFolder.isImage(name: String, mime: String?): Boolean`,
  `MangaFolder.sortedPaths(paths: List<String>): List<String>`,
  `MangaFolder.titleFor(treeName: String?): String`.

- [ ] **Step 1: Write failing checks** for image/MIME filtering, junk rejection, nested natural order and title cleanup.
- [ ] **Step 2: Run `tools/test-host.sh --area=manga`; confirm the new harness fails.**
- [ ] **Step 3: Implement `MangaFolder`** by reusing `MangaArchive` image/natural rules where they fit.
- [ ] **Step 4: Run the harness and commit** the policy, test and manifest separately.

### Task 2: Reader folder picker

**Files:**
- Modify: `app/src/app/novelspeak/MangaReaderActivity.kt`

**Interfaces:**
- Consumes: `MangaFolder`, `DocumentsContract` and `MangaPageSource`.
- Produces: `Open` → **Folder**, a bounded recursive scan and a natural-order page list.

- [ ] **Step 1: Add the Folder choice and `ACTION_OPEN_DOCUMENT_TREE` request.**
- [ ] **Step 2: Implement the child-query walker** with page/entry limits, directory recursion, image filtering and natural sorting.
- [ ] **Step 3: Apply the result on the UI thread**, set the folder title and status, and keep the existing pages on cancellation.
- [ ] **Step 4: Build with `./build.sh`; install on an emulator/device if attached.**

### Task 3: Docs and verification

**Files:**
- Modify: `CHANGELOG.md`
- Modify: `README.md`
- Modify: `docs/manga-providers.md`

- [ ] Document folder import beside CBZ/ZIP.
- [ ] Run `tools/test-all.sh --quick`.
- [ ] Device-check a shuffled nested folder; verify page 1 OCR and playback.
- [ ] Commit docs in one-file commits; decide whether this is a 1.8.0 slice.

## Next after this

The manga library shelf (covers, stored chapters, resume position) builds on the same page source. Then panel-aware reading order, reading quality, and release automation.
