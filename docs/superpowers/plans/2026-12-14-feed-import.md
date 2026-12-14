# RSS/OPDS Feed Import Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Browse an RSS/Atom feed or OPDS catalog from Library, open articles in the reader, and download OPDS EPUBs straight into the imported-books library.

**Architecture:** New pure-JVM `FeedParser` (hardened DOM parse of RSS2/Atom/OPDS into one item shape) + bounded `HttpURLConnection` fetching in `LibraryActivity`. RSS tap reuses the existing `openEntry` intent contract; OPDS tap downloads (64 MiB cap, matching local import) → `EpubImporter` → `SentenceSplitter` (5,000-sentence cap, matching MainActivity) → `ImportedBookStore.save`.

**Tech Stack:** Kotlin 2.2+, framework-only, host harness `tools/feed-test`.

**Spec:** `docs/superpowers/plans/2026-12-14-suggested-features.md` Phase 3 (B7), `big-feature-gaps-2026-12.md` §3.1 B7, `docs/GOALS.md` offline-first gate.

## Global Constraints

- Offline-first playback unchanged: fetching is explicit user action in the foreground (no background sync, no JobScheduler this slice); after download, everything is local. Network destinations are only the URL the user typed/picked.
- One file per commit. Verify `./build.sh` + `tools/test-all.sh --quick`; java-process sweep after every run.
- No new permissions (INTERNET already declared). No accounts, no cookies handling beyond redirects.

## Review Focus

1. **XXE / hostile XML:** feeds are untrusted input — reject any `<!DOCTYPE`, disable external entities in the factory (EpubImporter pattern), cap input at 1 MiB and items at 200.
2. **Link safety:** only http/https item links survive parsing; relative links resolve against the feed URL; non-web schemes (`javascript:`, `file:`) are dropped.
3. **Download bounds:** OPDS EPUB download capped at the existing 64 MiB local-import limit; feed fetch at 1 MiB; timeouts bounded; failures toast and write nothing.
4. **Duplicate imports:** re-downloading the same OPDS book creates a second library copy (existing local-import behaviour) — acceptable MVP, noted in copy.
5. **Restore registry drift:** the new `feed_last_url` pref must be added to `BackupCodec` STRING_KEYS or backups silently drop it.

## Rulings recorded before Task 1

- **Foreground fetch only, no periodic sync this slice:** update-check notifications are a later slice (JobScheduler + diffing). Cost if wrong: feeds don't auto-refresh; the typed URL is remembered as a convenience.
- **Work on main** — established workflow.

---

### Task 1: FeedParser (pure)

**Files:**
- Create: `app/src/app/novelspeak/library/FeedParser.kt`
- Test: `tools/feed-test/TestMain.kt` + `tools/host-tests.tsv` row

**Interfaces:**
- Produces: `data class FeedParser.FeedItem(title: String, link: String, author: String, epubUrl: String?)`.
- Produces: `FeedParser.parse(xml: String, baseUrl: String): List<FeedItem>` — RSS2 `item` and Atom `entry` unified; link = RSS `<link>` text or Atom alternate/first `<link href>`; `epubUrl` from an acquisition link (`rel` contains `acquisition`, type contains `epub`); author from `author`/`creator`/`author/name`; relative links resolved against `baseUrl`; non-http(s) links dropped; items without a usable link skipped; title clamped 300, link 2000, author 200; at most 200 items; empty list on oversize/DOCTYPE/malformed input.

- [ ] **Step 1: Write failing tests** with inline XML fixtures: RSS basic + relative link + invalid scheme dropped; Atom alternate-link selection + entry without alternate; OPDS acquisition epub link captured, non-epub acquisition ignored; DOCTYPE rejected; 201 items capped at 200; malformed returns empty.
- [ ] **Step 2: Run** `tools/test-host.sh --area=library` (register area `library`? use new area `feed` in tsv and run `--area=feed`) → RED.
- [ ] **Step 3: Implement FeedParser.kt** (namespace-aware DOM with plain-tag fallback, hardened factory). Commit `feat(feed): parse RSS, Atom and OPDS feeds`.
- [ ] **Step 4: Commit tests** `test(feed): cover feed parsing`. Run `--area=feed` → PASS.

### Task 2: last-feed-url pref + backup registry

**Files:**
- Modify: `app/src/app/novelspeak/Prefs.kt` (`lastFeedUrl`, key `feed_last_url`)
- Modify: `app/src/app/novelspeak/BackupCodec.kt` (STRING_KEYS += `feed_last_url`)
- Test: `tools/backup-test/TestMain.kt` (pin kind)

- [ ] **Step 1: Failing classifier assertion** (`feed_last_url` → STRING). Run `--area=backup` → RED.
- [ ] **Step 2: Implement both.** Commits `feat(prefs): remember the last feed URL`, `feat(backup): classify feed URL for restore`, `test(backup): pin feed URL classification`.

### Task 3: Library feed flow

**Files:**
- Modify: `app/src/app/novelspeak/LibraryActivity.kt`

**Interfaces:**
- Consumes: `FeedParser.parse`, `EpubImporter.import`, `SentenceSplitter.split`, `imports.save`, `openEntry` intent contract.
- Produces (private): `showFeedDialog()` (URL prompt seeded with `prefs.lastFeedUrl`), `loadFeed(url)`, `openFeedItem(item)`, `downloadOpdsBook(item)`, bounded fetch helpers.

- [ ] **Step 1:** "Feed" topbar action (both stacked and inline layouts) → URL dialog → worker fetch (1 MiB cap, 10 s timeouts) → parse → item list dialog (title + author/date line).
- [ ] **Step 2:** RSS/Atom tap → synthetic `LibraryEntry` via existing `openEntry`; OPDS tap (`epubUrl` present) → confirm → worker download (64 MiB cap) → `EpubImporter` → split (≤5,000) → `imports.save(title, author, "EPUB", sentences)` → toast + `render()`. Failures toast, write nothing.
- [ ] **Step 3: Verify** `./build.sh` exit 0, `tools/test-all.sh --quick` exit 0, java sweep clean. Commit `feat(library): browse RSS and OPDS feeds`. Push.
