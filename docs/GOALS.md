# NovelSpeak goals

**North star:** make NovelSpeak the best on-device read-aloud reader for web chapters, EPUB,
PDF and image-based manga, with no account, no server and no cloud dependency.

## Shipped

- **1.5.0** — image manga reader, continuous feed, OCR box overlays, speech-following page
  turns, and native provider resolvers (MangaDex, Webtoons, Tapas, WeebCentral,
  Comizy/MangaBuddy, Anime-Planet).
- **1.6.0** — local CBZ/ZIP import with natural page order, junk filtering, bounded extraction
  and file-manager entry points.
- **1.7.0** — deep ad-blocker upgrade: accurate request typing, advanced network modifiers,
  `removeparam`, expanded scriptlets/procedural CSS, blocked-request log, element picker and
  custom-filter editor.
- **1.8.0** — manga folder-tree import with nested natural order, junk filtering, bounded
  scanning and persistable SAF access.

All releases are tagged and published with APK, AAB and checksums.

## Next priorities

1. **Manga library shelf** — keep imported chapters, covers and resume position. Folder-tree
   import shipped in 1.8.0; the shelf is the remaining piece.
2. **Series shelf + new-chapter checks** — follow web novels (and manga, once the shelf lands)
   as series: grouped library entries, last-known chapter, background update checks with a
   "new chapters" notice, and bulk offline download of the next chapters. This is the top
   surpass risk from the December 2026 competitor refresh
   ([big-feature-gaps-2026-12.md](competitive-analysis/big-feature-gaps-2026-12.md), B1);
   TapListen, StoryCodex, LNReader and Mihon all ship versions of it.
3. **Panel-aware reading order** — stop ordering unrelated panels in the same row as one
   sentence; keep the current block fallback.
4. **Reading quality** — ultra-short lines and emotional range remain the open TTS quality
   work called out in the README.
5. **Device-test reliability** — reliable physical-device Maestro runs (the vivo driver
   currently hangs on `inputText`/some hierarchy calls). Release automation shipped as
   `tools/release.sh` (check/dry-run/publish, checksum notes, tag, push, gh release) with
   `tools/release-test/run.sh` in the quick gate.

## Working agreement

- No Gradle, Hilt, Robolectric, Espresso or JUnit. Host tests are plain Kotlin harnesses.
- **Offline-first gate for every feature:** works fully offline after a one-time consent-gated
  download; adds no latency to the streaming playback pipeline (generation-ahead/preroll budgets
  unchanged); states its CPU/RAM/storage/battery budget with a low-end fallback (one resident
  neural model, threads coerced to cores, system-TTS/narrator fallbacks). Background work is
  Wi-Fi/idle-gated, single-flight and capped; bulk audio pre-rendering and server/LLM-dependent
  variants are rejected. See §3.1 of
  [big-feature-gaps-2026-12.md](competitive-analysis/big-feature-gaps-2026-12.md).
- One file per commit by default; keep each commit independently reversible.
- While working: `tools/test-changed.sh`; before completion: `tools/test-all.sh --quick`.
- Release only from a clean tree with the full host/browser gate green and the release
  checklist in [RELEASING.md](../RELEASING.md).
- Real manga sites are the device acceptance test; local fixtures are for regressions.
- The weekly improvement loop may implement one small, tested slice at a time. If a decision
  needs the human partner, write it down and stop instead of guessing.
