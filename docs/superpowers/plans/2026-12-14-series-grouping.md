# Web-Novel Series Grouping Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Group library chapters into series by site + base title, browsable from a Series filter that resumes at the latest chapter.

**Architecture:** New pure-JVM `SeriesGrouping` in the library package (chapter-marker parsing + normalization) consumed by `LibraryStore.seriesList()`; `LibraryActivity` gains a Series filter rendering the latest entry per group through the existing card/open paths. No storage-format change, no playback changes.

**Tech Stack:** Kotlin 2.2+, framework-only Android, host harness `tools/library-test`.

**Spec:** `docs/superpowers/plans/2026-12-14-suggested-features.md` (Phase 2), `docs/competitive-analysis/big-feature-gaps-2026-12.md` §3.1 B1, `docs/GOALS.md` offline-first gate.

## Global Constraints

- Offline-first: grouping is pure computation over already-stored entries; zero network, zero playback impact.
- One file per commit by default. Host tests are plain Kotlin harnesses registered in `tools/host-tests.tsv`.
- Existing library behaviour unchanged for ALL/CHAPTERS/IMPORTED/FINISHED filters.

## Review Focus

1. **False merges:** two different series on one site whose titles differ only after the chapter marker must not merge when their base titles differ; a bare "Chapter 5" title must not merge with every other bare "Chapter 5".
2. **Chapter ordering:** decimal/odd markers ("Chapter 12.5", "Ch 7 - …", "Series | Chapter 3") must not crash grouping or invert order for the common cases.
3. **Resume semantics:** the Series row must open the *newest* entry (max `updatedAt`), which is also the discussion-worthy "continue" target — not the highest chapter number if the user re-read an old chapter last.
4. **Empty/blank titles and sites:** entries with blank site group by title only; blank titles never crash and form their own group.

## Rulings recorded before Task 1

- **Kokoro multi-lang deferred (blocked):** adding a model requires re-signing `model_catalog.json`; the private key (`build/model-catalog.pem`) is absent on this machine and replacing the trust anchor is a security-sensitive owner decision. The bundle also needs a 140 MB download + device listen test to verify per-speaker language wiring (`SherpaConfig` currently hardcodes `en-us`). Series grouping is fully host-verifiable now, so it goes first.
- **Series MVP shows latest chapter per series** (reusing `Row.Entry` + `openEntry`); a dedicated series card with base-title/count is a follow-up UI slice. Cost if wrong: Series rows show the latest chapter title instead of a clean series name.

---

### Task 1: SeriesGrouping (pure) + LibraryStore.seriesList()

**Files:**
- Create: `app/src/app/novelspeak/library/SeriesGrouping.kt`
- Modify: `app/src/app/novelspeak/library/LibraryStore.kt` (`seriesList()` next to `listEntries()`)
- Test: `tools/library-test/TestMain.kt` + `tools/host-tests.tsv` (add SeriesGrouping.kt to library-test sources)

**Interfaces:**
- Produces: `SeriesGrouping.chapterNumber(title: String): Int?` — first case-insensitive `chapter|chap|ch` marker with optional `.`/`#` and 1–6 digits in the title; else a trailing numeric URL path segment; null when neither exists.
- Produces: `SeriesGrouping.baseTitle(title: String): String` — display-cased text *before* the chapter marker, edge separators (` _-:–—|/·•`) trimmed, whitespace collapsed; when the marker leads the title (or is absent) this is the normalized full title (grouping then falls back to the URL key, below).
- Produces: `SeriesGrouping.urlSeriesKey(url: String): String?` — path with chapter-number segments normalised: the path up to and including the first `chapter`-like segment, plus any later all-digit segments replaced by `#`; or, without a chapter segment, the path with a trailing all-digit segment replaced by `#`. Null when the path has no numeric/chapter segment. Query/fragment/host excluded.
- Produces: `data class SeriesGroup(site: String, baseTitle: String, entries: List<LibraryEntry>)` with `latest`, `maxChapter: Int?`, `chapterCount`.
- Produces: `SeriesGrouping.group(entries: List<LibraryEntry>): List<SeriesGroup>` — key = site lowercase trimmed + (`urlSeriesKey` ?: base-title key), so "Chapter 12: Awakening" / "Chapter 13: Battle" on one fiction path group together while identical titles on different paths do not; entries inside a group sorted numbered-ascending (unnumbered last, by `updatedAt`); groups sorted by latest `updatedAt` descending.
- Produces: `LibraryStore.seriesList(): List<SeriesGroup>` = `SeriesGrouping.group(load())`.

- [ ] **Step 1: Write failing tests** in `tools/library-test/TestMain.kt`: chapterNumber for "Chapter 12", "Ch. 7 - X", "SERIES CHAPTER 3: Y", none for "Prologue", fallback to trailing URL number; baseTitle ("My Series - Chapter 12: Awake" → "My Series"); urlSeriesKey normalises chapter ids (`/fiction/1/slug/chapter/10/x` and `/chapter/11/y` same key; opaque urls null); grouping: same-series chapters 1–3 one group ordered by number, differing chapter subtitles still one group via URL key, different series separate, bare "Chapter 5"/"Chapter 6" marker-leading titles on different paths don't merge, group order by latest `updatedAt`, blank site groups by key alone.
- [ ] **Step 2: Run** `tools/test-host.sh --area=library` → RED (unresolved SeriesGrouping).
- [ ] **Step 3: Implement SeriesGrouping.kt.** Commit `feat(library): group chapters into series`.
- [ ] **Step 4: Add `seriesList()` to LibraryStore.** Commit `feat(library): expose series list from the store`.
- [ ] **Step 5: Commit tests** (TestMain.kt + host-tests.tsv) `test(library): cover series grouping`. Run `--area=library` → PASS.

### Task 2: Series filter in LibraryActivity

**Files:**
- Modify: `app/src/app/novelspeak/LibraryActivity.kt`

**Interfaces:**
- Consumes: `SeriesGrouping.group(entries)` (Task 1), existing `Row.Entry`, `openEntry(entry)`.

- [ ] **Step 1:** Add `SERIES("Series")` to `Filter`; in `render()`, when SERIES: `entries` becomes latest-per-group from the filtered chapter entries, books/marks empty; empty-state text "No series yet. Open a chapter and it appears here." when filtered-out-all.
- [ ] **Step 2:** Verify `./build.sh` exit 0 and `tools/test-host.sh --area=library` PASS. Commit `feat(library): add Series filter`.
- [ ] **Step 3:** Full gate `tools/test-all.sh --quick` exit 0; push.
