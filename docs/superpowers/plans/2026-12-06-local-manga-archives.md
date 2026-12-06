# Local manga archives (CBZ/ZIP) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Open a CBZ/ZIP archive from the manga reader, extract its page images safely, and read them in natural page order.

**Status:** Completed and shipped in NovelSpeak 1.6.0 (versionCode 22).

**Architecture:** An Android-free `MangaArchive` policy filters and sorts zip entries. `MangaArchiveExtractor` copies the selected image entries to a bounded cache directory with per-entry and total byte limits. `MangaReaderActivity` adds an archive picker, runs extraction off the UI thread, and feeds the resulting `file://` pages into the existing `MangaPageSource`/`MangaSession` pipeline.

**Tech Stack:** Kotlin/JVM, `java.util.zip.ZipFile`, Android Storage Access Framework, existing host Kotlin harnesses.

**Spec:** `docs/superpowers/plans/2026-12-06-local-manga-archives.md` (this plan; no separate design doc was requested).

## Global Constraints

- No Gradle, Hilt, Robolectric, Espresso or JUnit. Host tests are plain Kotlin `TestMain.kt` harnesses.
- Register every new harness in `tools/host-tests.tsv`.
- One file per commit by default; keep each commit independently reversible.
- The release APK remains cleartext-blocked; archive import is local and needs no network.
- Preserve the 1.5.0 release artifacts and tag.

## Review Focus

- **Zip slip:** an entry named `../../evil.jpg` must never write outside the import directory.
- **Zip bombs:** huge declared or actual entries must be skipped without exhausting disk.
- **Natural order:** `page2` must sort before `page10`, including inside nested folders.
- **Junk:** `__MACOSX`, hidden files, `Thumbs.db`, and non-image entries must be ignored.
- **Bad selection:** a non-archive content URI must fail with a readable message, not a crash.
- **Cleanup:** repeated imports must not grow the cache without limit.

---

### Task 1: Archive entry policy

**Files:**
- Create: `app/src/app/novelspeak/manga/MangaArchive.kt`
- Create: `tools/manga-archive-test/TestMain.kt`
- Modify: `tools/host-tests.tsv`

**Interfaces:**
- Produces: `MangaArchive.isArchiveName(String?): Boolean`, `isArchiveMime(String?): Boolean`,
  `isImageEntry(String): Boolean`, `pageEntries(List<String>): List<String>`,
  `naturalCompare(String, String): Int`, `titleFor(String): String`.

- [ ] **Step 1: Write the failing host test** for natural sorting, junk filtering, archive detection and title cleanup.
- [ ] **Step 2: Run `tools/test-host.sh --area=manga` and verify the new harness fails** because `MangaArchive` is missing.
- [ ] **Step 3: Implement `MangaArchive`** with digit-run natural comparison and the junk rules above.
- [ ] **Step 4: Run the harness and verify all archive-policy checks pass.**
- [ ] **Step 5: Commit** `feat(manga): order archive pages naturally` and register the harness.

### Task 2: Bounded extraction

**Files:**
- Create: `app/src/app/novelspeak/manga/MangaArchiveExtractor.kt`
- Modify: `tools/manga-archive-test/TestMain.kt`
- Modify: `tools/host-tests.tsv`

**Interfaces:**
- Consumes: `MangaArchive.pageEntries`, `MangaArchive.titleFor`.
- Produces: `MangaArchiveLimits(maxPages, maxEntryBytes, maxTotalBytes)`,
  `ExtractedMangaArchive(title, pages)`,
  `MangaArchiveExtractor.extract(archive: File, outputDir: File, title: String, limits): ExtractedMangaArchive?`.

- [ ] **Step 1: Write failing tests** that build an in-memory zip with shuffled pages, nested folders, macOS junk and a traversal entry; assert output order, byte content, title and that every output stays under `outputDir`.
- [ ] **Step 2: Run the harness and verify it fails.**
- [ ] **Step 3: Implement `MangaArchiveExtractor`** with `ZipFile`, safe index-based output names, per-entry/total limits, and cleanup on failure.
- [ ] **Step 4: Run the harness and verify extraction, traversal and empty-archive cases pass.**
- [ ] **Step 5: Commit** `feat(manga): extract CBZ and ZIP page images`.

### Task 3: Reader import flow

**Files:**
- Modify: `app/src/app/novelspeak/MangaReaderActivity.kt`

**Interfaces:**
- Consumes: `MangaArchiveExtractor.extract`, `MangaArchive.titleFor`, `MangaArchive.isArchiveName`.
- Produces: an `Open` chooser with **Page images** and **CBZ / ZIP archive**, a background import that yields `MangaPageSource(fileUri)` pages, and cache pruning.

- [ ] **Step 1: Turn the `Open` action into a two-choice dialog** and add the archive picker with `ACTION_OPEN_DOCUMENT`.
- [ ] **Step 2: Implement `importArchive(uri)`** with display-name lookup, bounded copy to cache, background extraction, UI-thread result handling and a clear failure message.
- [ ] **Step 3: Add cache pruning** so only the newest imports are kept.
- [ ] **Step 4: Build the APK** with `./build.sh` and install it on the iQOO.
- [ ] **Step 5: Test with a generated CBZ** containing at least 3 pages; verify natural order, OCR and playback.

### Task 4: Docs and verification

**Files:**
- Modify: `CHANGELOG.md`
- Modify: `README.md`
- Modify: `docs/manga-providers.md`

- [ ] **Step 1: Document CBZ/ZIP import** in the README manga section and changelog.
- [ ] **Step 2: Update the known-limits entry** that currently says archives are unsupported.
- [ ] **Step 3: Run `tools/test-all.sh --quick`** and confirm the host/browser gates pass.
- [ ] **Step 4: Commit** the docs in separate one-file commits.

## Next goals after this plan

1. Folder/tree import and a manga library shelf with covers and resume position.
2. Panel-aware reading order for rows of unrelated panels.
3. Release automation that bumps, builds, verifies, tags and publishes in one command.
