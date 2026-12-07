# Ad blocking in NovelSpeak

NovelSpeak is a WebView browser, so its ad blocker cannot be a copy of a Chromium
network stack or an extension. It is built from the same pieces a shipped WebView
browser uses, chosen after inspecting mature implementations:

* **Brave `adblock-rust`** — for the rule index and cosmetic-filter design.
* **DuckDuckGo Privacy Browser for Android** — for the WebView integration,
  breakage handling, and surrogate scripts.
* **AdblockAndroid 0.9.1** (APK decompiled with jadx) — for the native matcher
  surface, ExtendedCss/scriptlet injection, filter subscriptions and custom rules.
* **uBlock Origin 1.77.4** (source package) — for modifier semantics, scriptlet
  behavior and entity-domain rules. See [adblocker-re.md](adblocker-re.md).

The implementation is pure Kotlin and has no native dependency. Lists are bundled
in `app/assets/adblock/` and can be updated from Settings.

## What the WebView platform allows

Verified against `WebViewClient`:

| Capability | Reality |
|---|---|
| See subresource requests | Yes, `shouldInterceptRequest` on a background thread |
| See main-frame requests | Yes, request exposes `isForMainFrame` |
| Block a request | Return any `WebResourceResponse` |
| See resource type / MIME | Partly — `Sec-Fetch-Dest` when present, else `Accept` + URL extension |
| See redirect targets | **No** — only the initial URL is reported |
| See `blob:` / `javascript:` | **No** |
| Read/modify response bodies | **No** (only by substituting a whole response) |
| Inject CSS/JS | Yes, `evaluateJavascript` / `addJavascriptInterface` |
| Inject JS before page scripts | Yes on WebViews that support `DOCUMENT_START_SCRIPT` (AndroidX WebKit ≥ 1.9.0) |
| Use extension APIs (uBO) | **No** |

The design therefore has four layers:

1. **Network blocking** — `shouldInterceptRequest` matches the URL against
   EasyList/EasyPrivacy/uBO rules and returns an empty response.
2. **Cosmetic filtering** — a content script applies site-specific selectors and
   asks native code for generic selectors that match the classes/ids actually on
   the page.
3. **Behavioral filtering** — a small scriptlet library neutralises popup and
   anti-adblock patterns; a document-start popup guard runs before any page
   script; blocked tracker scripts get a surrogate stub so the page's own code
   keeps working.
4. **List lifecycle** — lists are bundled, parsed in the background at startup,
   and can be refreshed over HTTPS from Settings.
5. **User controls** — a bounded blocked-request log, an element picker and a
   custom-filter editor write only to the app-private `user.txt`.

## Network engine

### Rule index (from adblock-rust)

Scanning ~123k rules for every subresource would be fatal on a phone. The engine
uses the indexing strategy from `adblock-rust/src/network_filter_list.rs` and
`src/filters/token_selector.rs`:

* every non-host rule is filed under **one rare token** extracted from its pattern;
* requests are tokenised, and only the buckets for tokens in the URL are checked;
* `||host^` rules use a **hostname bucket** and never run a regex;
* rules whose pattern has no safe token go to a small fallback bucket;
* regex rules use a **3-character prefix bucket** (`/banner\d+\.gif/` must still be
  found from the URL token `banner12`).

Token selection is frequency-aware: the build counts token usage across all rules
and picks the least-used token per rule, with `http`, `www`, `com`, `js`, `ad`
and similar common tokens heavily penalised. Measured on the bundled pack:

```
network rules   123,193
cosmetic rules   32,406
scriptlet rules   4,612
host buckets    111,922
token buckets     3,449
regex buckets        43
fallback            151
parse + index    ~380 ms (JVM harness; build alone ~70 ms on the emulator)
```

### Matching precedence (from adblock-rust)

1. `$important` blocks unconditionally (no exception applies).
2. A normal block is cancelled by any `@@` exception.
3. `$badfilter` removes its counterpart rule at build time.
4. `$third-party` / `$first-party` use eTLD+1 from the bundled Public Suffix List.
5. `$domain=` includes/excludes by document host suffix.
6. `$script`, `$image`, `$stylesheet`, `$xhr`, `$subdocument`, `$font`, `$media`,
   `$websocket`, `$ping`, `$object` filter by the inferred type.
7. `$document` exceptions put the whole site on the allowlist; `$document` block
   rules never blank a reader page.
8. `$generichide`, `$elemhide` and `$specifichide` only affect cosmetic filtering.
9. `$denyallow=` exempts the listed request hosts from a broad rule.
10. `$to=` limits the request host and `$from=` limits the document host; both
    accept entity syntax (`example.*`).
11. `$genericblock` exceptions suppress generic network rules on the page.
12. `$redirect-rule=` only supplies a surrogate when another rule blocks the
    request; `$redirect=` blocks and redirects directly.
13. Hosts-file lines (`0.0.0.0 host`, `127.0.0.1 host`, `::1 host`, `:: host`)
    become host-anchored block rules.

Options that need response rewriting or browser-engine control (`$csp`, `$replace`,
`$header`, `$urltransform`, `$uritransform`, `$permissions`, `$webrtc`, `$stealth`,
`$sitekey`, `$app`, `$inline-script`, `$inline-font`, `$noop`) are still dropped
rather than approximated. `$removeparam` is implemented for document/navigation
URLs only: `shouldInterceptRequest` cannot rewrite subresource URLs.

### Request typing and tracking parameters

`Sec-Fetch-Dest` is preferred over `Accept` and the file extension, so `$script`,
`$image`, `$font`, `$xhr` and `$subdocument` rules see the browser's real type.
`$removeparam` supports exact, all, inverted (`~param`) and `/regex/` values,
exceptions, `$domain`, `$to` and first/third-party restrictions. Link clicks,
address-bar loads and main-frame redirects are cleaned; subresources cannot be
rewritten by WebView.

### Scriptlets, user filters and diagnostics

The scriptlet library now covers `json-prune`, `prevent-fetch`, `prevent-xhr`,
`no-setTimeout-if`, `no-setInterval-if`, `no-requestAnimationFrame-if`,
`prevent-addEventListener`, cookie/storage controls, dialog suppression and the
original `set-constant`/abort/noeval/Worker guards. `#@#+js(...)` exceptions
cancel the matching scriptlet. The site shield opens a 200-entry blocked-request
log (copy/clear), an element picker that saves `host##selector`, and Settings has
a custom-filter editor backed by `filesDir/adblock/user.txt`.

## Cosmetic filtering (from adblock-rust)

Generic cosmetic rules are the expensive part: injecting all of them on every page
would add megabytes of CSS. Brave's `CosmeticFilterCache` instead indexes generic
rules by their first class/id and lets the page ask for the rules that could
possibly apply:

* host-specific rules are precomputed per site and injected on `onPageCommitVisible`;
* a `MutationObserver` collects new class/id names;
* the content script calls the `NSAdBlock` bridge, which returns matching
  generic selectors;
* selectors are inserted in batches of 120; a bad selector falls back to
  per-selector insertion and then to direct `style.display = 'none'`;
* procedural filters (`:has-text`, `:matches-attr`, `:matches-css`,
  `:matches-css-before`, `:matches-css-after`, `:matches-path`, `:matches-prop`,
  `:matches-media`, `:min-text-length`, `:upward`, `:xpath`, `:others`,
  `:watch-attr`) and actions (`:remove`, `:style`, `:remove-attr`,
  `:remove-class`) run in-page; quoted arguments and `/regex/i` values are
  accepted;
* `$elemhide` / `$generichide` exceptions disable the corresponding layer;
* a conservative overlay heuristic removes large fixed/absolute elements
  (z-index ≥ 1000, covering ≥35% × 25% of the viewport) when they contain an
  ad-looking phrase or a nested iframe. This catches interstitial/popunder
  creatives that have no matching list rule; the normal page header in the test
  page is left alone, and the whole layer can be turned off in Settings.

## Breakage handling (from DuckDuckGo)

`WebViewRequestInterceptor` in DuckDuckGo established the useful invariants:

* `shouldInterceptRequest` returns `null` to allow and a response to block;
* blocked tracker scripts are replaced by **surrogates** (small stubs) rather than
  an empty body, so globals such as `ga`, `googletag` and `fbq` still exist;
* an allowlist (user site, tracker allowlist, content-blocking exception) wins over
  a block;
* blocking a tracker from the **same entity** as the document is skipped;
* main-frame navigations are handled separately (`shouldOverrideUrlLoading`).

NovelSpeak implements those rules in `AdBlocker.kt` and
`app/src/app/novelspeak/adblock/`:

* the **Ad** button in the URL bar allowlists the current registrable domain and
  reloads the page;
* popup/redirect blocking only fires for non-gesture main-frame navigations, and
  only when a `$popup` rule matches, so a reader's own clicks and legitimate
  redirects still work;
* `intent:`, `market:` and `app:` schemes are blocked because ad redirects use them
  to jump to an app store;
* `setSupportMultipleWindows(false)` and a `WebChromeClient.onCreateWindow` that
  returns `false` close the other popup path;
* main-frame **ad-landing** jumps are blocked even when a click-layer makes them
  look gesture-driven. A third-party navigation to a cheap/suspicious TLD
  (`.top`, `.cfd`, `.xyz`, …) or an ad-shaped URL (`clickid=`, `aff=`, `redirect=`)
  is refused with a toast, so the reader stays on the chapter. This is what stops
  new domains that are not yet in any list, e.g. `yourbestplace.top` and
  `ho.beefycasease.cfd`;
* invisible full-screen click-layers (fixed/absolute, high z-index, transparent)
  are hidden, and fake “Chrome Mobile WebView Privacy” / notification-permission
  nags are removed. This includes nags rendered inside same-origin
  `about:srcdoc` iframes (the main-frame text scan cannot see those; the iframe
  body is checked directly, while cross-origin real Cloudflare frames cannot be
  read and are left alone). Text that merely says “Cloudflare” is not trusted: a
  fake challenge can use the same wording, so the layer's structure is what gets
  hidden;
* JS `alert`/`confirm`/`prompt` dialogs whose text matches a notification,
  push-permission or anti-adblock nag are suppressed instead of shown.

## Lists

| File | Source | Contents |
|---|---|---|
| `easylist.txt` | easylist.to | ads |
| `easyprivacy.txt` | easylist.to | trackers |
| `ublock-filters.txt` | uBlockOrigin/uAssets | ads + trackers |
| `ublock-annoyances.txt` | uBlockOrigin/uAssets (`annoyances-others.txt`) | overlays/popups |
| `ublock-badware.txt` | uBlockOrigin/uAssets | malware |
| `novelspeak.txt` | bundled local supplement | first-party popunders and ad slots missing upstream (e.g. `empirenovel.com/po.js`, `.pub`, `#reader-bottom`) |

Licences and attribution are in `app/assets/adblock/NOTICE.txt`.

Settings → Ad blocking → **Update lists** downloads fresh copies to
`filesDir/adblock/`. The loader prefers those files over the bundled assets; a
failed download leaves the bundled lists untouched. There is no signature check
because filter lists are not signed; downloads use HTTPS and are size/format
checked.

Custom filters are stored separately in `filesDir/adblock/user.txt` and loaded
after the bundled and downloaded lists, so an update never overwrites them. The
element picker appends to the same file; the editor caps it at 500 lines and
rejects control characters.

## Performance and limits

* Cold load parses ~168k lines and builds the index; the engine is swapped in
  atomically, and requests pass through until it is ready. If a page finishes
  before the index, the engine-ready callback re-injects the cosmetic layer
  instead of waiting for a reload. On the API 35 emulator the log line was
  `adblock ready network=123193 cosmetic=32406 scriptlets=4612 build=70ms skipped=213`,
  and the engine was ready under a second after process start.
* On the same emulator, the chapter page reported `Ad 0/122` (122 cosmetic
  selectors applied) and the large interstitial overlay was removed; the in-app
  self-test reported `22/22 passed`. The host harness now covers 65 network,
  cosmetic and picker checks, and the Chromium procedural fixture covers 17.
* The site shield opened the blocked-request panel, the element picker saved a
  `host##selector` rule, and the custom-filter editor showed that rule. The
  picker bridge rejects newlines, filter separators and invalid hosts.
* On a physical iqoo I2214 (Android 15), the live home page reported `Ad 3/127`
  (3 network requests blocked, 127 cosmetic selectors applied) and the in-app
  self-test passed 22/22. On the reported problem chapter
  (`/novel/my-werewolf-system/67`) the final build rendered the chapter cleanly
  with `Ad 0/125` (108 spoken sentences); the fake Cloudflare/notification
  click-layer (including its same-origin `srcdoc` iframe nag) was gone.
  Logcat showed the redirect guard refusing `yourbestplace.top`
  (`gesture=false suspicious=true`) and `ho.beefycasease.cfd`
  (`gesture=true suspicious=true`), with the WebView staying on the chapter.
* The debuggable test build was inspected over Chrome DevTools Protocol. The
  exact fake “Chrome Mobile WebView Privacy” modal, a transparent full-screen
  click-layer, and a Cloudflare-styled decoy were injected into the live page:
  the first two became `display: none`, the Cloudflare-like decoy was preserved.
  The same inspection showed `window.__nsAdblock` present and `hidden=125` after
  the engine-ready re-injection, fixing the startup race.
* `shouldInterceptRequest` runs on a WebView background thread; the engine is
  immutable after build, so no locking is needed on the hot path.
* Stats notifications are throttled to 120 ms so an ad-heavy page cannot flood the
  UI thread with updates.
* The bridge accepts at most 32 KB per call and 25 calls/second, and validates
  names, so hostile page JavaScript cannot use it as a CPU amplifier.
* No response-body filtering, no redirect-target blocking, no `$csp`,
  `$removeparam`, or trusted scriptlets. Those need a proxy/MITM or a Chromium
  fork, not a WebView client.

## Verification

* `AdBlockSelfTest` (Settings → Ad blocking → **Self-test**) covers host anchors,
  exceptions, `$third-party`, `$domain`, `$script`, regex, document exceptions,
  cosmetic host/generic rules, scriptlets and PSL resolution. It is deterministic
  because it uses inline rules, not the mutable lists.
* The JVM harness in `tools/adblock-test/` runs the same suite and can print index
  statistics against the bundled lists:

```bash
kotlinc app/src/app/novelspeak/adblock/*.kt tools/adblock-test/TestMain.kt \
  -include-runtime -d /tmp/adblock-test.jar
java -jar /tmp/adblock-test.jar app/assets/adblock/public_suffix_list.dat
```

* The full app was compiled with Kotlin 2.2.20 against the Android 34 jar, dexed
  with R8/D8 9.5.28, packaged with `aapt2`, signed with `apksigner`, installed on
  an API 35 emulator, and exercised there. The JS runtime was also tested in
  Chromium with a fake bridge: initial hiding, `:has-text`/`:style`, dynamic
  class/id lookup via `MutationObserver`, `window.open` neutralisation, and the
  overlay heuristic all passed.
* `tools/adblock-test/procedural.sh` is a headless-Chromium regression for the
  procedural operators added after the upstream comparison. It checks quoted and
  regex arguments for `:matches-attr`, `:has-text`, `:matches-css`,
  `:matches-path` and `:min-text-length`, including negative cases:
  `PASS {"attr-hit":true,...,"path-miss":false}`.
* `tools/extract-test/prefetch-index.html` links to
  `ad-hidden-adblock.html`; on the emulator the hidden WebView logged
  `prefetch ready blocks=2`, proving the prefetched chapter ran the network,
  cosmetic and extraction pipeline.

## 2026-11-03: TTS extraction and first-page race

Target page: `https://www.empirenovel.com/novel/my-werewolf-system/67`.

### Root cause: cosmetic-hidden text reached Readability

The network rules already blocked the ad network
(`||richeryawp.com^`), but two things were still wrong:

1. `extract.js` runs Readability against a **clone** of the document. The clone
   carries no computed styles, and the article collector deliberately ignores
   visibility for Readability's detached holder. An element hidden by a
   cosmetic rule (for example `##.ad--article`) was therefore extracted as
   ordinary chapter text and spoken by both system TTS and neural TTS.
2. Extraction could start before the adblock engine existed or before
   `__nsAdblockInit` had inserted the cosmetic CSS. That made the first chapter
   after a cold start especially likely to include an ad slot.

The regression fixture
[`tools/extract-test/ad-hidden.html`](../tools/extract-test/ad-hidden.html)
reproduced it: before the fix the JSON contained
`SPONSORED: Buy the new miracle cream…`. `tools/extract-test/run.sh` now checks
that the hidden block is dropped while the real chapter text survives.

The fix is in three places:

* `extract.js` now maps each Readability block to its live DOM node. A block
  whose only live match is hidden (`display:none`, `visibility:hidden`,
  zero client rects) is dropped; a block with no live match is kept so a
  DOM-restructured chapter is not lost. Hidden nodes are matched with
  `textContent` because `innerText` is empty on `display:none`.
* `MainActivity.extractNow` waits up to 1.5 s for the first adblock engine
  build and for `AdBlocker.inject` to finish applying cosmetic rules before it
  installs the extractor. If ad blocking is disabled or the list build fails,
  the callback proceeds immediately; blocking can never stall reading.
* `content.js` flushes its first generic class/id batch synchronously inside
  `__nsAdblockInit`. The previous 120 ms debounce let a generic rule such as
  `##.ad--article` miss the extraction window even when the engine was ready.

### Target-page supplement

`app/assets/adblock/novelspeak.txt` is loaded after the five upstream lists and
is intentionally separate from **Update lists**:

```text
||empirenovel.com/po.js
empirenovel.com##.pub
empirenovel.com###reader-bottom
```

`po.js` is a first-party, obfuscated popunder/anti-adblock script (it probes an
`ad_slot`, hijacks `window.open`, builds a form and submits it). It is not in
EasyList because it is first-party. `.pub` and `#reader-bottom` are the two ad
containers outside the chapter body; EasyList has no matching rule for either.
The engine probe in `tools/adblock-test/TestMain.kt` now asserts that the script
is blocked and both selectors are present in `cosmeticFor("www.empirenovel.com")`.

Runtime check on the API 35 emulator with the fixture:

```text
adblock ready network=122885 cosmetic=32405 scriptlets=4612 build=109ms skipped=527
extract url=http://localhost:8765/ad-hidden-adblock.html ... blocks=2
gen start "The Lantern The harbour was " ...
gen start "She turned the page and kept" ...
```

`blocks=2` is the two real chapter paragraphs; the `SPONSORED` paragraph is gone.
The second fixture (`ad-hidden-adblock.html`) has no inline CSS: the ad is hidden
only by the engine's `##.ad--article` rule. This is the important regression: the
first generic class/id batch is flushed synchronously in `__nsAdblockInit`, before
the extraction callback, rather than waiting for the previous 120 ms debounce.
The TTS queue receives only the visible text, so the fix applies equally to the
system engine and the sherpa engines (extraction happens before either speaks).
The same fixture was run with both engines selected: system reported
`tts init ok voices=442` / `tts render ok` for the two real paragraphs, and
sherpa logged `gen start` only for “The Lantern…” and “She turned…”.

### Upstream comparison (checked 2026-11-03)

Brave's `adblock-rust` is the closest mature reference:

* `adblock-rust` 0.13.5 (2026-10-28) supports network blocking, cosmetic
  filtering, resource replacements, hosts syntax and uBlock syntax extensions;
  the 0.13 line moved lists to FlatBuffers, and Brave reported a 75% engine
  memory reduction in v1.85 (2026-01-05).
* Brave's procedural filtering supports `:has-text`, `:matches-attr`,
  `:matches-css`, `:matches-css-before`, `:matches-css-after`,
  `:matches-path`, `:min-text-length`, `:upward` and `:xpath`, with CSS
  validation during parsing.
* uBO's static syntax (Oct 2026) defines the same operators plus `:has`,
  `:matches-prop`, `:matches-media`, `:not`, `:others` and `:watch-attr`.
  uBO prefers native `:has()` when Chromium supports it (Chromium 105+).

NovelSpeak's engine handles the high-volume subset plus the low-frequency
operators: `:has-text`, `:matches-attr`, `:matches-css`, `:matches-css-before`,
`:matches-css-after`, `:matches-path`, `:matches-prop`, `:matches-media`,
`:min-text-length`, `:upward`, `:xpath`, `:others`, `:watch-attr`, `:remove`,
`:style`, `:remove-attr` and `:remove-class`. The bundled lists currently
contain 498 `:has-text` rules, 662
`:style`, 51 `:upward`, 26 `:xpath`, 46 `:remove`, 6 `:matches-attr` and
5 `:matches-path`.

### Document-start popup guard

WebView has no framework hook that runs JavaScript before a document's own
scripts. AndroidX WebKit 1.14.0 provides
`WebViewCompat.addDocumentStartJavaScript(web, script, setOf("*"))` behind
`WebViewFeature.DOCUMENT_START_SCRIPT`; the build now vendors the WebKit and
annotation classes (`tools/fetch-webkit-deps.sh`) and installs a minimal guard
for both the visible and prefetch WebViews:

```js
window.open = function () { return null; };
document.addEventListener('click', function (e) {
  var a = e.target && e.target.closest ? e.target.closest('a[target="_blank"]') : null;
  if (a) a.removeAttribute('target');
}, true);
```

This is deliberately **not** the full `content.js`. Loading the full runtime at
document-start set `__nsAdblock.__v` before the later main-world initializer and
suppressed it, so cosmetic rules never applied. The guard is idempotent
(`__nsEarlyPopupGuard`) and only does the one thing that must happen before
first-party code can capture `window.open`. Full list scriptlets still run at
commit-visible/page-finished; the early guard is what defeats
`empirenovel.com/po.js`, which probes the DOM and hijacks `window.open` during
parse.

Older WebViews that do not advertise `DOCUMENT_START_SCRIPT` log
`adblock document-start unsupported` and fall back to the existing
commit-visible injection and the local `po.js` network rule. If the popup
setting changes, or ad blocking/cosmetic filtering is turned off, the handler
is removed and (when re-enabled) re-added on the next resume/injection, so
future documents follow the current setting.

### Prefetch WebView coverage

The hidden prefetch WebView previously ran only extraction. It now gets the same
pipeline as the visible page:

* its own `AdBlockBridge`, with the prefetch document URL passed explicitly;
* `AdBlocker.intercept(request, link)` so network rules run against the
  prefetched chapter, not against the visible page's global URL;
* `AdBlocker.installDocumentStart`;
* the engine-ready wait plus `AdBlocker.inject(v, link)` before extraction.

Concurrent cosmetic injections for one WebView/URL are coalesced: extraction
registers as a waiter instead of starting a second injection, and a 1.5 s
watchdog releases waiters if a destroyed WebView swallows the
`evaluateJavascript` callback. The local fixture reports
`prefetch ready blocks=2`; the live target chapter reports:

```text
adblock document-start installed
adblock inject init host=www.empirenovel.com hide=122 procedural=0
prefetch ready blocks=56 url=https://www.empirenovel.com/novel/my-werewolf-system/68
```

On the visible target chapter, Chrome DevTools Protocol inspection after the
document-start change reported `__nsEarlyPopupGuard=true`,
`String(window.open)` overridden, `.pub` and `#reader-bottom` computed as
`display:none`, `hidden=129`, and `window.open('https://example.com/…')`
returning `null` without navigating. Extraction contained 39 reader blocks
(8,210 characters), no `sponsored`/`miracle cream`/`buy now` matches, and the
TTS `gen start` lines contained only chapter prose.

### iQOO I2214 cold-start result

On the physical iQOO I2214 (Android 15, arm64), installed over the existing
release-signed package with the release key so app data was preserved:

* list parsing/indexing took **~3.7 s** on a cold process start, longer than the
  original 1.5 s extraction wait. The `ad-hidden-adblock.html` fixture exposed
  this: extraction ran at 3.25 s, before the engine was ready at 5.02 s, and the
  TTS queue received `blocks=4` including the sponsored paragraph.
* raising the bounded wait to 8 s fixed it. The next cold run logged
  `adblock ready` before `extract ... blocks=2`, and the only `gen start` lines
  were the two real paragraphs.
* the live target chapter then logged `extract ... blocks=86`, no ad text in
  extraction or TTS, `hidden=137`, and the same document-start popup checks.
  Prefetch reported `prefetch ready blocks=53` for chapter 68.
* the system TTS engine was also exercised (`tts init ok voices=473`,
  repeated `tts render ok`) against the same cleaned extraction, then the
  original sherpa setting was restored.

### What is still impossible in a WebView

* **Response-level `$removeparam`, `$csp`, `$permissions`, `$replace`,
  `$urltransform` and body rewriting.** `shouldInterceptRequest` cannot inspect
  or edit the response the renderer receives. A WebView can only substitute a
  complete response, so stubbing these rules would either drop the page or ship
  a wrong body. They need a proxy/MITM or a Chromium fork and stay deliberately
  unsupported.
* **Redirect-target blocking.** The interceptor sees the initial URL; it cannot
  observe an HTTP 30x chain.
* **Full document-start scriptlet runtime.** The document-start hook must stay
  short and self-contained; loading the full list runtime there raced the
  main-world initializer. Only the popup guard is installed there, and
  list-specific scriptlets stay in the main-world runtime.
* **Resource replacements.** Brave/uBO ship a large resource library for
  `$redirect`/`$redirect-rule`; NovelSpeak only has a handful of surrogates.
  Importing the uBO resource files would reduce more tracker breakage.

Priority order is now response-level capabilities (proxy/MITM), a larger
redirect-resource library, and replacing the local supplement with upstream
rules once upstream ships them. The extraction filter, first-page wait,
document-start guard and prefetch pipeline close the TTS-visible paths.
