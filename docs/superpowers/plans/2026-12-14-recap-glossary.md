# Extractive Recap + Glossary Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Optionally speak a short extractive "Previously on …" recap before the next chapter in auto mode, built entirely on-device from the previous chapter's sentences.

**Architecture:** New pure-JVM `RecapBuilder` (capitalized-name glossary extraction + salience scoring over sentence strings). `MainActivity` keeps the previous chapter's blocks; on auto-append, when the new pref is on, recap sentences are prepended to the new chapter's queue (story blocks/cast untouched). Default off.

**Tech Stack:** Kotlin 2.2+, framework-only, host harness `tools/recap-test`.

**Spec:** `docs/superpowers/plans/2026-12-14-suggested-features.md` Phase 3 (B3 extractive half), `big-feature-gaps-2026-12.md` §3.1 B3, `docs/GOALS.md` offline-first gate. No LLM anywhere (rejected in §3.1).

## Global Constraints

- Offline-first: recap computed from already-extracted text in memory; O(chapter) single pass, no model download, no network, no playback-pipeline changes beyond queue contents at chapter boundaries.
- One file per commit. Verify `./build.sh` + `tools/test-all.sh --quick`; java-process sweep after every run.
- Default OFF: auto-advance behaviour byte-identical when the pref is off. Recap is labelled extractive — selected sentences are the author's own words, never generated text.

## Review Focus

1. **Spoiler safety:** recap may only use sentences from chapters already loaded/played (the previous chapter), never the incoming chapter. Header + selection come solely from `previousChapterBlocks`.
2. **Queue integrity:** recap blocks enter only via the existing append path (`appendContent`); `storyBlocks` (cast reapply source) must not gain recap text, or re-casting would re-speak the recap as story.
3. **Highlight mapping:** recap blocks carry the new chapter's first `blockIndex`; the page highlight points at the chapter start during the recap — acceptable v1, noted in code.
4. **Glossary noise:** sentence-initial single capitalized words and common openers (The, Chapter, …) must not dominate counts; multiword names and mid-sentence capitals carry the signal.
5. **Short/empty chapters:** fewer than 3 sentences (or no selectable sentence) → no recap inserted, auto-advance unperturbed.

## Rulings recorded before Task 1

- **Glossary display deferred:** the glossary drives recap salience this slice; surfacing it in UI (cast sheet / settings) is a follow-up. Cost if wrong: users get the recap benefit without seeing the name list.
- **Work on main** — established workflow.

---

### Task 1: RecapBuilder (pure)

**Files:**
- Create: `app/src/app/novelspeak/RecapBuilder.kt`
- Test: `tools/recap-test/TestMain.kt` + `tools/host-tests.tsv` row

**Interfaces:**
- Produces: `RecapBuilder.GlossaryEntry(name: String, count: Int, firstSentenceIndex: Int)`.
- Produces: `RecapBuilder.extractGlossary(sentences: List<String>, minCount: Int = 3, maxEntries: Int = 40): List<GlossaryEntry>` — capitalized sequences (`[A-Z][a-z]+` tokens, multiword joined); single-token matches at sentence start excluded; stopword-only names (The, Chapter, … small set) excluded; canonical casing = most frequent form; sorted count desc, then first occurrence.
- Produces: `RecapBuilder.recapSentences(previousChapterTitle: String, sentences: List<String>, maxSentences: Int = 5): List<String>` — empty when fewer than 3 sentences or nothing selectable; otherwise header `"Previously on <base>."` (base = `SeriesGrouping.baseTitle` of the previous title, or `"Previously."` when blank) followed by top-scoring sentences in original order. Scoring: +2 per glossary-name (minCount 2) occurrence, +1 for first/last two sentences, +1 for 40..220 chars.
- Consumes: `SeriesGrouping.baseTitle` (library package) — add to harness sources.

- [ ] **Step 1: Write failing tests**: glossary counts multiword + mid-sentence names, excludes sentence-initial singles and stopwords, canonical casing; recap picks name-dense + edge sentences in order, header uses base title, short chapter → empty, selection never includes sentences beyond input.
- [ ] **Step 2: Run** `tools/test-host.sh --area=recap` → RED.
- [ ] **Step 3: Implement RecapBuilder.kt.** Commit `feat(recap): add extractive recap and glossary builder`.
- [ ] **Step 4: Commit tests** `test(recap): cover extractive recap builder`. Run `--area=recap` → PASS.

### Task 2: Preference + backup registry

**Files:**
- Modify: `app/src/app/novelspeak/Prefs.kt` (`recapBeforeNextChapter: Boolean`, key `recap_before_next_chapter`, default false)
- Modify: `app/src/app/novelspeak/BackupCodec.kt` (BOOLEAN_KEYS += key)
- Test: `tools/backup-test/TestMain.kt` (pin kind)

- [ ] **Step 1: Failing classifier assertion.** Run `--area=backup` → RED.
- [ ] **Step 2: Implement both.** Commits `feat(prefs): add recap-before-next-chapter preference`, `feat(backup): classify recap preference for restore`, `test(backup): pin recap preference classification`.

### Task 3: Auto-advance wiring + Settings toggle

**Files:**
- Modify: `app/src/app/novelspeak/MainActivity.kt`
- Modify: `app/src/app/novelspeak/SettingsActivity.kt`

**Interfaces:**
- Consumes: `RecapBuilder.recapSentences`, `Prefs.recapBeforeNextChapter`.
- Produces (private): `previousChapterBlocks`/`previousChapterTitle` fields; append-branch recap prepend; cleared on imported/shared opens.

- [ ] **Step 1:** Track previous chapter blocks/title on fresh extraction; on append, when pref on, build recap from previous blocks and prepend to queue (story blocks unchanged); then rotate previous ← current blocks.
- [ ] **Step 2:** Settings toggle after the Auto mode toggle (SettingsActivity.kt:464) + reset-defaults off.
- [ ] **Step 3: Verify** `./build.sh` exit 0, `tools/test-all.sh --quick` exit 0, java sweep clean. Commits `feat(reader): speak an extractive recap before the next chapter`, `feat(settings): add recap toggle`. Push.
