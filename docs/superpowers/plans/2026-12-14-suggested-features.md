# Suggested Features (Phase 1) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Ship the first three offline-safe suggested features — pause-between-sentences, per-site skip phrases, and library backup export — each behind the offline/latency/performance gate.

**Architecture:** Small pure-Kotlin policies (`AudioDsp.gapSamples`, `PronunciationRules.merge`, `BackupCodec`) with thin Android wiring in engines/Prefs/Settings/MainActivity, matching existing patterns (sleep-timer coercion, `TtsOverrides` publishing, MediaStore Downloads writes). No playback-pipeline restructuring.

**Tech Stack:** Kotlin 2.2+, framework-only Android (no Gradle/AndroidX), sherpa-onnx engines, host harnesses in `tools/*-test`.

**Spec:** `docs/competitive-analysis/big-feature-gaps-2026-12.md` (§3.1 offline gate, §5 build order) and `docs/GOALS.md` (working agreement).

## Global Constraints

- Offline-first gate (GOALS): works fully offline after one-time consent-gated download; adds no latency to the streaming pipeline (generation-ahead/preroll budgets unchanged); states CPU/RAM/storage/battery budget with low-end fallback; background work Wi-Fi/idle-gated, single-flight, capped; no bulk audio pre-rendering; no server/LLM-dependent variants.
- No Gradle, Hilt, Robolectric, Espresso or JUnit. Host tests are plain Kotlin harnesses registered in `tools/host-tests.tsv` (`tools/test-host.sh --check` enforces).
- One file per commit by default; second file only when splitting breaks the tree, with the reason in the commit body. Commits in repo style (`feat(scope):`, `test(scope):`, `docs:`).
- Voice behaviour unchanged for existing users: every new setting defaults to today's behaviour (gap 0 ms, no site rules, backup is manual-only).
- Kotlin 2.2+; build with `./build.sh` (desktop env in README); verify with `tools/test-all.sh --quick` before claiming completion.

## Review Focus

1. **Gap silence vs sentence boundaries:** gap samples written before the boundary `end` is captured shift highlight/drain timing by the gap length — a listener expects the highlight to move when the next sentence starts, not during the pause. Test pins `gapSamples` sizes; engine ordering is code-reviewed (host cannot run sherpa).
2. **Site rules leaking across contexts:** site rules must never apply to imported books or a different site. Empty/blank site → global rules only; opening an imported book republishes global-only.
3. **Backup contents are personal** (rules, URLs, library): file goes only to the user's own Downloads via MediaStore (same posture as the diagnostics export), never network-shared automatically.
4. **Corrupt/out-of-range prefs:** gap ms outside 0..2000 (legacy/corrupt prefs) must coerce to a safe value at the Prefs getter, like `sleepTimerMinutes`.
5. **Sherpa held-back chunk ordering:** the inter-sentence gap must be written *after* `flushPending()` releases the held last chunk, and never for garbage/failed sentences — otherwise silence precedes speech or plays for skipped sentences.

---

## Scope ruling (recorded 2026-12-14)

The full suggestion list spans several independent subsystems, so this plan covers **Phase 1 only**.
Follow-on plans (same spec §5): Phase 2 = Series shelf + update checks (B1), Kokoro multi-lang/
Supertonic multilingual (B2), clone record/import UI (B4); Phase 3 = Android Auto (B6),
RSS/OPDS import (B7), extractive recap/glossary (B3), backup *restore* (B8 half), album of
exposure fixes. Two suggestions needed no work and are **done already**: all 11 Kokoro + 10
Supertonic voices are exposed by `SherpaEngine.voices()`/`SettingsActivity.voicesForModel`
(the "2 curated" README line and dead `Prefs.KOKORO_CURATED` are stale — doc cleanup only,
not a feature task). Repeat-sentence is deferred to Phase 2: it touches the Reader
cursor/preroll state machine, which has no host fake-engine test and needs a device.

## File Structure

- Modify `app/src/app/novelspeak/AudioDsp.kt` — add pure `gapSamples`.
- Modify `app/src/app/novelspeak/Prefs.kt` — `ttsSentenceGapMs`, per-site pronunciation storage, prefs snapshot for backup.
- Modify `app/src/app/novelspeak/SystemTtsEngine.kt`, `app/src/app/novelspeak/SherpaEngine.kt` — write gap PCM before boundary capture.
- Modify `app/src/app/novelspeak/SettingsActivity.kt` — gap slider in Playback section; backup export action.
- Create `app/src/app/novelspeak/BackupCodec.kt` — pure deterministic JSON encoder for backup export.
- Modify `app/src/app/novelspeak/PronunciationRules.kt` — pure `merge` (site wins).
- Modify `app/src/app/novelspeak/MainActivity.kt` — publish merged rules per page; site-dialog skip-phrase editor.
- Test `tools/audio-dsp-test/TestMain.kt`, `tools/feature-test/TestMain.kt`, `tools/backup-test/TestMain.kt` (new harness + `tools/host-tests.tsv` row).

---

### Task 1: Pause-between-sentences setting

**Files:**
- Modify: `app/src/app/novelspeak/AudioDsp.kt`
- Modify: `app/src/app/novelspeak/Prefs.kt` (property near `ttsSkipSilence`, Prefs.kt:267)
- Modify: `app/src/app/novelspeak/SystemTtsEngine.kt` (write site, ~line 323)
- Modify: `app/src/app/novelspeak/SherpaEngine.kt` (write site, before `val end = player.writtenFrames`, ~line 424)
- Modify: `app/src/app/novelspeak/SettingsActivity.kt` (slider after the Pitch row, ~line 474)
- Test: `tools/audio-dsp-test/TestMain.kt`

**Interfaces:**
- Produces: `AudioDsp.gapSamples(sampleRateHz: Int, gapMs: Int): FloatArray` — zeros; `gapMs` coerced 0..2000; `sampleRateHz <= 0` or coerced ms `<= 0` → empty array; length `sampleRateHz * ms / 1000`.
- Produces: `Prefs.ttsSentenceGapMs: Int` — getter coerces stored value into 0..2000 (default 0); setter stores coerced value. Key: `tts_sentence_gap_ms`.
- Consumes (Settings): `sliderRow(card, title, min, max, initial, format, onChange)` existing pattern.

- [ ] **Step 1: Write the failing test** — append assertions to `tools/audio-dsp-test/TestMain.kt`: `gapSamples(24000, 0)` empty; `gapSamples(24000, 250)` length 6000 all zeros; `gapSamples(24000, 99999)` length 48000 (2000 ms cap); `gapSamples(0, 250)` and `gapSamples(24000, -5)` empty.
- [ ] **Step 2: Run test, verify RED** — Run: `tools/test-host.sh --area=playback` (or the audio-dsp harness line from `tools/host-tests.tsv`). Expected: compile failure / assertion failure on missing `gapSamples`.
- [ ] **Step 3: Implement `gapSamples` in AudioDsp.kt** (pure, no Android types), commit `feat(audio): add inter-sentence gap samples` (AudioDsp.kt only).
- [ ] **Step 4: Add `ttsSentenceGapMs` to Prefs.kt**, commit `feat(prefs): add sentence-gap preference` (Prefs.kt only).
- [ ] **Step 5: Wire SystemTtsEngine** — after successful `write(pcm)`, before `val end = novelSpeakPlayer().writtenFrames`: write `AudioDsp.gapSamples(SAMPLE_RATE, prefs.ttsSentenceGapMs)` when non-empty (single extra `write` call; ignore its Boolean — boundary uses `writtenFrames` either way). Commit `feat(tts): honour sentence gap in system engine`.
- [ ] **Step 6: Wire SherpaEngine** — after `player.startIfBuffered()` and only when `sink.wrote`, before `val end = player.writtenFrames`: write `AudioDsp.gapSamples(sampleRate, prefs.ttsSentenceGapMs)` when non-empty and `sink` was not garbage/failed (Review Focus #5). Commit `feat(tts): honour sentence gap in neural engine`.
- [ ] **Step 7: Settings slider** — in the Playback card after Pitch: `sliderRow(playbackCard, "Pause between sentences", 0, 20, prefs.ttsSentenceGapMs / 100, format = { if (it == 0) "Off" else "${it * 100} ms" }) { prefs.ttsSentenceGapMs = it * 100 }`. Reset-defaults sites (Prefs.kt:259 area / SettingsActivity.kt:1049 area) also set `ttsSentenceGapMs = 0`. Commit `feat(settings): add pause-between-sentences slider`.
- [ ] **Step 8: Commit tests** — `test(audio): cover sentence-gap samples` (TestMain.kt only). Run `tools/test-host.sh --area=playback` → PASS; run `tools/test-changed.sh`.

### Task 2: Per-site skip phrases (pronunciation rules)

**Files:**
- Modify: `app/src/app/novelspeak/PronunciationRules.kt`
- Modify: `app/src/app/novelspeak/Prefs.kt` (near `pronunciationRules`, Prefs.kt:278)
- Modify: `app/src/app/novelspeak/MainActivity.kt` (publish helper + site dialog action; site-dialog sites use `PublicSuffixList.registrableDomain(host)` at MainActivity.kt:4265/4885)
- Test: `tools/feature-test/TestMain.kt`

**Interfaces:**
- Produces: `PronunciationRules.merge(global: List<Rule>, site: List<Rule>): List<Rule>` — case-insensitive source key; site rule replaces global rule with same source; global order preserved (LinkedHashMap), site-only rules appended in file order; result capped at `MAX_RULES` (first N after merge).
- Produces: `Prefs.pronunciationRulesForSite(site: String): String` (raw editor text, `""` for blank site) and `Prefs.setPronunciationRulesForSite(site: String, text: String)`; storage key `pron_rules_site_<site>`; site is a registrable domain supplied by caller (sanitised: trim + lowercase; blank → no-op).
- Produces (MainActivity private): `applyPronunciationRulesFor(url: String?)` — resolves registrable domain (null/blank/non-http → global only), publishes `merge(global, site)` via `TtsOverrides.set(PronunciationRules.toPairs(...))`. Called before `Reader.setContent` on the web-extraction path, and with `null` when opening an imported book.

- [ ] **Step 1: Write the failing test** — append to `tools/feature-test/TestMain.kt`: merge with no site = global; site override same source (differing case) wins; site-only phrase appended; cap enforced at `MAX_RULES`; apply(merged) deletes a site banner phrase (`"Please support us=…"`: rule `support us=`).
- [ ] **Step 2: Run, verify RED** — `tools/test-host.sh --area=tts` (feature-test registration). Expected: unresolved `merge`.
- [ ] **Step 3: Implement `merge` in PronunciationRules.kt.** Commit `feat(pronunciation): merge global and per-site rules`.
- [ ] **Step 4: Add per-site storage to Prefs.kt.** Commit `feat(prefs): store per-site pronunciation rules`.
- [ ] **Step 5: Wire MainActivity** — `applyPronunciationRulesFor(url)` helper; call it on the web extraction→`setContent` path with the page URL and on imported-book open with `null`; add a "Skip phrases for this site" action to the site dialog opening a compact editor (EditText seeded from `pronunciationRulesForSite(site)`, Save → store + republish + Toast; validation via `PronunciationRules.validate`). Commit `feat(reader): apply per-site skip phrases`.
- [ ] **Step 6: Commit tests** — `test(pronunciation): cover per-site rule merge`. Run `tools/test-host.sh --area=tts` → PASS; `tools/test-changed.sh`.

### Task 3: Library backup export (export-only v1)

**Files:**
- Create: `app/src/app/novelspeak/BackupCodec.kt`
- Modify: `app/src/app/novelspeak/Prefs.kt` — `snapshotEntries(): Map<String, String>`
- Modify: `app/src/app/novelspeak/SettingsActivity.kt` — export action near diagnostics/export section (~line 734 pattern for MediaStore writes; DiagLog.kt:48-86 is the reference pattern)
- Test: `tools/backup-test/TestMain.kt` (new) + row in `tools/host-tests.tsv`

**Interfaces:**
- Produces: `BackupCodec.encode(formatVersion: Int, createdAtEpochMs: Long, entries: Map<String, String>): String` — deterministic manual JSON: top-level keys `format`, `version`, `createdAtEpochMs`, `entries` (object, keys sorted); string escaping for `"`, `\`, `\n`, `\r`, `\t`, control chars < 0x20 as `\u00XX`; entries added in sorted-key order until the 1 MiB cap (`MAX_BYTES = 1_048_576` of UTF-8 output), later entries dropped deterministically.
- Produces: `Prefs.snapshotEntries(): Map<String, String>` — every SharedPreferences entry with a String/Number/Boolean value (`toString()`); StringSets joined with `\n` under the same key; no filtering (user's own file).
- Produces (Settings private): `exportBackup()` — builds entries, calls `BackupCodec.encode(1, now, entries)`, writes `novelspeak-backup-<epochSecond>.json` to Downloads via MediaStore (API 29+; below that, `getExternalFilesDir` fallback like `Reader.publishCapture`), Toasts the result.

- [ ] **Step 1: Write the failing test** — create `tools/backup-test/TestMain.kt`: escaping (`a"b\c` + newline + `\u0001`), sorted keys regardless of map order, cap drops later sorted keys deterministically, empty map encodes valid skeleton. Register in `tools/host-tests.tsv` (`backup` area) and run `tools/test-host.sh --check` → manifest OK, harness RED (unresolved `BackupCodec`).
- [ ] **Step 2: Implement BackupCodec.kt** (pure Kotlin, no Android imports — host-testable like `PronunciationRules`). Commit `feat(backup): add deterministic backup encoder` (BackupCodec.kt + test harness registration together only if the harness cannot compile without the class — it cannot, so one commit `feat(backup): add backup encoder with harness` including TestMain.kt + host-tests.tsv, body states why).
- [ ] **Step 3: Add `snapshotEntries()` to Prefs.kt.** Commit `feat(prefs): snapshot preferences for backup`.
- [ ] **Step 4: Settings wiring** — "Export backup (JSON)" pill in the Advanced section + `exportBackup()`. Commit `feat(settings): export library backup to Downloads`.
- [ ] **Step 5: Run** `tools/test-host.sh --area=backup,playback,tts` → PASS; `tools/test-all.sh --quick` → PASS (exit 0) before any completion claim.

## Final review checklist (spec coverage)

- [ ] Task 1 covers B11 repeat/pauses suggestion (pause half; repeat deferred with ruling above).
- [ ] Task 2 covers TapListen text-replacements parity per site (global deletion shipped earlier).
- [ ] Task 3 covers B8 backup half of sync/backup; restore is Phase 3.
- [ ] README "2 curated voices" staleness: one-line docs fix in a separate `docs:` commit if touched.
- [ ] `tools/test-all.sh --quick` green; `./build.sh` compiles (desktop env per README) — or record env failure as a ruling.
