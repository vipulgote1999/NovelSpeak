# Backup Restore Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Restore a v1 backup exported by BackupCodec (`novelspeak-backup-*.json`) back into settings + library documents, safely and typed-correctly.

**Architecture:** Pure `BackupCodec.decode` (bounded tolerant parser for exactly the encoder's shape) + pure `BackupKeys.keyKind` classifier (typed registry of every Prefs key). `Prefs.restoreBackupEntries` applies typed writes in one editor batch, skipping denied/unknown/unparseable entries. Settings gains a Restore action: bounded read → decode → confirm dialog (date + counts) → apply → republish pronunciation + `invalidateEngine()`.

**Tech Stack:** Kotlin 2.2+, framework-only, host harness `tools/backup-test`.

**Spec:** `docs/superpowers/plans/2026-12-14-suggested-features.md` Phase 3 (B8 restore half), `big-feature-gaps-2026-12.md` §3.1 B8, `docs/GOALS.md` offline-first gate. Export side shipped in `f022d56`/`01cecfc`/`90d4660`.

## Global Constraints

- Offline-first: restore reads a user-picked local file only; writes are local prefs; no network, no new permissions.
- One file per commit. Verify `./build.sh` + `tools/test-all.sh --quick`; java-process sweep after every run (user instruction).
- Export format unchanged (version 1). Decoder rejects version > 1 rather than guessing.

## Review Focus

1. **Type confusion crashes:** snapshot flattened every value to String; writing a String where a getter expects Int/Float/Boolean/StringSet throws ClassCastException. The classifier must restore each key with its true type (registry audited against Prefs getters 2026-12-14), and unparseable values are skipped, never coerced blindly.
2. **Hostile backup file:** oversized input, wrong format tag, future version, truncated JSON, non-string entry values — all reject before any write. Decode is all-or-nothing: no partial application of a malformed file.
3. **Path injection:** `pocket_voice` (a filesystem path the engine reads) and migration flags (`tuning_v2/v3/v4`) are DENY-listed; unknown keys are SKIP-listed (never written), so a crafted backup cannot plant arbitrary prefs.
4. **Stale in-memory state after restore:** engine/voice/model prefs may change under a prepared engine — Settings must `invalidateEngine()` and republish the global pronunciation table after applying.
5. **Document keys:** `library_v1`/`cast_v1`/`manga_shelf_v1` restore as opaque Strings; the stores already tolerate corrupt documents by reading them as empty.

## Rulings recorded before Task 1

- **Unknown keys SKIP, never STRING-write:** a future/foreign key restored as the wrong type is worse than losing it. Cost if wrong: keys added after this registry silently don't restore until the registry is updated (tests pin the registry against Prefs constants).
- **Deny-list over allow-everything for known-dangerous keys** (`pocket_voice`, `tuning_*` migrations). Cost if wrong: a restored backup never re-points the clone clip path — deliberate.
- **Work on main** — established workflow.

---

### Task 1: BackupCodec.decode (pure parser)

**Files:**
- Modify: `app/src/app/novelspeak/BackupCodec.kt`
- Test: `tools/backup-test/TestMain.kt`

**Interfaces:**
- Produces: `BackupCodec.Decoded(formatVersion: Int, createdAtEpochMs: Long, entries: Map<String, String>)`.
- Produces: `BackupCodec.decode(text: String): Decoded?` — null on oversized input (> `MAX_DECODE_BYTES` = `MAX_BYTES + 65536` UTF-8 bytes), malformed JSON, wrong `format` tag, `version` outside 1..1, missing `entries`, non-string entry values, or trailing garbage. Whitespace-tolerant; duplicate keys last-wins; unknown top-level primitive keys ignored.
- Produces: `BackupCodec.SUPPORTED_VERSION = 1`.

- [ ] **Step 1: Write failing tests** in backup-test: round-trip encode→decode (incl. escapes/unicode/control), rejects wrong format, version 2, truncated, trailing garbage, non-string entry value, oversized input; accepts surrounding whitespace.
- [ ] **Step 2: Run** `tools/test-host.sh --area=backup` → RED.
- [ ] **Step 3: Implement decode.** Commit `feat(backup): decode backup files`.
- [ ] **Step 4: Commit tests** `test(backup): cover backup decoding`. Run `--area=backup` → PASS.

### Task 2: Typed key registry + Prefs restore

**Files:**
- Modify: `app/src/app/novelspeak/BackupCodec.kt` (classifier)
- Modify: `app/src/app/novelspeak/Prefs.kt` (`restoreBackupEntries`)
- Test: `tools/backup-test/TestMain.kt`

**Interfaces:**
- Produces: `BackupCodec.KeyKind { INT, FLOAT, BOOLEAN, STRING_SET, STRING, DENY, SKIP }` and `BackupCodec.keyKind(key: String): KeyKind` — registry audited from Prefs getters: INT (kokoro_sid, supertonic_style, threads, prefetch, max_chars, reader_font_scale, reader_line_height, reader_width_px, tts_sentence_gap_ms, tts_repeat_sentences, sleep_timer_minutes), FLOAT (speed, tts_volume_boost, tts_pitch), BOOLEAN (nnapi, auto_mode, story_cast, manga_translate, highlight, reader_mode, autoscroll, adblock_enabled, adblock_cosmetic, adblock_popups, adblock_remove_params, notifications_asked, reader_word_highlight, tts_skip_silence, model_catalog_auto), STRING_SET (adblock_allow_sites, reader_off_sites), STRING (engine, model, zipvoice_transcript, system_voice, system_voice_label, manga_ocr_lang, manga_target_lang, manga_reading_direction, reader_font_family, reader_theme, recent_urls, pronunciation_rules, last_url, library_v1, cast_v1, manga_shelf_v1, `pron_rules_site_*` prefix), DENY (pocket_voice, tuning_v2, tuning_v3, tuning_v4), SKIP (everything else).
- Produces: `Prefs.restoreBackupEntries(entries: Map<String, String>): Pair<Int, Int>` (applied to skipped) — one batched editor; INT/FLOAT/BOOLEAN parsed (failure = skip), STRING_SET split on `\n` (empty → empty set), STRING as-is; DENY/SKIP/unknown counted skipped.

- [ ] **Step 1: Write failing classifier tests** (representative key per kind, prefix rule, deny list, unknown skip, every Prefs K_ constant string accounted for either typed or denied/skipped-by-design — pin the full audited list).
- [ ] **Step 2: Run** `--area=backup` → RED.
- [ ] **Step 3: Implement classifier in BackupCodec.kt.** Commit `feat(backup): classify restore keys by stored type`.
- [ ] **Step 4: Implement `restoreBackupEntries` in Prefs.kt.** Commit `feat(prefs): restore typed backup entries`.
- [ ] **Step 5: Commit tests** `test(backup): cover restore key classification`. Run `--area=backup` → PASS.

### Task 3: Settings restore flow

**Files:**
- Modify: `app/src/app/novelspeak/SettingsActivity.kt`

**Interfaces:**
- Consumes: `BackupCodec.decode`, `Prefs.restoreBackupEntries`, `Reader.invalidateEngine()`, `TtsOverrides` republish (global table), existing SAF result pattern (`REQ_CLONE_IMPORT` at SettingsActivity onActivityResult).
- Produces (private): "Restore backup" pill beside Export backup; `REQ_BACKUP_IMPORT = 49`; bounded read (≤ `MAX_DECODE_BYTES`); confirm dialog with backup date + entry count; apply → invalidate + republish + toast counts + `build()`.

- [ ] **Step 1:** Add pill + note update; picker intent `application/json`; bounded read on worker thread; decode failure toasts reason, writes nothing.
- [ ] **Step 2:** Confirm dialog → apply → `TtsOverrides.set(global)`, `invalidateEngine()`, toast "Restored X settings (Y skipped)", `build()`.
- [ ] **Step 3: Verify** `./build.sh` exit 0, `tools/test-all.sh --quick` exit 0, java sweep clean. Commit `feat(settings): restore backup from file`. Push.
