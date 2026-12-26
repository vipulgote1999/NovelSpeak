# Release Automation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** One tested command that validates a release, runs the full quick gate, builds signed APK/AAB, verifies them, records checksums in the release notes, tags, pushes and publishes the GitHub release.

**Architecture:** A single Bash entrypoint `tools/release.sh` with three explicit modes (`--check`, `--dry-run`, `--publish`). Preflight verifies clean `main`, manifest version/versionCode bump, changelog section, release-notes file and artifact rows. Publish builds from the clean tree, updates the checksum rows in the committed notes, commits that docs change, tags, pushes and verifies the GitHub release is latest. A shell regression `tools/release-test/run.sh` exercises the real script against a temporary git repo with fake build/SDK/gh tooling, including failure gates.

**Status:** Completed; `tools/release-test/run.sh` (25 checks) runs inside `tools/test-all.sh --quick`. Verified with preflight failures, dry-run immutability and a full fake publish against a bare remote.

**Tech Stack:** Bash 5, git, Python 3 (for checksum-row replacement), existing `build.sh`/`tools/build-aab.sh`, `gh`, framework-only project.

## Global Constraints

- No Gradle, Hilt, Robolectric, Espresso or JUnit.
- Never force-push or rewrite history; publish requires clean `main` equal to `origin/main`.
- Release gate is `tools/test-all.sh --quick`; publish refuses to tag unless it exits 0.
- Release keys stay in `$HOME/.keys/`; never print passwords.
- Release notes must contain the artifact checksum rows; publish updates them to the actual built hashes because APK/AAB packaging is not guaranteed byte-reproducible.
- One file per commit; run `tools/test-all.sh --quick` after wiring the script test into the gate.

## Review Focus

- **Wrong inputs:** dirty tree, non-main branch, wrong manifest version, non-increasing versionCode/version, existing local/remote tag, missing changelog/release notes, missing artifact rows must all fail before any tag or push.
- **Checksum drift:** rebuilding must not publish hashes that differ from the notes; publish replaces the 64-hex or `TBD` cell on the APK/AAB rows and commits the docs change.
- **Failed build/verify:** a failed test, missing key, bad signature, wrong badging, failed zipalign/jarsigner or missing hashes must stop before tagging.
- **Partial publish:** if tag/push/gh fails, the script exits non-zero without force-pushing; retry instructions are printed.
- **Secrets:** no password or env-file content is echoed.
- **Dry run:** performs checks/build/verify but leaves notes/git history untouched; no tag, push or release.

---

### Task 1: `tools/release.sh`

**Files:**
- Create: `tools/release.sh`

**Interfaces:**
- `tools/release.sh --check <version>` — local preflight only, no network/build/tests.
- `tools/release.sh --dry-run <version>` — remote sync check + quick gate + build/verify/checksum; no mutation.
- `tools/release.sh --publish <version>` — full release, including checksum-notes commit, annotated tag `v<version>`, push main/tag, `gh release create ... --latest`, and latest/assets verification.

- [ ] **Step 1:** Implement argument parsing, usage and `die`.
- [ ] **Step 2:** Implement `preflight_local` (clean tree, main, manifest name/code, tag absence, previous tag/versionCode/version ordering, changelog section, notes file/artifact rows).
- [ ] **Step 3:** Implement remote/gate/toolchain setup, build + verification checks, checksum computation and notes-row update.
- [ ] **Step 4:** Implement publish verification and safe error messages.

### Task 2: Regression harness and docs

**Files:**
- Create: `tools/release-test/run.sh`
- Modify: `tools/test-all.sh`
- Modify: `RELEASING.md`
- Modify: `docs/testing.md`
- Modify: `CHANGELOG.md`
- Modify: `docs/GOALS.md`

- [ ] **Step 1:** Build a temp git repo with a bare origin, prior tag `v0.9.0` (code 9), release commit `1.0.0` (code 10), fake build/AAB/SDK/gh scripts and release notes with `TBD` rows.
- [ ] **Step 2:** Assert `--check` passes and each bad-preflight case fails: dirty tree, wrong branch, wrong manifest name, un-bumped code, missing changelog, missing notes, existing tag.
- [ ] **Step 3:** Run `--dry-run` and assert it verifies artifacts, prints hashes, leaves `git status` clean and creates no tag/release.
- [ ] **Step 4:** Run `--publish` and assert: notes hashes replaced with real `sha256sum` of the fake artifacts and committed; annotated tag points at that commit; main/tag pushed to the bare origin; fake `gh` received `release create ... --latest`; `build/SHA256SUMS` matches; final clean tree.
- [ ] **Step 5:** Register `tools/release-test/run.sh` in `tools/test-all.sh`, update RELEASING/testing/CHANGELOG/GOALS, run `tools/test-all.sh --quick`, commit one file per commit.

## Next after this

Panel-aware reading order, reading quality (ultra-short lines/emotional range), and physical-device Maestro reliability remain.
