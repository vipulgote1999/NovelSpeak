# Big-feature gaps vs competitors — December 2026 refresh

**Date:** 2026-12-14 · **Baseline:** NovelSpeak 1.8.0 (the October analysis covered 1.1.0) ·
**Question:** which *big* features do current competitors ship that NovelSpeak does not, and which of
them could let a competitor surpass it?

**Method:** SearXNG web search (18 query angles) plus 15 primary-source page reads on 2026-12-14:
vendor feature/pricing pages, official help docs, and the sherpa-onnx model docs. Claims are tagged
*Observed* (seen on the cited page), *Inferred*, or *Unknown*. The October package
([README.md](README.md), [feature-matrix.md](feature-matrix.md)) stays the historical record; this
document is the delta since then. Most October P0/P1 items have since shipped in NovelSpeak
(library + resume, sleep timer, pronunciation dictionary, chapter prefetch, word-level highlight,
WAV capture, signed model catalog, EPUB/PDF import, paywall detection, typography controls), so
this refresh only lists what is *still* missing — plus newly shipped competitor features.

## Executive summary

1. **The moat from October still holds**: on-device neural voices + generic URL extraction +
   auto-next-chapter + screen-off playback + no account/meter/ads remains unoccupied. Google Chrome
   *Listen to this page* now lists **25 languages**, voice picking, highlighting/auto-scroll and
   lock-screen playback (Observed, Google Help) — but still *"isn't available yet on all websites"*
   and still requires the *Make searches and browsing better* data-sharing setting.
2. **Three new direct competitors now occupy NovelSpeak's exact niche**: **TapListen** (web-novel
   auto-next-chapter, 200+ AI voices, scan & OCR, bilingual reading, cloud sync), **StoryCodex**
   (offline Piper/Kokoro/Supertonic neural narration in 31 languages, bulk offline saving, and a
   spoiler-safe per-story memory), and **Éist** (on-device EPUB/PDF/web/AO3/Royal Road reader, no
   account required) — plus **Readest** and the relaunched **TTSReader** native apps, both with
   **Android Auto / CarPlay**. These compress the time NovelSpeak has to close the gaps below.
3. **The biggest surpass risks are not voice quality — they are series handling, languages,
   in-car listening, and continuity** (sync/backup). Ranked list in §3; recommended build order in §5.

## 1. Competitor deltas since October 2026 (Observed)

| Competitor | New / newly visible big features |
|---|---|
| **TapListen** (direct) | Auto-next-chapter from a URL with <2 s chapter gap, notified stop at series end; extraction preview before import; **text-replacement skip phrases** for recurring site banners; 200+ AI voices / 12 languages incl. on-device offline voices; **scan & OCR of printed books** and scanned PDFs; 10 import formats (PDF, EPUB, DOCX, RTF, TXT, Markdown, web, HTML, Kindle Cloud Reader, images); **bilingual side-by-side reading**; synced bookmarks/continue across devices; sleep timer. Auto-next is Premium-gated. |
| **StoryCodex** (direct) | Three on-device neural engines (Piper, Kokoro, Supertonic) switchable any time; **Supertonic narration in 31 languages with automatic per-segment language detection by script**; Kokoro's 10 Mandarin voices for original-language chapters; **bulk offline chapter saving**; source **repoint + resync** when a serial moves site (progress/Codex preserved, chapters matched by number); a **spoiler-safe "Story Codex" memory of characters, factions and timelines bounded to the current chapter**; dedicated site extractors + readability fallback; full EPUB reader. No browsable source catalog (deliberate). |
| **Éist** (direct) | On-device AI voices (free tier: unlimited listening, 3 voices, no account/ads; Premium $4.99/mo: 60+ voices/engines, chapter pre-synthesis); EPUB/PDF/web/AO3/Royal Road/FicHub fanfiction import; **one-word-at-a-time "Read along" view**; 70,000+ built-in Project Gutenberg classics; word highlighting; speed reading. |
| **Readest** | **CarPlay and Android Auto list the ten most recent books** and resume read-aloud from the saved sentence; four TTS engines incl. **custom user TTS services** and premium cloud voices; **pair an ebook with its audiobook narration**; offline audio generation; sentence + word highlighting; sync & backup across platforms; parallel (bilingual) read. |
| **TTSReader** | New native iOS/Android apps (Oct 2026) **with CarPlay & Android Auto support**; browser extension; podcast creation. |
| **LNReader** (context) | 300+ community source plugins; **batch update checks across the whole library**; custom categories/sorting; offline downloads + progress sync; **backup, restore and migration tools**; user-hosted plugin repos. (Its plugin-scraper model is the Legado pattern — see risks in §6; do not copy.) |
| **Mihon / TachiyomiSY** (manga context) | Library with unread counts, **global automatic update checks**, Updates/History tabs, categories, **tracking sync to MyAnimeList / AniList / Kitsu / MangaUpdates**, automatic backups, Wi-Fi-only chapter downloads. This is the manga feature bar NovelSpeak's 1.5–1.8 manga reader is measured against. |
| **Chrome** | 25 standard-playback languages; **AI playback** that generates a podcast-like conversation from the page and is the default when available; continue across tabs; lock-screen playback. Site coverage and data-sharing gates unchanged. |
| **Speechify** | 2026 repositioning as a voice AI assistant: 400–1,000+ voices, 60+ languages, up to **4.5×**, Chrome/Edge extensions, **AI podcasts and summaries/quizzes from the page**, voice typing, and **desktop→mobile continuity with preserved position**. |
| **ElevenReader** | **Per-character unique voices and custom voice creation are now the headline paid features** (Ultra $11/mo); 32 languages (pricing page claims 90+); up to **4.0×**; offline downloads of pre-generated audio (150 h/mo cap, 60-day retention); 200K+ premium audiobooks (20 h/mo); hour packs; explicitly **no audio export**. |
| **NaturalReader** | **Voice Design** (create a multilingual voice by describing it); voice cloning; **multiple readers alternating by sentence/paragraph**; repeat-sentence and pause controls; ReadAI: **podcast mode, recap summaries, chat with the document, quizzes, Q&A flashcards, snapshot analysis**; speech-to-text including YouTube/tab audio; click-to-read and click-menu (read/copy/highlight/translate); Chrome extension. |
| **Speech Central** | Headlines/RSS tab (follow sites/feeds, **add articles with a headset button while the screen is off**); opens files from **Google Drive / OneDrive / Dropbox / Box**; offline Kokoro pack; BYO-key cloud voices incl. OpenAI Realtime (Dec 2026). |
| **Moon+ / PocketBook / Librera** (file readers) | Still the format bar: OPDS catalogs and Calibre servers, cloud sync, 20+ formats (MOBI/AZW3/DJVU/FB2/CHM/DOCX/ODT…), built-in stores/dictionaries. NovelSpeak covers EPUB/PDF(text)/TXT only. |

## 2. NovelSpeak 1.8.0 status (code audit, 2026-12-14)

Present today: browser + generic extraction + auto-next + prefetch; library with resume, filters and
search; imported EPUB/PDF/TXT; manga (providers, CBZ/ZIP, folder import, OCR, speech-following
feed — but **no shelf**, per [../GOALS.md](../GOALS.md)); system TTS + sherpa neural (Kokoro-en,
Supertonic-en styles, Pocket clone, ZipVoice zh/en clone) capped at **3.0×**; experimental story-cast
(Supertonic/Kokoro only); word-level highlight; sleep timer; pronunciation rules incl. phrase
deletion; volume boost/pitch/skip-silence; single-chapter WAV capture; bookmarks; reading stats;
signed OTA model catalog; diagnostics bundle; deep ad-blocker; tablet two-pane; Play packet ready
but **not yet published** (compliance report, 2026-11-07).

Absent (verified by manifest/code search): Android Auto / CarPlay surface, Wear/widget/tile,
OPDS/RSS/cloud-drive import, any sync or library backup/export UI, camera scan-to-listen flow,
batch (multi-chapter) export, browser tabs, desktop/extension presence, non-English neural models
beyond ZipVoice, voice-record/import UI for cloning (previews ship; recording pending per README
roadmap), and any series-level update tracking.

## 3. The big features that can surpass NovelSpeak (ranked)

Surpass risk = how plausibly this feature alone makes a competitor the obvious choice for
NovelSpeak's core user (long web-serial + manga listener). Effort is inside this codebase's
constraints (framework-only, no Gradle; see [enhancement-roadmap.md](enhancement-roadmap.md)).

| # | Big feature | Who ships it | NovelSpeak today | Risk | Effort |
|---|---|---|---|---|---|
| B1 | **Series-first library**: follow a novel/manga as a series — shelf with covers/unread counts, **batch new-chapter checks + alerts**, bulk offline chapter download, repoint source URL when a site moves | Mihon/LNReader (batch updates, categories), StoryCodex (bulk save, repoint/resync), TapListen (series framing), novel platforms (bookshelf) | Per-chapter library entries; manga shelf explicitly pending; no update check, no alerts, no bulk download | **High** — this is the daily-driver loop for serial readers; StoryCodex/TapListen already frame "the series, not the chapter" | L |
| B2 | **Multilingual neural voices + automatic language detection**: one offline download narrates EN/JA/KO/ZH/ES… by script; native Mandarin voices for originals | StoryCodex (Supertonic 31 languages + Kokoro zh), ElevenReader (32–90), Speechify (60+), Chrome (25) | Neural = English (ZipVoice zh/en clone aside); everything else falls back to system TTS | **High** — translated web novels (xianxia, Korean hunter, Japanese LN) are the core catalogue; [voice-research.md](../voice-research.md) already scoped Kokoro multi-lang (+92 voices, +zh) as small effort, deferred in README roadmap | M |
| B3 | **Story memory + recap**: spoiler-safe character/faction/timeline memory bounded to your chapter; "previously on" spoken recap; auto-glossary of names feeding pronunciation/cast | StoryCodex (Story Codex), NaturalReader (Recap/ReadAI), Speechify (summaries) | Story-cast roster exists per book; no cross-chapter memory, no recap, no auto-glossary | **Medium-high** — long serials are forgettable by design; recall is the feature readers praise in reviews of the rivals | M–L (extractive on-device version is feasible without an LLM) |
| B4 | **Voice scale, design and expression**: 200–1,000+ voices, describe-a-voice design, one-tap cloning, per-character voices as a headline feature, non-verbal cues (laughs/sighs), 4–4.5× speed | ElevenReader (per-character + custom voices on Ultra), NaturalReader (Voice Design, cloning, multi-reader), Speechify (4.5×, 1,000+), TapListen (200+) | ~15 curated fixed voices across 4 engines; Pocket/ZipVoice cloning engine-ready but **no record/import UI**; cast is experimental (2 engines, unresolved lines → narrator); **3.0× cap**; no emotion/style control beyond Supertonic styles | **Medium-high** — voice choice is the #1 stated reason users pick these apps; ours is good but narrow | M (record/import UI + exposing all upstream voices are the cheap 80%) |
| B5 | **AI podcast mode**: turn a page/chapter into a two-host spoken discussion; summaries/quizzes/chat-with-text | Chrome AI playback (now default), Speechify AI podcasts, NaturalReader Podcast/ReadAI, ElevenReader podcast summaries | None | **Medium** — hot 2026 category shift; but it needs a language model, which fights the on-device/no-account promise; an extractive/cast-based two-voice variant is possible | L + product decision |
| B6 | **Android Auto / CarPlay**: recent-books list in the car, resume from saved sentence, dashboard controls | Readest, TTSReader (Oct 2026 native apps) | MediaSession + headset/lock-screen only; no MediaBrowserService | **Medium** — commuters are a core serial-listening segment; rivals now name it in launch posts | M |
| B7 | **Ingestion breadth**: cloud drives (Drive/Dropbox/OneDrive), OPDS/Calibre, RSS/headlines, YouTube/X, **camera scan of physical books**, scanned-PDF OCR, 10–26 file formats | Speech Central (drives, RSS headlines), TapListen (10 formats, scan & OCR), Moon+/PocketBook/Librera (OPDS, formats), Readwise (RSS/YouTube/X) | EPUB + text-PDF + TXT + web + CBZ/images; manga OCR exists but there is no camera book-scan flow | **Medium** — each source is a niche, together they are "it just opens my stuff" | M–L per source; OPDS/RSS are the cheapest |
| B8 | **Continuity**: cross-device sync of library/position/bookmarks, desktop→mobile handoff, **library backup/restore/export** | Speechify, ElevenReader, TapListen (synced bookmarks), LNReader/Mihon (backup & migration) | Local-only; `allowBackup=false`; no backup/export UI found | **Medium** — phone replacement/loss is when local-only hurts; also blocks tablet+phone households | M–L (account-free WebDAV/file export keeps the promise) |
| B9 | **Everywhere presence**: browser extensions, desktop apps, iOS, multi-tab listen-while-you-browse | Speechify/NaturalReader extensions, @Voice Connector, Chrome tabs | Android-only single-WebView app; prefetch holds the only second WebView | **Medium-low** — acquisition surface more than a feature; the Android app is the product | L (extension is a separate codebase) |
| B10 | **Learning layer**: highlights → flashcards/spaced repetition, quizzes, chat/snapshot Q&A | Readwise (Mastery), NaturalReader (ReadAI quizzes/Q&A/chat), Speechify (quizzes) | Sentence bookmarks only | **Low for fiction** (high for textbooks/study) — do not chase for novels | M |
| B11 | **Immersion pairings**: ebook↔audiobook narration sync, bilingual parallel read, one-word RSVP speed-read view, click-to-read anywhere + translate menu, repeat-sentence ×5 / inter-sentence pauses, alternating dual narrators | Readest (pair, parallel read), TapListen (bilingual), Éist (Read along), NaturalReader (click menu, multi-reader, repeat) | Word highlight + manga translation exist; no pairing, no RSVP view, no click-menu, no repeat/pauses controls | **Low-medium** individually; bilingual matters for translated serials (pairs with B2) | S–M each |
| B12 | **Distribution & catalog**: Play Store presence, iOS app, built-in free catalog (70K classics), recommendations/explore | Éist/StoryCodex/TapListen (both stores), ElevenReader (200K audiobooks) | GitHub APK; Play packet/AAB ready since 1.4.0 but **not yet published**; shortcuts only, no catalog | **Medium** — store presence is table stakes for discovery; catalogs are not our fight | M (publish) / L (iOS) |

### 3.1 Offline, latency and device-performance gate (applies to every feature above)

NovelSpeak's rule for all new work — the proper offline (on-device) processing approach — is:
**a feature ships only if (1) it works fully offline after a one-time, consent-gated download,
(2) it adds no latency to the streaming playback pipeline, and (3) its CPU/RAM/storage/battery
cost is bounded with a low-end fallback.** Grounding in measured 1.8.0 behaviour
([benchmarks 2026-11-03](../benchmarks/2026-11-03-tts-benchmark.md)): generation runs ~12 s of
audio ahead with an 8 s / 4-sentence preroll hiding cold loads; exactly one neural model is
resident at a time (RSS 336–573 MB measured); synthesis threads default to 4 coerced to core
count (8 threads measured hotter *and* slower on the reference phone); every engine falls back
to system TTS / narrator voice. New background work (none exists today — no JobScheduler/
WorkManager usage) must use framework JobScheduler, unmetered-network + idle constraints,
single-flight execution, caps and backoff. Bulk *audio* pre-rendering is rejected outright
(~173 MB/hour WAV, sustained CPU/battery): offline means downloading **text** chapters and
synthesizing at play time, as today.

| Feature | Offline? | Latency / performance verdict |
|---|---|---|
| B1 Series shelf + update checks | Playback yes (cached text); checks are opt-in network, Wi-Fi/idle-gated, last-page-only probes, exponential backoff, ≤8 chapters/batch default with the manga-style pruned cache | Zero playback latency (append at chapter boundary on existing prefetch path); storage-capped. **Ship with constraints.** |
| B2 Multilingual voices + auto language | Yes — one-time 100–140 MB model download behind existing size-consent + SHA-256/signed catalog | Script detection is a per-segment character-class count (negligible); one resident model, ≥3 GB RAM gate, per-series language override for Latin-script ambiguity. **Ship** (Kokoro multi-lang first). |
| B3 Story memory / recap | Extractive version yes — pure Kotlin over already-extracted blocks (≤250k chars/chapter cap exists), top-N names/events, runs once at chapter load off the engine threads | Cost linear in chapter size, no model download. Cloud-LLM recap/chat **rejected/deferred** (GBs, latency, battery, privacy). **Ship extractive v1.** |
| B4 Voice scale / design / cloning / 4× | Exposing bundled voices: free. Clone record/import: yes, reuses existing WavReader cleanup chain, one-time. Describe-a-voice by text prompt: **no** — replaced by offline preset picker (accent/gender → sid/style, pitch/speed params, zero inference) | 4× only after per-engine benchmark + listening test via `tools/tts-benchmark` (cap stays 3.0× until measured). Emotion only from styles already in the Supertonic bundle. **Ship in parts.** |
| B5 AI podcast | Cloud-LLM version **rejected** (breaks offline/no-account). Only possible offline form: cast-based two-voice template over B3 extractive segments, computed pre-play, bounded | **Defer** until B3 exists; never a server dependency. |
| B6 Android Auto | Yes — MediaBrowserService over the existing queue/MediaSession, same on-device synthesis | No added synthesis, no latency. **Ship.** |
| B7 Ingestion breadth | RSS/OPDS: yes after fetch — bounded XML parsing reusing EPUB XXE-hardened patterns, cached. Cloud drives via system SAF picker (as folder import today), no vendor SDKs; streaming-drive APIs rejected. Camera/scan-PDF OCR: ML Kit on-device already ships for manga, page-by-page streaming with the 500-page budget. DOCX feasible (zip+XML); MOBI/AZW3/DJVU parser cost/risk **deferred** | All import-path work is off-playback-thread, capped, cancellable. **Ship per-source.** |
| B8 Sync / backup | Account/cloud sync **rejected**. Offline-first: single versioned local export file (KBs, no network); optional WebDAV to the user's own server later, Wi-Fi-only, opt-in | No playback cost either way. **Ship export; sync defer-optional.** |
| B9 Extensions / desktop / iOS | Each platform would run its own on-device engines; no server needed in principle | Separate codebases; zero effect on Android latency/perf. **Defer** (distribution). |
| B10 Learning layer | Extractive flashcards/Q&A from stored bookmarks: yes, pure Kotlin, trivial cost. LLM chat/ReadAI-style: **deferred** | **Ship cheap version later**; low priority for fiction. |
| B11 Immersion pairings | Bilingual: ML Kit on-device translation (already used for manga), per-block at extraction on background thread, per-language-pair model download-gated. RSVP/click-to-read/repeat/pauses: UI/player settings, zero inference | **Ship incrementally**; translation never blocks sentence generation. |
| B12 Store / catalog | Play publish: zero device cost. Built-in classics pack: optional Wi-Fi-consented download like models, capped. Server recommendations/explore: **rejected** | **Publish; catalog pack optional.** |

## 4. What does **not** threaten the moat (keep refusing these)

- **Meters, hour packs, credit balances, per-chapter coins** — the dominant 1-star complaint theme
  in the October paid review sample; ElevenReader's hours and TapListen's Premium-gated auto-next
  are exactly the friction NovelSpeak can attack ("auto-next is free here").
- **Account-walled cloud libraries** as the only copy — NovelSpeak's local-first stance is a
  feature; B8 should be solved account-free (export/WebDAV), not by copying accounts.
- **Scraper plugin catalogs** (LNReader 300+ plugins, Legado lineage) — legally radioactive after
  Legado's takedown; stay a generic, page-scoped extractor. Source *repointing of the user's own
  followed series* (StoryCodex pattern) is lawful and worth copying; a plugin marketplace is not.
- **Unconsented voice cloning / celebrity packs** — impersonation risk already flagged in October;
  ship record/import-your-own-voice only, labelled as cloned.
- **One-page-at-a-time camera OCR marketed as book scanning** — Speechify's most-attacked promise;
  if B7 camera scan ships, it must do multi-page batches honestly.
- **Anything that needs a server, an account, or a cloud LLM to work at all** — AI podcast/chat/
  recap generation, describe-a-voice design, account sync: offline-gate failures (§3.1), however
  popular they are in rival launch posts. Offline approximations only.

## 5. Recommended build order (next big slices)

Every item below must pass the §3.1 offline/latency/performance gate before work starts; the
gate note is part of each item's definition of done.

1. **B1 Series shelf + update checks** (manga shelf first — already GOALS #1 — then web novels):
   group library entries into series, store last-known chapter, background check + "3 new chapters"
   notification, bulk "download next N chapters offline" on Wi-Fi. Gate: framework JobScheduler
   (unmetered + idle), single-flight, capped batch/storage, text-only downloads (never bulk audio
   pre-render). This is the retention loop every direct competitor now has.
2. **B2 Kokoro multi-lang (+zh, +92 voices) and Supertonic multilingual set** with script-based
   auto language routing — already scoped in [voice-research.md](../voice-research.md); smallest
   effort per unit of catalogue unlocked. Official sherpa-onnx TTS docs list Kitten/Pocket/
   Supertonic/ZipVoice/Piper/MMS families as the available building blocks.
3. **B4 voice record/import UI** for Pocket/ZipVoice clones (README roadmap #1) + expose the full
   upstream voice lists already in the bundles (Kokoro 11, Supertonic 20) instead of 2 curated
   each; then evaluate a measured 4× path per engine before raising the 3.0× cap.
4. **B6 Android Auto** via a MediaBrowserService over the existing MediaSession/queue: recent
   series + resume, no new permissions story.
5. **B7 cheap sources**: RSS/headline import and OPDS browsing into the existing library; camera
   multi-page scan reusing the manga OCR pipeline.
6. **B3 extractive story memory/recap** v1: recurring-name glossary (feeds pronunciation rules and
   cast), per-series "previously on" extractive recap spoken on demand. No LLM required; bounded to
   chapters already read (spoiler-safe by construction).
7. **B8 backup/export** of library+positions+bookmarks as a single versioned file (and WebDAV sync
   later, opt-in, client-side only).
8. **B5 AI podcast — decision required**: only as an on-device, cast-based two-voice mode or not
   at all; do not add a cloud LLM dependency silently.
9. **B12 publish the Play listing** (packet is ready) — cheapest distribution win available.

## 6. Contrarian risks and open questions

- **AI podcast/recap quality**: cloud rivals summarise with LLMs; an extractive offline recap will
  feel cruder. Mitigation: scope B3 to glossary + recap of *names/events*, where extraction is
  strong, and label it honestly.
- **Auto language detection edge cases** (Observed in StoryCodex's own docs): script detection
  cannot separate Latin-alphabet languages and routes Chinese to the Japanese path under Auto —
  NovelSpeak would need a manual override per series, which B1's series settings can carry.
- **Sync is a privacy-shape change**: even account-free sync creates a network destination that
  must be listed in the privacy page and proved off by default.
- **Unknown**: TapListen/StoryCodex/Éist install bases and retention (no public Play buckets read
  this pass); whether the Play listing has been submitted since the 2026-11-07 compliance report;
  real-world intelligibility of 4× on Kokoro/Supertonic (needs a device listening test before any
  cap raise); iOS demand for NovelSpeak specifically.

## Sources (all accessed 2026-12-14)

- TapListen — <https://taplisten.com/> and <https://taplisten.com/web-novel-to-audio> (auto-next, preview, skip phrases, 10 formats, scan & OCR, bilingual, sync).
- StoryCodex — <https://storycodex.app/blog/best-offline-web-novel-reader-apps>, <https://storycodex.app/blog/multilingual-tts-for-translated-web-novels>, <https://storycodex.app/blog/neural-voice-guide> (31 languages, auto-detection caveats, bulk save, repoint/resync, Story Codex memory).
- Éist — <https://eist.app/> and <https://eist.app/pricing> (on-device voices, 70K classics, Read along, Premium scope).
- Readest — <https://readest.com/docs/read-aloud> (Android Auto/CarPlay recent books, custom TTS services, audiobook pairing, offline audio).
- TTSReader — <https://ttsreader.com/mobile/> (Oct 2026 native apps with CarPlay/Android Auto).
- LNReader — <https://www.lnreader.app/> (plugins, batch updates, backup/migration).
- Mihon/TachiyomiSY guides — <https://tachiyomitips.com/how-to-use-tachiyomi/> and <https://tachiyomitips.com/tachiyomisy/> (library updates, tracking to MAL/AniList/Kitsu/MangaUpdates, backups).
- Chrome — <https://support.google.com/chrome/answer/14768725> (25 languages, AI playback default, data-sharing gate, site-coverage limit).
- Speechify — <https://speechify.com/blog/speechify-2026-update-features-products-use-cases/> (400+ voices, 60+ languages, AI podcasts/quizzes, voice typing, cross-device continuity).
- ElevenReader — <https://elevenreader.io/blog/whats-new-in-elevenreader> and <https://elevenreader.io/pricing> (per-character voices, custom voices, 4.0×, offline caps, no export).
- NaturalReader — <https://help.naturalreaders.com/en/articles/8823808-what-features-are-available-in-naturalreader-ai-text-to-speech-personal-version> (Voice Design, cloning, multi-reader, ReadAI podcast/recap/chat/quizzes, STT, click menu).
- Speech Central — <https://speechcentral.net/speech-central-android-help/> (Drive/Dropbox/Box shelf, RSS headlines, headset add-to-shelf, Kokoro pack, BYO keys).
- sherpa-onnx — <https://k2-fsa.github.io/sherpa/onnx/tts/index.html> (Kitten/Pocket/Supertonic/ZipVoice/Piper/MMS model families).
- NovelSpeak ground truth — repo code/manifest audit at 1.8.0, [voice-research.md](../voice-research.md), [../GOALS.md](../GOALS.md), [play-store compliance report](play-store/compliance-report-2026-11-07.md).

*Supersedes the gap list in the October synthesis where features have since shipped; pricing and
review evidence from October remains in the stream documents.*
