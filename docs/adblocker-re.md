# Ad blocker reverse-engineering notes

**Date:** 2026-12-07
**Scope:** the WebView ad blocker in `AdBlocker.kt` and `app/src/app/novelspeak/adblock/`.

NovelSpeak is a WebView browser, not a Chromium fork. The goal of this pass was to learn how a
serious Android filter engine behaves, then implement the parts a WebView can actually honor —
without copying source code from a differently licensed project.

## Targets inspected

### AdblockAndroid 0.9.1 sample APK

- Source: `Edsuns/AdblockAndroid` (LGPL-2.1), arm64 sample APK
- Fingerprint: native Android/Kotlin, no HTTP stack, one native library
  `lib/arm64-v8a/libadblock-client.so`
- Decompiler: jadx 1.5.6, full deobfuscated output

The Java/Kotlin surface is small and revealing:

```text
AdBlockClient.matches(url, documentHost, resourceType) -> MatchResult
AdBlockClient.getElementHidingSelectors(documentUrl) -> String
AdBlockClient.getExtendedCssSelectors(documentUrl) -> String[]
AdBlockClient.getCssRules(documentUrl) -> String[]
AdBlockClient.getScriptlets(documentUrl) -> String[][]
AdBlockClient.loadProcessedData(byte[]) / getProcessedData()
```

`MatchResult` carries `shouldBlock`, `matchedRule` and `matchedExceptionRule` separately, which
is exactly the debug information our log now exposes. The native strings show
`redirect=`, `csp=`, `domain=`, `first-party`, `third-party`, `important`, `generichide`,
`elemhide`, `1x1`, `empty` and `csp` resource names.

The app's integration layer (`MezzanineGenerator`) injects at document start:

- element-hiding CSS for the page;
- AdGuard ExtendedCss for procedural selectors;
- scriptlets, invoked through a generated JavaScript library;
- an elemhide retry for blocked images/frames, watching `src` changes.

It also models **filter subscriptions** (download, install, enable/disable, custom URL),
**custom rules**, checksum validation, and preprocessed filter data loaded at startup.

### uBlock Origin 1.77.4 Chromium package

- Source: `gorhill/uBlock` (GPL-3.0), downloaded release package
- Files read: `js/static-net-filtering.js`, `js/resources/scriptlets.js`,
  `js/resources/*.js`, `web_accessible_resources/*`

uBO treats `redirect-rule`, `removeparam` and `csp` as separate modifier realms rather than
normal block rules. It implements `denyallow`, `to`/`from`, entity domains (`example.*`),
`genericblock` and `specifichide` as first-class options, and its scriptlet library covers
far more than our original six functions.

## What we adopted (independent implementation)

| Area | Change |
|---|---|
| Request typing | `Sec-Fetch-Dest` first, then `Accept`, then extension; `XHR`/`document`/`font`/`frame`/`media` mapping |
| Hosts syntax | `0.0.0.0`, `127.0.0.1`, `::1` and `::` entries become host-anchored blocks |
| Network options | `denyallow`, `to`, `from`, `genericblock`, `specifichide`, `redirect-rule`, `empty`, `mp4` |
| Domain syntax | entity domains (`example.*`) in `$domain`, `to` and `denyallow` |
| Tracking parameters | `removeparam` exact/all/regex/invert rules, exceptions, applied to navigations and address-bar loads |
| Scriptlets | added `json-prune`, `prevent-fetch`, `prevent-xhr`, `no-setTimeout-if`, `no-setInterval-if`, `no-requestAnimationFrame-if`, `prevent-addEventListener`, set/remove cookie, local/session storage, dialog suppression, and scriptlet exceptions |
| Procedural CSS | `matches-css-before/after`, `matches-prop`, `matches-media`, `others`, `watch-attr` pass-through |
| Diagnostics/UX | blocked-request ring buffer, copy/clear log, element picker, custom-filter editor, site-panel actions |
| Filter lifecycle | user filters are loaded with the bundled lists and survive updates |

## What we deliberately did not implement

- **Response body rewriting** (`$replace`, `$urltransform`, `$header`): WebView only lets us
  substitute a whole response; it cannot edit the real one.
- **`$csp` and `$inline-script`/`$inline-font`**: injecting a CSP meta tag after parsing is not
  equivalent to the response header and can break pages unpredictably.
- **`$webrtc`, `$permissions`, `$stealth`, `$sitekey`, `$app`**: need browser-engine or
  account-level control that a WebView does not expose.
- **Trusted scriptlets**: arbitrary page-state rewriting is a security risk; only the safe
  `trusted-set-constant` vocabulary is accepted.
- **Full HTML filtering (`##^`)**: response-body filtering requires a proxy/MITM.

These are documented as limits in [adblocker.md](adblocker.md) instead of approximated.

## WebView constraints confirmed by this pass

- `shouldInterceptRequest` cannot rewrite a URL; `removeparam` therefore applies to
  document/navigation URLs, not subresources.
- `Sec-Fetch-Dest` is present on modern WebView and is more accurate than `Accept`.
- `saveWebArchive`, document-start scripts and WebMessage listeners are enough for the picker
  and scriptlet injection, but response headers/bodies remain opaque.
- Blocked-request logging must be bounded and redacted; the picker bridge is page-reachable and
  therefore validates every selector and host before touching `user.txt`.

## Licences

No source code was copied from uBlock Origin (GPL-3.0), AdblockAndroid (LGPL-2.1) or Brave
(MPL-2.0). The Kotlin matcher and the JavaScript injection runtime are original implementations
informed by documented behavior and black-box/APK inspection. Filter lists remain under their
own licences and are redistributed unmodified; see `app/assets/adblock/NOTICE.txt`.
