# Ad blocker depth upgrade Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Move NovelSpeak's WebView ad blocker from a competent list matcher to a deep, uBO/AdGuard-class filter engine: accurate request typing, advanced modifiers, tracking-parameter removal, stronger scriptlets/procedural CSS, a blocked-request logger, and an element picker — without breaking chapter extraction, reader mode or existing site allowlisting.

**Status:** Completed and shipped in NovelSpeak 1.7.0 (versionCode 23).

**Architecture:** Keep the pure-Kotlin immutable engine. Extend `FilterParser`/`NetworkFilter` with the modifiers a WebView can honor, add a separate `RemoveParamFilter` pipeline, type requests from `Sec-Fetch-Dest` before falling back to `Accept`/extension, and add a bounded in-memory decision log plus a native bridge command for the element picker. Android-side `AdBlocker` remains the only WebView adapter.

**Tech Stack:** Kotlin/JVM, Android WebView, `androidx.webkit` document-start scripts, existing host Kotlin harnesses and headless Chromium fixtures.

**Spec:** `docs/adblocker-re.md` (reverse-engineering evidence and decisions) plus this plan.

## Global Constraints

- No Gradle, Hilt, Robolectric, Espresso or JUnit. Host tests are plain Kotlin `TestMain.kt` harnesses.
- Do not copy GPL source. uBlock Origin and AdblockAndroid are read for behavior/architecture only; write independent Kotlin/JS.
- One file per commit by default; run `tools/test-host.sh --area=adblock,url` after each engine change.
- Existing behavior must stay green: `tools/adblock-test/TestMain.kt`, `tools/adblock-test/procedural.sh`, `tools/extract-test/run.sh` (hidden-ad extraction), and the in-app self-test.
- Release APK stays cleartext-blocked; ad-block list downloads remain HTTPS.

## Review Focus

- **Same-origin assets:** a `$third-party` rule must never block a first-party chapter image.
- **Reader breakage:** `$document`, `$generichide`, `$elemhide` and site allowlist must still win.
- **Removeparam:** a cleaned URL must preserve the path, fragment and ordinary query params; infinite reload loops are forbidden.
- **Scriptlets:** a bad scriptlet must fail closed (skip) and never prevent the page from loading.
- **Element picker:** a hostile page cannot inject selectors or bridge messages that write outside the user filter file.
- **Performance:** parsing/building the bundled lists must not regress by more than a small margin.

---

### Task 1: Request typing and hosts syntax

**Files:**
- Modify: `app/src/app/novelspeak/adblock/UrlTools.kt`
- Modify: `app/src/app/novelspeak/adblock/FilterParser.kt`
- Modify: `app/src/app/novelspeak/adblock/AdBlocker.kt`
- Modify: `tools/adblock-test/TestMain.kt`

**Interfaces:**
- Produces: `UrlTools.typeFromHeaders(accept, url, secFetchDest): Int`, hosts-file parsing (`0.0.0.0 host`, `127.0.0.1 host`, `::1 host`), and request typing from `Sec-Fetch-Dest`.

- [ ] Add failing host checks for `Sec-Fetch-Dest` (`script`, `image`, `style`, `font`, `iframe`, `document`, `audio`) and hosts-file rules.
- [ ] Implement the type mapping and `0.0.0.0`/`127.0.0.1`/`::1` parser branch.
- [ ] Pass `Sec-Fetch-Dest` from `AdBlocker.intercept`.
- [ ] Run `tools/test-host.sh --area=adblock,url`; commit each file separately.

### Task 2: Advanced network modifiers

**Files:**
- Modify: `app/src/app/novelspeak/adblock/AdBlockModels.kt`
- Modify: `app/src/app/novelspeak/adblock/FilterParser.kt`
- Modify: `app/src/app/novelspeak/adblock/AdBlockEngine.kt`
- Modify: `tools/adblock-test/TestMain.kt`

**Interfaces:**
- Produces: `$denyallow`, `$to=`, `$from=`, `$specifichide`, `$genericblock`, entity domains (`example.*`), `$redirect-rule` separation, and `$empty`/`$mp4` redirect names.

- [ ] Add failing checks for denyallow, to/from, entity domains, specifichide, genericblock and redirect-rule.
- [ ] Extend the model/parser with those options (dropping only semantics a WebView cannot honor).
- [ ] Implement matching and cosmetic policy handling; keep `$important` and exception precedence intact.
- [ ] Run the host harness; commit the model, parser, engine and tests separately.

### Task 3: Tracking-parameter removal

**Files:**
- Create: `app/src/app/novelspeak/adblock/RemoveParamFilter.kt`
- Modify: `app/src/app/novelspeak/adblock/FilterParser.kt`
- Modify: `app/src/app/novelspeak/adblock/AdBlockEngine.kt`
- Modify: `app/src/app/novelspeak/AdBlocker.kt`
- Modify: `app/src/app/novelspeak/MainActivity.kt`
- Modify: `app/src/app/novelspeak/Prefs.kt`
- Modify: `tools/adblock-test/TestMain.kt`

**Interfaces:**
- Produces: `AdBlockEngine.cleanUrl(url, documentUrl, type): String?`, `AdBlocker.cleanNavigation(url, documentUrl): String?`, and a `Strip tracking parameters` preference (default on).

- [ ] Add failing URL-cleaning checks: exact param, `~param`, regex value, exception rule, first/third-party and path/fragment preservation.
- [ ] Parse `removeparam` (including escaped commas and regex flags) into `RemoveParamFilter`.
- [ ] Implement `cleanUrl` and apply it to address-bar loads and main-frame navigations; reject a no-op loop.
- [ ] Run host checks and a browser fixture with `utm_*`, `fbclid` and a normal query param.
- [ ] Commit parser, engine, Android wiring, preference and tests separately.

### Task 4: Scriptlets and procedural CSS depth

**Files:**
- Modify: `app/src/app/novelspeak/adblock/Scriptlets.kt`
- Modify: `app/src/app/novelspeak/adblock/AdBlockEngine.kt`
- Modify: `app/assets/adblock/content.js`
- Modify: `tools/adblock-test/TestMain.kt`
- Modify: `tools/adblock-test/procedural.html`
- Modify: `tools/adblock-test/procedural.sh`

**Interfaces:**
- Produces: scriptlet exception handling (`#@#+js(...)`), at least `json-prune`, `prevent-fetch`, `prevent-xhr`, `no-setTimeout-if`, `no-setInterval-if`, `no-requestAnimationFrame-if`, `prevent-addEventListener`, `prevent-innerHTML`, `set-cookie`, `remove-cookie`, `set-local-storage-item`, `set-session-storage-item`, `prevent-dialog`; procedural `:matches-css-before/after`, `:matches-prop`, `:others` and `:watch-attr`.

- [ ] Add host checks for scriptlet rendering and exception cancellation.
- [ ] Implement the scriptlets defensively (try/catch, bounded args, no eval).
- [ ] Implement the procedural operators in `content.js`; extend the Chromium fixture with positive and negative cases.
- [ ] Run host + procedural tests; commit each file separately.

### Task 5: User controls and diagnostics

**Files:**
- Modify: `app/src/app/novelspeak/AdBlocker.kt`
- Modify: `app/src/app/novelspeak/MainActivity.kt`
- Modify: `app/src/app/novelspeak/SettingsActivity.kt`
- Modify: `app/assets/adblock/content.js`

**Interfaces:**
- Produces: a bounded blocked-request log, a site-panel logger, an element picker that writes a host-specific cosmetic rule to the user filter file, and a custom-filter editor.

- [ ] Add a synchronized ring buffer of the last 200 blocked requests (URL, host, rule, type, document).
- [ ] Add **Blocked requests** and **Element picker** actions to the existing site dialog.
- [ ] Add a native bridge command for the picked selector; validate it before saving `host##selector` to `filesDir/adblock/user.txt`.
- [ ] Add a custom-filter editor in Settings; reload the engine after saving.
- [ ] Test the picker on a local fixture and a real ad-heavy chapter.

### Task 6: Conformance, device verification and release

**Files:**
- Modify: `docs/adblocker.md`
- Create: `docs/adblocker-re.md`
- Modify: `CHANGELOG.md`
- Modify: `README.md`
- Modify: `docs/GOALS.md`

- [ ] Expand the host harness to cover every new modifier and the existing regression matrix; print parse/build/match timing.
- [ ] Run `tools/test-all.sh --quick` and the Chromium fixtures.
- [ ] Build and install the release APK on the iQOO; verify the target chapter, provider page and self-test.
- [ ] Document RE evidence, adopted/rejected features and remaining WebView limits.
- [ ] Update the goal doc and decide whether the batch is a 1.7.0 release.
