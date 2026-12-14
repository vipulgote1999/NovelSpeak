# Repeat-Sentence Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Optional repeat-each-sentence playback (0–5 extra plays, default off), completing the Phase 1 deferral.

**Architecture:** Pure `RepeatPolicy` decides repeat/lookahead gating; `Reader` re-queues the current sentence on completion instead of advancing while repeats remain, with lookahead+preroll capped at the cursor while enabled (replays would otherwise queue behind buffered audio). `Prefs.ttsRepeatSentenceTimes` (default 0) + Settings slider in Playback.

**Tech Stack:** Kotlin 2.2+, framework-only, host harness `tools/preroll-policy-test`.

**Spec:** `docs/superpowers/plans/2026-12-14-suggested-features.md` (Phase 1 deferral ruling), `docs/competitive-analysis/big-feature-gaps-2026-12.md` §3.1 B11, `docs/GOALS.md` offline-first gate. Behaviour reference: NaturalReader "repeat sentences (up to 5x)" (help page read 2026-12-14).

## Global Constraints

- Offline-first: pure playback logic, no network, no new permissions, no model changes.
- Default OFF = today's behaviour byte-for-byte (lookahead/preroll untouched when repeat is 0).
- One file per commit. Verify `./build.sh` + `tools/test-all.sh --quick`; java-process sweep after every run (user instruction).
- No device available this slice: Reader wiring is compile-verified + policy-tested; on-device repeat behaviour is recorded unverified in the final report, not claimed.

## Review Focus

1. **Lookahead ordering:** with repeat on, no sentence beyond the cursor may be rendered — otherwise its audio plays before the repeat. `RepeatPolicy.lookAheadLimit` + pump/preroll gates pin this.
2. **Cursor reset points:** `repeatsDone` resets on `setContent`, `seek`, and advance — never on pause/play, so pausing mid-repeat-cycle resumes the cycle instead of restarting or skipping it.
3. **Preroll completion loop:** while prerolling (paused), re-rendering the cursor must terminate via the repeat budget, then advance normally — no infinite re-render.
4. **Sleep timer / stats:** repeats keep the same cursor, so chapter-end sleep timing and per-sentence stats hooks (driven by cursor/highlight changes in MainActivity) are unaffected.
5. **Corrupt pref:** repeat count coerced 0..5 at the Prefs getter (sleep-timer pattern).

## Rulings recorded before Task 1

- **Lookahead disabled while repeat is on** (opt-in tradeoff, surfaced in Settings copy): generation-ahead is incompatible with in-order repeats. Cost if wrong: slightly higher sentence-boundary latency for repeat users only; default users unaffected.
- **Work on main** — established workflow.

---

### Task 1: RepeatPolicy (pure) + preference

**Files:**
- Create: `app/src/app/novelspeak/RepeatPolicy.kt`
- Modify: `app/src/app/novelspeak/Prefs.kt` (`ttsRepeatSentenceTimes` near `ttsSentenceGapMs`)
- Test: `tools/preroll-policy-test/TestMain.kt` + `tools/host-tests.tsv` (add RepeatPolicy.kt)

**Interfaces:**
- Produces: `RepeatPolicy.MAX_REPEATS = 5`; `enabled(repeatTimes: Int): Boolean`; `shouldRepeat(repeatTimes: Int, repeatsDone: Int): Boolean` (both coerced into 0..5); `lookAheadLimit(repeatTimes: Int, requested: Int): Int` (0 when enabled, else `requested` coerced 0..5).
- Produces: `Prefs.ttsRepeatSentenceTimes: Int` (default 0, coerced 0..5), key `tts_repeat_sentences`.

- [ ] **Step 1: Write failing tests** in preroll-policy-test: coercion (-1/99), shouldRepeat boundaries (0/0 false, 2/1 true, 2/2 false), lookAheadLimit on/off.
- [ ] **Step 2: Run** `tools/test-host.sh --area=playback` → RED.
- [ ] **Step 3: Implement RepeatPolicy.kt.** Commit `feat(playback): add repeat-sentence policy`.
- [ ] **Step 4: Add pref to Prefs.kt.** Commit `feat(prefs): add repeat-sentence preference`.
- [ ] **Step 5: Commit tests** `test(playback): cover repeat policy`. Run `--area=playback` → PASS.

### Task 2: Reader repeat wiring

**Files:**
- Modify: `app/src/app/novelspeak/Reader.kt`

**Interfaces:**
- Consumes: `RepeatPolicy`, `Prefs.ttsRepeatSentenceTimes`.
- Produces (private): `repeatsDone` counter; reset in `setContent` and `seek`; `onSentenceDone` re-queues current sentence (`submitted = cursor - 1`, `rendered.remove(cursor)`, break) while `shouldRepeat`; `pump()` uses `lookAheadLimit` for both lookahead loops; `pumpPreroll`/`prerollHasMore` stop at the cursor while enabled.

- [ ] **Step 1:** Add `repeatsDone` field; reset in `setContent` (by `submitted = -1`) and `seek`.
- [ ] **Step 2:** Gate lookahead in `pump()` (minAhead via policy; hard-lookahead loop skipped while enabled since limit 0 makes its condition false) and preroll (`pumpPreroll` returns when `enabled && submitted >= cursor`; same guard in `prerollHasMore`).
- [ ] **Step 3:** Repeat branch at the head of the `completed.remove(cursor)` loop in `onSentenceDone`; reset `repeatsDone = 0` on advance.
- [ ] **Step 4:** Verify `./build.sh` exit 0. Commit `feat(reader): repeat each sentence when enabled`.

### Task 3: Settings slider

**Files:**
- Modify: `app/src/app/novelspeak/SettingsActivity.kt`

- [ ] **Step 1:** Slider after "Pause between sentences": 0..5, format Off / "2 extra plays" (1 → "1 extra play"), note that look-ahead pauses while on. Reset-defaults sets 0 (both sites).
- [ ] **Step 2: Verify** `./build.sh` + `tools/test-all.sh --quick` exit 0, java sweep clean. Commit `feat(settings): add repeat-sentence slider`. Push.
