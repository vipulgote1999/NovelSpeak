# Manga providers

The manga reader has two layers:

1. **Generic extractor** (`app/assets/manga-extract.js`) for image-based chapters. It reads
   rendered `<img>`/`<picture>` elements, lazy `data-*` attributes, `srcset`, CSS backgrounds,
   preload links and serialized framework payloads. It keeps the longest numbered page run, or
   falls back to the largest repeated viewer stack in DOM order, and rejects logos, avatars,
   thumbnails, covers and recommendation cards.
2. **Native resolvers** for providers whose reader is easier to read from an API or from the
   server response than from a rendered WebView.

## Verified providers

| Provider | Accepted chapter URLs | Pages | How it runs |
|---|---|---|---|
| **MangaDex** | `/chapter/<uuid>` and `/chapter/<uuid>/<page>` | 52 | `MangaDexResolver` calls `/chapter/{id}` + `/at-home/server/{id}` |
| **Webtoons** | `/<lang>/<genre>/<series>/<episode>/viewer?title_no=…&episode_no=…` | 8 | `MangaHtmlResolver` fetches the desktop viewer HTML and reads `img._images[data-url]` |
| **Tapas** | `/episode/<id>` | 19 | `MangaHtmlResolver` fetches the episode HTML and reads `img.content__img[data-src]` |
| **WeebCentral** | `/chapters/<id>` | 18 | `MangaHtmlResolver` fetches `/chapters/<id>/images` and reads the `#chapter-images` stack; generic extraction remains the fallback |
| **Comizy / MangaBuddy** | `/<series>/chapter-<n>` | 20 | `MangaHtmlResolver` reads the serialized `pages` array in the chapter HTML; MangaBuddy URLs redirect to Comizy |
| **Anime-Planet** | `/manga/<series>/chapters/<n>` | 1–3 | Loads the chapter in the WebView, then `saveWebArchive` captures the hosted-chapter image bytes; the Cloudflare “Verify you are human” check must be completed once |
| **Generic image sites** | any chapter URL | varies | Browser extractor (verified with a 57-page One Piece chapter) |

Provider detection is host- and path-based, not a substring match. It accepts a trailing slash,
query string or fragment on the provider URLs above, normalizes the scheme and host case, and
ignores lookalike domains such as `notmangadex.org` or a redirect URL that merely mentions a
provider in its query string.

The provider URLs are opened directly from the address bar: MangaDex, Webtoons, Tapas,
WeebCentral and Comizy resolve without rendering their reader page in the WebView. This is
deliberate — Tapas' mobile page and Webtoons' mobile redirect can crash or block a WebView
renderer on some devices, while their server responses are small and complete. WeebCentral only
renders its first page until JavaScript runs, and Comizy's mobile page is a client-rendered
React shell. Other sites still use the WebView and the **Manga** button.

Anime-Planet is a special case: its chapter page and image CDN sit behind Cloudflare, so a plain
HTTP download is rejected even after the page has passed verification. Open the chapter in the
browser, complete Cloudflare's “Verify you are human” check once, then tap **Manga**. The app
saves the verified page as MHTML and uses the image bytes embedded in that snapshot, so OCR and
playback run on local files rather than blocked CDN requests.

## Local archives

CBZ and ZIP chapters can be opened from the manga reader's **Open** action or from a file
manager. The importer ignores macOS resource forks, hidden files and non-image entries, sorts
pages naturally (`page2` before `page10`), and copies images into a pruned cache under
per-entry and total byte limits.

**Folder** walks an `ACTION_OPEN_DOCUMENT_TREE` selection with child-document queries, keeps
the same natural order across nested directories, and ignores hidden/macOS/non-image entries.
It is capped at 500 pages and 5,000 scanned entries; the reader keeps persistable read access
to the chosen tree.

## Regressions

- `tools/manga-extract-test/` — headless Chromium fixtures for:
  - consecutive numbered pages from a serialized payload;
  - Webtoons-style `_images[data-url]` pages with placeholder `src` and declared dimensions;
  - Tapas-style `content__img[data-src]` pages across unique CDN directories;
  - extensionless CDN URLs in a strong viewer container with `data-lazy-src`;
  - a reader image beside a chapter-slider carousel, where only the reader image is a page.
- `tools/manga-provider-test/` — provider URL detection (including trailing-slash, scheme-less,
  uppercase-host, lookalike-host and Anime-Planet cases), MangaDex page-URL building, and
  Webtoons/Tapas/WeebCentral/Comizy HTML parsing and title cleanup.
- `tools/manga-text-test/` — reading order, hyphenation, non-speech filtering and chunk size.

## Not supported / known limits

These were checked and are not currently reliable:

- **MangaFire** — the reader uses a signed `vrf` token and a JavaScript decryptor for the page
  list; the DOM only exposes the first few swiper slides.
- **Comick** — `comick.io` redirects to `comick.dev`, which is still behind a Cloudflare
  challenge (403 in the test network).
- **Asura Scans** — chapter URLs now redirect to the site home page; the server response has no
  chapter page list to parse.
- **MANGA Plus** — official viewer uses protected/encrypted delivery rather than plain page
  images.
- **MangaHere** — current chapter paths returned 404 in the test network.
- **Bato.to** — the site displays a copyright-closure page.
- Sites that render pages into a canvas, use cross-origin `blob:` images, or require a solved
  challenge before showing the page list.

If a provider serves plain page HTML, the generic extractor is likely to work without a new
adapter. Add a fixture to `tools/manga-extract-test/` first, then a native resolver only if the
reader page is too hostile for a WebView.
