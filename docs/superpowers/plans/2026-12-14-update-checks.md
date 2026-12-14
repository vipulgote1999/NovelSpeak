# Web-Novel Update Checks Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Periodically (Wi-Fi only) check each followed series' latest chapter page for a next-chapter link and notify when new chapters exist.

**Architecture:** Pure `NextLinkParser` (scored anchor extraction over fetched HTML) + pure `UpdateChecks` chain/dedupe logic. Framework `JobScheduler` periodic job (12 h, `NETWORK_TYPE_UNMETERED`, non-persisted; rescheduled from `NovelSpeakApp.onCreate` when enabled) runs `UpdateCheckJobService`, which fetches each series' latest page (bounded, ≤3 chain steps, ≤10 series), diffs, dedupes via notified signatures in prefs, and posts on a dedicated notification channel.

**Tech Stack:** Kotlin 2.2+, framework-only (JobScheduler/Notification APIs), host harness `tools/update-check-test`.

**Spec:** `docs/superpowers/plans/2026-12-14-suggested-features.md` Phase 2 (B1 update half), `big-feature-gaps-2026-12.md` §3.1 B1 + offline gate, `docs/GOALS.md`.

## Global Constraints

- Offline gate: checks run only on unmetered networks via JobScheduler constraints (no polling, no wake locks held by us); fetches are the user's own followed-series pages, bounded (1 MiB/page, ≤3 chain fetches/series, ≤10 series/run); playback pipeline untouched.
- Opt-in, default OFF. No new permissions (JobScheduler needs none beyond the service declaration; non-persisted job avoids RECEIVE_BOOT_COMPLETED).
- One file per commit. Verify `./build.sh` + `tools/test-all.sh --quick`; java-process sweep after every run.

## Review Focus

1. **False next links:** pagination/catalog anchors must not outscore real next-chapter links — scoring requires a threshold; rel=next and "next chapter" text dominate.
2. **Loop/cycle safety:** chain following stops on revisited URLs, self-links, fetch failure, or the 3-step cap.
3. **Notification spam:** a series+first-new-url signature is notified once; later runs with more chapters but same first-new URL stay silent until the user reads (library entry advances and the signature changes).
4. **Fetch bounds:** per-page 1 MiB cap, 10 s/15 s timeouts, http/https only (incl. post-redirect protocol), failures skip that series silently.
5. **Job lifecycle:** `onStartJob` returns true with worker thread + `jobFinished`; `onStopJob` returns true (reschedule); disabling the pref cancels the job and a mid-run disable finishes quietly.

## Rulings recorded before Task 1

- **Heuristic next-link (HTML scrape) over WebView extraction:** the job runs headless in background; a hidden WebView per check is heavy and lifecycle-fragile. Sites whose next link needs JS will simply not notify (documented limitation). Cost if wrong: missed notifications on JS-heavy sites; no wrong notifications expected above threshold.
- **Non-persisted periodic job**, rescheduled on app start when enabled. Cost if wrong: after reboot, checks resume at next app launch instead of at boot.
- **Work on main** — established workflow.

---

### Task 1: NextLinkParser + UpdateChecks (pure)

**Files:**
- Create: `app/src/app/novelspeak/library/NextLinkParser.kt`
- Create: `app/src/app/novelspeak/library/UpdateChecks.kt`
- Test: `tools/update-check-test/TestMain.kt` + `tools/host-tests.tsv` row

**Interfaces:**
- Produces: `NextLinkParser.findNextUrl(html: String, baseUrl: String): String?` — scores anchors: `rel` contains `next` +10; text matches `(?i)next\s+(chapter|page)` +5; `href` contains `chapter` +1; `href` contains `next` +2; class/id contains `next` +2. Best score must be ≥5. hrefs resolved against base; http/https only; anchor text has inner tags stripped.
- Produces: `UpdateChecks.newChapterUrls(firstNextUrl: String?, follow: (String) -> String?, maxSteps: Int = 3): List<String>` — follows the chain, stopping on null/self/repeat/cap.
- Produces: `UpdateChecks.signature(seriesKey: String, firstNewUrl: String): String` = `"$seriesKey|$firstNewUrl"`; `shouldNotify(signature, notified: Set<String>): Boolean` = signature not in set and not blank.

- [ ] **Step 1: Write failing tests**: rel=next wins over pagination decoys; text-match wins; below-threshold → null; relative resolution; javascript: href rejected; chain: 3 steps then cap, cycle stops, self-loop stops, null first → empty; signature dedupe.
- [ ] **Step 2: Run** `tools/test-host.sh --area=updates` → RED.
- [ ] **Step 3: Implement both files.** Commits `feat(updates): parse next-chapter links from pages`, `feat(updates): add update-check chain logic`.
- [ ] **Step 4: Commit tests** `test(updates): cover next-link parsing and chain logic`. Run `--area=updates` → PASS.

### Task 2: Preferences + backup registry

**Files:**
- Modify: `app/src/app/novelspeak/Prefs.kt` (`updateCheckEnabled: Boolean` key `update_check_enabled`; `updateLastCheckSec: Int` key `update_last_check_sec`; `updateNotified: Set<String>` key `update_check_notified` via string-set pref)
- Modify: `app/src/app/novelspeak/BackupCodec.kt` (BOOLEAN/INT/STRING_SET registry entries)
- Test: `tools/backup-test/TestMain.kt` (pin kinds)

- [ ] **Step 1: Failing classifier assertions.** Run `--area=backup` → RED.
- [ ] **Step 2: Implement.** Commits `feat(prefs): add update-check preferences`, `feat(backup): classify update-check keys for restore`, `test(backup): pin update-check classification`.

### Task 3: JobService + scheduling + manifest

**Files:**
- Create: `app/src/app/novelspeak/UpdateCheckJobService.kt` (service + `UpdateChecker.schedule/cancel` object; JOB_ID 41; channel `novelspeak.updates`)
- Modify: `app/AndroidManifest.xml` (service exported=false, `android.permission.BIND_JOB_SERVICE`)
- Modify: `app/src/app/novelspeak/Reader.kt` (NovelSpeakApp.onCreate: if enabled schedule — actually in Application.onCreate after prefs init)

- [ ] **Step 1:** Service: onStartJob spawns worker; per series (SeriesGrouping over LibraryStore entries, ≤10) fetch latest URL page (bounded fetch helper), `findNextUrl`, chain via `UpdateChecks.newChapterUrls` with fetcher lambda; signature dedupe against prefs set (cap stored set 200); notify (≤5 notifications/run, channel created lazily); update last-check seconds; jobFinished. onStopJob → true.
- [ ] **Step 2:** `UpdateChecker.schedule(ctx)` periodic 12 h UNMETERED; `cancel(ctx)`.
- [ ] **Step 3:** Manifest + app-start reschedule. Verify `./build.sh` exit 0 (manifest xmltree has service). Commits per file.

### Task 4: Settings toggle

**Files:**
- Modify: `app/src/app/novelspeak/SettingsActivity.kt` (toggle after recap toggle; schedule/cancel on change; reset-defaults off + cancel)

- [ ] **Step 1:** Toggle "Check for new chapters" with copy (Wi-Fi only, about twice a day). On enable → schedule; disable → cancel.
- [ ] **Step 2: Verify** `./build.sh` + `tools/test-all.sh --quick` exit 0, java sweep clean. Commit `feat(settings): add update-check toggle`. Push.
