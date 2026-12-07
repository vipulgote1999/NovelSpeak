# NovelSpeak

An Android browser that reads any serialized novel aloud — with neural voices that work offline,
screen-off controls, and no account, meter or telemetry.

<p align="center">
  <a href="https://novelspeak.pages.dev/"><strong>Website</strong></a>
  &nbsp;·&nbsp;
  <a href="https://novelspeak.pages.dev/features/">Features</a>
  &nbsp;·&nbsp;
  <a href="https://novelspeak.pages.dev/voices/">Voices</a>
  &nbsp;·&nbsp;
  <a href="https://novelspeak.pages.dev/changelog/">Changelog</a>
  &nbsp;·&nbsp;
  <a href="https://novelspeak.pages.dev/privacy/">Privacy</a>
  &nbsp;·&nbsp;
  <a href="https://github.com/vipulgote1999/NovelSpeak/releases/latest">Download</a>
</p>

<p align="center">
  <a href="docs/media/novelspeak-launch-landscape.mp4" title="Watch the 23-second launch film (with audio)">
    <img src="docs/media/novelspeak-launch-landscape.gif" alt="NovelSpeak launch film — real reader with read-along highlight and player" width="960">
  </a>
</p>

<p align="center">
  <a href="docs/media/novelspeak-launch-landscape.mp4"><strong>▶&nbsp; Watch the 23-second launch film (with audio)</strong></a>
  &nbsp;·&nbsp;
  <a href="docs/media/novelspeak-launch.mp4">Portrait (9:16) original</a>
  &nbsp;·&nbsp;
  <a href="docs/media/novelspeak-launch-contact-sheet.jpg">Contact sheet</a><br>
  <sub>16:9 · 1920 × 1080 · 23 s · real app UI · no narration · GIF autoplays inline; MP4 keeps the audio</sub>
</p>

**Why it exists.** Chrome's *Listen to this page* keeps playing while the screen is locked (Google's
help doc says so), but it is limited to supported sites: *"This feature isn't available yet on all
websites."* It also needs the *Make searches and browsing better* data-sharing setting. NovelSpeak
instead extracts the chapter you are actually on — on any novel site — with Readability plus a
density fallback, keeps reading through screen-off with a foreground service, and does the voices
on-device after a one-time model download. Free file readers (ReadEra, PocketBook, Moon+) can read
documents but cannot open a URL; paid AI readers are good at documents but bill subscriptions and
require accounts. This app is the combination none of them ship.

**Home tab** (v1.2): opening the app lands on a quiet new-tab page — wordmark, one search field, a
curated shortcut grid for novel sites (and Library), and *Continue reading* cards. No feed, no ads,
no personalization profile.

**Around the reader** (v1.2): local library with reading position and *Continue reading*; share-sheet
and selected-text intake; true per-site reader mode; sleep timer (minutes or end-of-chapter); reader
typography (font, size, family, theme, width); pronunciation dictionary applied to both engines;
volume boost, pitch and skip-silence; offline audio capture to WAV; paywall/login **detection** with
an honest warning (no bypass); diagnostics bundle and a privacy page; no ads, analytics or accounts.
On-device voice previews (Kokoro, Supertonic, Pocket narrator) audition without disturbing the
active engine; the current voice is shown in the player card, and the card collapses to a 56 dp
mini bar (status, play/pause, progress) when the page needs the space. Reading chrome is a single
app bar: Reader and the ad-block shield are inline controls in the address pill, and the chapter
title sits in the player card instead of a second row. The UI honors the system reduced-motion
setting and reflows at 1.3×/2× text scale (two-column shortcuts, two-row filters, scrollable
sheets and menus). Also: chapter prefetch (next chapter
extracted in a hidden WebView so playback never waits), word-level
read-along, bookmarks (saved sentences with snippets), EPUB/PDF/plain-text import (PDF is text-layer
only, no OCR), translation hand-off to the system browser, a two-pane tablet/landscape layout, and
signed model-catalog verification (`tools/model-catalog-sign.sh`).

- **Any URL**: full WebView browser with URL bar, back/forward, reload.
- **Imports**: EPUB, PDF (text layer) and plain-text files are extracted into app-private storage,
  shown in Library and Continue reading, reopen in the reader, and keep their playback position.
- **Library**: search, All/Chapters/Imported/Finished filters, a two-column grid at ≥600 dp, and
  recycled rows so large libraries open without a long frame.
- **Generic extraction**: Mozilla Readability + a text-density fallback; works on serialized
  chapter pages and standard article layouts (next-chapter detection, append-as-you-go).
- **Two TTS backends**, switchable in settings:
  - **Android system TTS** — instant, offline, every language the device ships, no download.
  - **Neural voices (sherpa-onnx)** — downloaded on demand from upstream, SHA-256 verified:
    - **Kokoro** (2 curated English voices — Heart US female, Adam US male; 103 MB int8).
    - **Supertonic 3** (2 curated fast styles — F1 female, M1 male; 123 MB int8), the
      benchmark's speed/memory winner and the default once installed.
    - **Pocket TTS** (zero-shot voice cloning from a reference clip; 98 MB int8).
    - **ZipVoice** (zero-shot cloning with a verbatim transcript, zh + en; 104 MB int8 plus a
      52 MB 24 kHz vocoder).
- **Screen-off playback**: media-playback foreground service + wake lock + MediaSession controls.
  Wired/Bluetooth headset buttons (play/pause, next, previous) work for both engines: system TTS is
  rendered to PCM and played in-process so Android routes media keys to NovelSpeak. See
  [docs/media-controls.md](docs/media-controls.md).
- **Streaming pipeline**: sentences are pre-split, the next 1–2 are generated while the current one
  plays, PCM goes straight into a low-latency AudioTrack — no waiting for a whole chapter.
- **Read-along**: the spoken paragraph is highlighted and auto-scrolled on the page itself.
- **Auto mode** (setting): pages are extracted and read automatically, and at the end of a
  chapter the reader prompts, opens the next chapter, waits 2.5 s and continues. Off by default.
- **Generation ahead of playback**: sentences are synthesized up to ~12 s of buffered audio
  while the current one plays, so sentence changes do not wait for synthesis.
- **Prewarm + preroll**: the selected neural engine is prepared when content is queued (hiding
  its cold load), and up to 8 s / 4 sentences are rendered while playback is held, so Play starts
  as soon as the first PCM arrives. Voice changes update the live engine instead of reloading the
  model. See [docs/superpowers/specs/2026-11-03-tts-latency-design.md](docs/superpowers/specs/2026-11-03-tts-latency-design.md)
  and [docs/benchmarks/2026-11-03-tts-benchmark.md](docs/benchmarks/2026-11-03-tts-benchmark.md).
- **Audio cleanup**: vocoder hiss is suppressed and sentence boundaries are faded, so quotes /
  dialogue boundaries do not click or hiss. See [docs/audio-quality.md](docs/audio-quality.md).
- **Ad blocking**: EasyList/EasyPrivacy/uBlock lists, a token-indexed matcher, cosmetic filtering,
  popup/redirect blocking and a per-site bypass. Pure Kotlin, no native dependency. See
  [docs/adblocker.md](docs/adblocker.md).

Tuning values are not guesses: they were reverse-engineered from two shipped apps (HayaiTTS,
NekoSpeak) and are listed with their provenance in [OPTIMIZATIONS.md](OPTIMIZATIONS.md).
The reverse-engineering notes are in [docs/re-natural-ai-voices.md](docs/re-natural-ai-voices.md).

## What's new in 1.6.0

This release adds local manga archives to the image reader:

- **CBZ and ZIP import** from the manga reader or a file manager. Pages are filtered, sorted
  naturally (`page2` before `page10`), copied into a pruned cache under byte limits, then run
  through the same OCR and playback pipeline.
- **Manga reader** with continuous feed, word highlighting, whole-box highlighting on the page
  and automatic page turns that follow the spoken text. Tapping a bubble jumps to that line.
- **Provider support** for MangaDex, Webtoons, Tapas, WeebCentral, Comizy/MangaBuddy and
  Anime-Planet hosted chapters, plus a hardened generic extractor for other image sites.
- **Reading order** for rows, columns and right-to-left pages, with line-break repair and
  non-speech filtering.
- **Play readiness** carried over from 1.4.0: Android 16 target (API 36), signed AAB,
  16 KB page alignment, WebView hardening, download consent and redacted diagnostics.

Full history: [CHANGELOG.md](CHANGELOG.md).

## Install

Download the latest APK from [GitHub Releases](https://github.com/vipulgote1999/NovelSpeak/releases/latest):

- `NovelSpeak-1.6.0-release-arm64-v8a.apk` — Android 7.0 (API 24)+, arm64-v8a.
- `NovelSpeak-1.6.0-release-arm64-v8a.apk.sha256` — verify with `sha256sum -c`.

The release APK is signed with the dedicated release key. If you previously installed a
debug-signed build, uninstall it first; that erases its settings and downloaded models.

For development, `./build.sh` produces a debug-signed `build/NovelSpeak-debug.apk`:

```bash
termux-open build/NovelSpeak-debug.apk      # opens the system installer
```

arm64-v8a only by default (the neural `.so`s are ~32 MB). First run asks for notification
permission (needed for the playback notification).

## Use

1. Open a chapter (the home screen offers Royal Road, Scribble Hub, WebNovel, Wattpad,
   Project Gutenberg and Wikipedia shortcuts; the address bar accepts any HTTPS URL).
2. Tap **Read** — the page is extracted and queued.
3. **▶ / ⏸**, **⏮ / ⏭** move by sentence, **■** stops, **− / +** change speed.
4. **Next ch** follows the page's own "next chapter" link and appends it to the queue.
5. **⚙** → choose engine, install a neural model, pick a voice, tune threads/NNAPI/prefetch.

### Story cast (experimental)

Tap **Cast** in the player to give the narrator and characters different on-device voices. The
analysis runs locally, preserves the author's text, and only adds speaker labels and voice ids.
Supertonic exposes 10 speakers in one model (F1–F5, M1–M5), so a cast does not download a model per
character. Long-press **Cast** to review the roster. Lines the parser cannot resolve stay in the
narrator's voice and are counted as *to review* rather than given a confident wrong voice. Story
cast currently requires Supertonic or Kokoro; system TTS, Pocket and ZipVoice fall back to a
narrator-only queue.

Lines the parser cannot resolve stay with the narrator. While one is playing, open **Cast** and tap
**Fix current line** to assign it to the right character; the correction is chapter-scoped and
survives reopening the book. Tap **Preview** on any character to hear one of their real lines with
the assigned voice. Cast dialogue also trims Supertonic's digital padding, so a one-word line is no
longer surrounded by a second of dead air.

Quality and latency are measured, not assumed: the 2026-11-06 evaluation covers host and on-device
RTF, speaker-switch overhead, ASR word error rate, F0 separation, and an audio-capable judge.
See [the benchmark](docs/benchmarks/2026-11-06-story-cast-quality.md) and the reproducible
[`tools/cast-benchmark`](tools/cast-benchmark/README.md) harness. Headline: 4–5/5 voice
distinction, 96.2% word accuracy after spelling normalisation, Supertonic RTF **0.168 host /
~0.50 emulator**, and near-zero speaker-switch cost. Kokoro is ~3× slower in absolute synthesis but
closer to normal audiobook pacing; it remains the quality option pending a listening test.
Ultra-short lines and emotional range are the open quality work.

### Manga (image chapters)

Open a manga chapter in the browser and tap **Manga**. The extractor walks the page, reads the
site's serialized page list when it has one, rejects logos/avatars, and keeps the longest run of
consecutive page images. MangaDex, Webtoons, Tapas, WeebCentral and Comizy (including MangaBuddy
links) chapter URLs resolve through native API/HTML adapters as soon as they are opened, so their
reader pages do not need to render in the WebView. Anime-Planet hosted chapters are captured
through the verified browser page because their CDN rejects direct HTTP downloads. See
[docs/manga-providers.md](docs/manga-providers.md) for the verified provider matrix. The
dedicated reader stacks those pages in one continuous scroll, runs ML Kit OCR
on-device page by page, and streams the text into the existing TTS queue while later pages are
still being processed.

For local files, open **Manga** from home and choose **CBZ / ZIP archive**, or open a `.cbz` /
`.zip` from a file manager. Archive pages are filtered, sorted naturally (page2 before page10),
copied into a pruned cache, and then run through the same OCR and playback pipeline. Folder
import is not supported yet.

The bubble being spoken is outlined on the page (all boxes when short bubbles were joined), the
feed scrolls it into view, and the text panel shows the current chunk with word-level read-along.
**Chunks** lists every detected chunk with its page; tap one to jump. OCR language and
left-to-right/right-to-left reading order live in the manga settings. Everything after the page
download runs on the device: OCR, reading-order sorting, chunk validation, and speech.

### Ad blocking

Ads are blocked at three levels, because a WebView cannot be a mini-uBO:

* **Network** — `shouldInterceptRequest` matches each subresource against EasyList,
  EasyPrivacy and uBlock rules and returns an empty body. Rules are indexed by a rare
  token (the same strategy as Brave's `adblock-rust`), so a request checks a handful
  of buckets instead of 120k patterns. Requests are typed from `Sec-Fetch-Dest`,
  hosts-file rules are parsed, and `$denyallow`, `$to`/`$from`, `$genericblock`,
  `$specifichide`, `$redirect-rule` and entity domains are honored.
* **Cosmetic** — a content script hides site-specific selectors and asks native code
  for generic selectors that match the classes/ids actually present on the page.
  It also handles `:has-text`, `:matches-css-before/after`, `:matches-prop`,
  `:matches-media`, `:upward`, `:others`, `:style`, `:remove` and friends.
* **Behavioural** — popups/redirects are blocked when a `$popup` rule matches a
  non-gesture navigation, `window.open` is neutralised, and blocked tracker scripts
  get small surrogates (`ga`, `googletag`, `fbq`, …) so the page keeps working.
  Full-page jumps to suspicious ad-landing domains (for example
  `yourbestplace.top` or `ho.beefycasease.cfd`) are refused even when an invisible
  click-layer makes them look gesture-driven. Fake “Chrome Mobile WebView Privacy”
  / notification-permission nags and transparent full-screen click-layers are
  removed — including nags inside same-origin `srcdoc` iframes — while real
  page content and cross-origin Cloudflare-style security widgets are left alone.

Recent additions: a document-start popup guard runs before any page script; the expanded
scriptlet library covers fetch/XHR, timers, animation frames, event listeners, cookies, storage,
dialogs and JSON pruning; `$removeparam` strips tracking parameters from navigations; and the
site shield has a blocked-request log plus an element picker. Full details in
[docs/adblocker.md](docs/adblocker.md) and the [reverse-engineering notes](docs/adblocker-re.md).

The **Ad** button in the URL bar disables blocking for the current site and reloads.
Settings → **Ad blocking** has the master switch, cosmetic/popup/tracking toggles, **Update
lists**, **Self-test**, **Status** and a **Custom filters** editor. The lists are bundled
(≈5 MB); updates are downloaded to `filesDir/adblock/` and override the bundled copies, while
personal rules live in `user.txt`.

Limits worth knowing: WebView exposes no reliable resource type beyond `Sec-Fetch-Dest`, no
redirect targets, and no response bodies. `$csp`, `$replace`, trusted scriptlets and system-wide
VPN/DNS blocking are out of scope; `$removeparam` can only rewrite document/navigation URLs,
not subresources. Licences and sources are in `app/assets/adblock/NOTICE.txt`.

### Reader reliability

- The sherpa-onnx callback now follows the library contract (`1 = continue`,
  `0 = stop`); the previous inverted return truncated every sentence after the
  first 1.2 s chunk.
- Duplicate `onPageFinished` events for the same URL no longer rewind playback.
- Extraction normalizes site-level dotted obfuscation, skips CSS-hidden nodes, and
  keeps short repeated dialogue.
- Long sentences split at punctuation/whitespace boundaries, with a 180-char
  default and a migration for the old 90-char default.
- **Neural text safety**: raw chapter text is sanitized before Kokoro/Pocket.
  Quote glyphs (which Kokoro renders as audible junk at every dialogue boundary),
  asterisks, ellipses and dashes are normalized without touching words, punctuation-only
  fragments are skipped, short dialogue fragments are merged, and a saturated/garbage
  output chunk is dropped instead of played. See
  [docs/tts-text-normalization.md](docs/tts-text-normalization.md).
- The reader and settings screens respect status/navigation bar insets.
- **Playback resilience**: a blocking `AudioTrack.write()` interrupted by pause/flush no longer
  kills the PCM writer permanently; short writes abort only the current chunk and the thread
  is self-healing. Transient audio-focus loss resumes when the interruption ends; a user pause
  still clears the resume intent. Pause during "Preparing audio…" cancels the pending prepare.
- **System TTS** cannot replay a stale sentence after a quick pause/resume (each queued task
  carries a cancellation epoch). See [docs/tts-playback-resilience.md](docs/tts-playback-resilience.md).
- **Ad text is no longer read aloud**: extraction drops a block when its only live match is
  hidden (`display:none`, `visibility:hidden` or zero client rects), and waits for the filter
  engine + cosmetic CSS before cloning. A bundled local supplement covers first-party popunder
  scripts and reader-bottom ad slots that upstream lists miss.
- **Settings no longer slows saved speech speed**: slider rows do not write preferences while
  the page is being built; both engines report a 3.0× ceiling before preparation.

Root causes and on-device evidence: [docs/reader-fixes.md](docs/reader-fixes.md).

### Neural voices

`⚙ → Neural model → Install` downloads and SHA-256-verifies the upstream sherpa-onnx bundle:

| Model | Size | Voices |
|---|---|---|
| Kokoro int8 (`kokoro-int8-en-v0_19`) | 103 MB | 2 curated English voices (Heart US female, Adam US male; 11 shipped upstream) |
| Supertonic 3 int8 (`sherpa-onnx-supertonic-3-tts-int8-2026-05-11`) | 123 MB | 2 curated fast styles (F1 female, M1 male; 20 shipped upstream) |
| Pocket TTS int8 (`sherpa-onnx-pocket-tts-int8-2026-01-26`) | 98 MB | zero-shot clone from a reference clip; ships `test_wavs/bria.wav` as the default narrator |
| ZipVoice distill int8 (`sherpa-onnx-zipvoice-distill-int8-zh-en-emilia`) | 104 MB | zero-shot cloning with a verbatim transcript (zh + en); needs the 52 MB `vocos_24khz.onnx` vocoder |
| Vocoder 24 kHz (`vocos_24khz.onnx`) | 52 MB | dependency for ZipVoice |

Nothing is bundled in the APK. Downloads come from the official
`k2-fsa/sherpa-onnx` `tts-models` release; hashes are pinned in `ModelManager.kt`.

## Website

The project site is live at **https://novelspeak.pages.dev/** (Cloudflare Pages) and
**https://vipulgote1999.github.io/NovelSpeak/** (GitHub Pages mirror; the privacy-policy URL
registered in Play Console). It is plain HTML, CSS and one small script in [`site/`](site/) — no
build step. Links are relative so the same files work at a domain root and under `/NovelSpeak/`. Edit `site/`, then run `node tools/site-check.mjs` (structure, paths, budgets,
tokens, contrast). Deployment, custom domains and the token-gated workflow are in
[`docs/cloudflare-pages.md`](docs/cloudflare-pages.md); the design contract and claim ledger are in
[`docs/website/`](docs/website/).

## Build

### On-device (Termux, no Android SDK/Gradle)

```bash
pkg install -y openjdk-21 kotlin d8 aapt2 apksigner zip
# platform android.jar (API 34 is enough for resource linking in Termux; the manifest targets 36)
mkdir -p ~/build/cache && cd ~/build/cache
curl -LO https://dl.google.com/android/repository/platform-34-ext7_r03.zip
unzip -o platform-34-ext7_r03.zip "android-34/android.jar" -d sdk34
# deps
mkdir -p ~/build/deps && cd ~/build/deps
curl -LO https://github.com/k2-fsa/sherpa-onnx/releases/download/v1.13.8/sherpa-onnx-1.13.8.aar
curl -LO https://repo1.maven.org/maven2/org/apache/commons/commons-compress/1.27.1/commons-compress-1.27.1.jar
curl -LO https://repo1.maven.org/maven2/commons-io/commons-io/2.20.0/commons-io-2.20.0.jar
# d8 9.x from Google Maven (Termux's d8 3.3 crashes on commons-io)
curl -LO https://dl.google.com/dl/android/maven2/com/android/tools/r8/9.5.28/r8-9.5.28.jar && mv r8-9.5.28.jar r8.jar
cd - && DEPS="$HOME/build/deps" tools/fetch-webkit-deps.sh
ANDROID_JAR="$HOME/build/cache/sdk34/android-34/android.jar" \
  TARGET_SDK=36 DEPS="$HOME/build/deps" ./build.sh
```

`build.sh` runs: `aapt2 link` → `kotlinc` → `d8` → package dex + `lib/arm64-v8a/*.so` → `zipalign`
→ `apksigner`. It checks for **Kotlin 2.2+** (the sources use `break`/`continue` inside inline
lambdas, which 2.1 cannot compile). On Termux the bundled `kotlin` package is usually new enough;
on a desktop set `KOTLIN_STDLIB` to that compiler's `lib/kotlin-stdlib.jar`, for example:

```bash
KOTLIN_STDLIB="$HOME/.local/share/kotlin-2.2.20/lib/kotlin-stdlib.jar" \
  ANDROID_JAR="$HOME/Android/Sdk/platforms/android-36/android.jar" \
  DEPS="$PWD/deps" ./build.sh
```

The version comes from `app/AndroidManifest.xml`; debug builds use `build/debug.keystore` and are
generated on first run. For a signed release build, set `KEYSTORE`, `KS_ALIAS`, `KS_PASS`,
`KEY_PASS`, and `OUT_APK` — see [RELEASING.md](RELEASING.md). Use `ABI=armeabi-v7a ./build.sh`
for 32-bit devices.

Host-only regression tests (no emulator) run with:

```bash
tools/test-host.sh
```

See [docs/testing.md](docs/testing.md) for the full matrix: focused host areas, headless
Chromium regressions, Maestro device flows, share-intent/rotation/text-scale checks, and
`tools/test-changed.sh` for selecting the tests that match a change.

### Side-by-side dev build

A release-signed install cannot be replaced by a debug APK. To test a work-in-progress build
next to the release app without erasing its library:

```bash
ABI=arm64-v8a tools/build-dev-variant.sh
# output: build/NovelSpeak-dev-arm64-v8a.apk
```

It builds package `app.novelspeak.dev` with label **NovelSpeak Dev**, version `1.6.0-dev`, the
debug key, and its own data, notification channels and diagnostics provider authority. Android
treats it as a separate app, so the release app's library, settings and models are untouched.
The dev app downloads its own models on first use.

### Android Studio

The sources are plain Kotlin. The no-Gradle build vendors only the AndroidX WebKit and
annotation classes needed for document-start script injection, so the project opens
anywhere. For AGP 8 remove the `package="app.novelspeak"` attribute from `app/AndroidManifest.xml`
and set `namespace = "app.novelspeak"` in the module's `build.gradle.kts`; add
`implementation(files("libs/sherpa-onnx.aar"))`, `implementation("androidx.webkit:webkit:1.14.0")`,
`implementation("org.apache.commons:commons-compress:1.27.1")`,
`implementation("commons-io:commons-io:2.20.0")`.

## Architecture

```
MainActivity        WebView browser + player bar + Read/Next-chapter
WebExtractor        injects readability.js + extract.js, parses blocks, highlight/scroll, next link
Reader              sentence queue, cursor, prefetch pipeline, engine-agnostic state machine
TtsEngine           interface
 ├ SystemTtsEngine  android.speech.tts, QUEUE_ADD pipelining, voice/speed
 └ SherpaEngine     sherpa-onnx OfflineTts (Kokoro/Pocket), streaming callback, boundaries
PcmPlayer           low-latency mono 16-bit AudioTrack, drain tracking
MangaFeedView       continuous page stack, lazy bitmap window, follow-the-speech scroll
MangaSession        per-page load → ML Kit OCR → reading order → chunk validation
ModelManager        download + SHA-256 + tar.bz2 extract of model bundles
WavReader           24 kHz mono conversion + NekoSpeak cleanup chain (for Pocket reference clips)
PlaybackService     foreground service + MediaSession + wake lock (screen-off playback)
```

## Known limits

- **Cloudflare-protected sites** may show a challenge inside the WebView; solve it once in the
  browser view and the session cookie persists. NovelSpeak detects the challenge page and does
  not queue its text for speech; extraction resumes on the real chapter page.
- **Pause** stops the engine and resumes at the start of the current sentence (system TTS has no
  pause primitive; this is what all shipped readers do).
- **ZipVoice** transcript-based cloning is now wired (audio + verbatim transcript, zh + en); it
  needs the separate 24 kHz vocoder download. Pocket remains the audio-only cloning path.
- Model downloads are large; use Wi-Fi. Settings shows download %, then per-file extraction
  progress (`Extracting model.int8.onnx 42% (56/134 MB)`). Extraction is single-threaded bzip2 and
  takes roughly 1–3 minutes on a phone; a wake lock + keep-screen-on is held during install so it
  cannot be suspended. A 45 s no-progress watchdog aborts with a readable error.
- The default build is arm64-v8a only.

## License

NovelSpeak is licensed under the [Apache License 2.0](LICENSE). Bundled ad-blocking lists are
redistributed unmodified under their own licenses; see
[app/assets/adblock/NOTICE.txt](app/assets/adblock/NOTICE.txt).

## Roadmap

1. Voice-clone UI (record/import clip → preview → save) using the already-implemented
   `WavReader` chain and `GenerationConfig.referenceAudio` (previews shipped; recording/import
   pending).
2. Per-site extraction rules cache + "always use reader view" toggle.
3. Batch export of multiple chapters (single-chapter WAV capture ships today).
4. Kokoro multi-lang + Kitten voices (deferred; see docs/voice-research.md).
