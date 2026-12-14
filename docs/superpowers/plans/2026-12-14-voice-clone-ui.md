# Voice Clone Record/Import UI Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Let users import or record a reference clip (and edit the ZipVoice transcript) so Pocket/ZipVoice cloning works from Settings, using the already-shipped engine path.

**Architecture:** New pure-JVM `CloneClip` policy (bounded inspection via the existing `WavReader` cleanup chain + a deterministic WAV PCM16 writer for recordings). `SettingsActivity` gains a clone card on the Voice page for Pocket/ZipVoice models: SAF import (bounded copy into `filesDir/clones/`), AudioRecord recording (≤30 s, discarded on pause), transcript editor, and clear-to-bundled. Successful changes call `Reader.invalidateEngine()` so the new reference loads on next prepare.

**Tech Stack:** Kotlin 2.2+, framework-only Android, host harness `tools/feature-test`.

**Spec:** `docs/superpowers/plans/2026-12-14-suggested-features.md` Phase 2 (B4), `docs/competitive-analysis/big-feature-gaps-2026-12.md` §3.1 B4 (offline preset/import only; user-owned voices only). Engine ground truth: `SherpaEngine.loadReference` (Prefs `pocketVoicePath`, bundled `bria.wav` fallback), `WavReader.readForCloning` (24 kHz, ≤30 s).

## Global Constraints

- Offline-first gate: import/record/validate/clean all on-device; no network. Recording is user-initiated, ≤30 s, discarded (not saved) if the screen pauses mid-take.
- Ethics boundary (Oct risk register): copy states the user must have permission for the voice they clone; clones are user-recorded/imported only, stored only in app-private `filesDir/clones/`, and Clear deletes the custom path preference (bundled default resumes). No celebrity/sample packs shipped.
- One file per commit by default, repo style. Verify with `./build.sh` + `tools/test-all.sh --quick`; sweep for leftover agent Java/Kotlin processes after every run.
- Defaults unchanged: no custom clip → bundled `bria.wav` behaviour exactly as today.

## Review Focus

1. **Wrong-audio import:** a non-WAV (MP3/M4A) or near-silent file must be rejected with a reason *before* it becomes the reference — never silently degrade every clone. `CloneClip.inspect` gates this; Settings deletes rejected files.
2. **Oversized/hostile files:** SAF copy is byte-capped (10 MiB) while streaming; the stored file is never trusted beyond `WavReader`'s existing bounded parse.
3. **Microphone privacy:** recording only runs after runtime `RECORD_AUDIO` grant, only while the Voice page button is in Stop state, and is discarded on `onPause`. Denial leaves Pocket on the bundled voice.
4. **Stale engine reference:** after import/record/clear, `invalidateEngine()` must run, or playback keeps the old clip while Settings claims the new one.
5. **ZipVoice transcript mismatch:** ZipVoice needs the verbatim transcript; saving a clip without one falls back to clean failure at prepare (existing behaviour), and the UI must say the transcript is required for ZipVoice.

## Rulings recorded before Task 1

- **AudioRecord + own WAV writer, not MediaRecorder:** MediaRecorder WAV output is unreliable across devices; raw PCM16 capture at a probed rate (24000 → 16000 → 44100 → 8000) written by the pure, tested `CloneClip.wavBytes` is deterministic. Cost if wrong: a device rejecting all four rates shows "recording not supported" and import still works.
- **`RECORD_AUDIO` uses-permission added:** required for recording; requested at runtime only when the user taps Record. Play declaration needed before publishing (packet update is a follow-up). Cost if wrong: one extra permission to justify in the store packet.
- **Import copies into `filesDir/clones/`:** the SAF URI grant is not persisted for documents, so the engine path must point at an app-private file anyway. Cost if wrong: ~10 MB app-private storage per clip (single rolling file).

---

### Task 1: CloneClip policy + WAV writer (pure)

**Files:**
- Create: `app/src/app/novelspeak/CloneClip.kt`
- Test: `tools/feature-test/TestMain.kt` + `tools/host-tests.tsv` (add `WavReader.kt`, `CloneClip.kt` to feature-test sources)

**Interfaces:**
- Produces: `CloneClip.MAX_CLIP_BYTES = 10 * 1024 * 1024`, `CloneClip.MIN_CLEANED_SECONDS = 2`.
- Produces: `data class CloneClip.Inspection(val valid: Boolean, val reason: String, val cleanedSeconds: Float)`.
- Produces: `CloneClip.inspect(file: java.io.File): Inspection` — missing file / >10 MiB / unparseable-by-`WavReader` / <2 s cleaned speech each return `valid=false` with a user-facing reason; otherwise valid with cleaned seconds from `WavReader.readForCloning`.
- Produces: `CloneClip.wavBytes(samples: FloatArray, sampleRateHz: Int): ByteArray` — canonical 44-byte WAV header, mono PCM16 LE, samples clamped to [-1,1] and scaled by 32767; round-trips through `WavReader.parse`.

- [ ] **Step 1: Write failing tests** in feature-test: inspect rejects missing file, non-WAV bytes, >10 MiB file (sparse via setLength), and 0.5 s tone; accepts a 4 s 16 kHz tone WAV (via `wavBytes`) reporting ~4 cleaned seconds; `wavBytes` header fields (RIFF/data sizes) and round-trip sample values within 1/32767.
- [ ] **Step 2: Run** `tools/test-host.sh --area=export` → RED (unresolved CloneClip).
- [ ] **Step 3: Implement CloneClip.kt.** Commit `feat(clone): add clip inspection and WAV writer`.
- [ ] **Step 4: Commit tests** (TestMain + tsv) `test(clone): cover clip inspection and WAV writing`. Run `--area=export` → PASS.

### Task 2: RECORD_AUDIO permission declaration

**Files:**
- Modify: `app/AndroidManifest.xml`

- [ ] **Step 1:** Add `<uses-permission android:name="android.permission.RECORD_AUDIO" />` beside the existing permissions.
- [ ] **Step 2:** Verify `./build.sh` still exits 0. Commit `feat(manifest): declare microphone permission for voice recording`.

### Task 3: Settings clone card (import / record / transcript / clear)

**Files:**
- Modify: `app/src/app/novelspeak/SettingsActivity.kt`

**Interfaces:**
- Consumes: `CloneClip.inspect/wavBytes` (Task 1), `Prefs.pocketVoicePath`, `Prefs.zipVoiceTranscript`, `Reader.invalidateEngine()`, existing `pillButton`/`note`/`dp` helpers, `AppPermissions.REQ_NOTIFICATIONS` pattern at SettingsActivity.kt:2204.
- Produces (private): clone card inside the Voice page sherpa branch when the active model family is `pocket` or `zipvoice`; `startCloneImport()`, `copyClipBounded(uri): File?`, `toggleCloneRecording()`, `finishCloneRecording(save: Boolean)`, `showTranscriptEditor()`; request codes `REQ_CLONE_IMPORT = 47`, `REQ_CLONE_RECORD = 48` (companion or top-level consts near existing usage).

- [ ] **Step 1: Clone card UI** — after the voice rows/`Current voice` note, when family is pocket/zipvoice: note with consent + current clip state (custom file name vs bundled), buttons **Import clip (.wav)**, **Record clip**/**Stop recording**, **Clear custom clip** (only when custom set), and for ZipVoice **Edit transcript**.
- [ ] **Step 2: Import flow** — `ACTION_OPEN_DOCUMENT` `audio/*`; `onActivityResult` copies with the 10 MiB cap to `filesDir/clones/reference.wav` on a worker thread, inspects, then on success sets `pocketVoicePath`, calls `invalidateEngine()`, toasts + `build()`; on failure deletes the file and toasts the reason.
- [ ] **Step 3: Record flow** — permission check/request; AudioRecord probe chain, worker thread collecting PCM16 shorts (≤30 s), Stop joins and writes via `CloneClip.wavBytes` → inspect → same success path as import (`clones/recording.wav`); `onPause` finishes with save=false (discard + delete). No recording state survives leaving Settings.
- [ ] **Step 4: Transcript editor + clear** — ZipVoice dialog saving `zipVoiceTranscript` (verbatim, multi-line); Clear resets `pocketVoicePath=""`, calls `invalidateEngine()`, rebuilds.
- [ ] **Step 5: Verify** — `./build.sh` exit 0; `tools/test-all.sh --quick` exit 0; java sweep clean. Commit `feat(settings): import and record voice-clone clips`.
