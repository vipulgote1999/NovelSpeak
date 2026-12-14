package app.novelspeak

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.PowerManager
import android.text.Editable
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Space
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import app.novelspeak.adblock.UrlTools
import android.os.SystemClock
import app.novelspeak.cast.CastBlock
import app.novelspeak.cast.CastChunker
import app.novelspeak.cast.CastCoordinator
import app.novelspeak.cast.CastIds
import app.novelspeak.cast.CastMember
import app.novelspeak.cast.LineFix
import app.novelspeak.library.BookmarkStore
import app.novelspeak.library.ImportedBook
import app.novelspeak.library.ImportedBookStore
import app.novelspeak.library.LibraryStore
import app.novelspeak.library.PrefsLibraryStorage
import app.novelspeak.library.ReadingStats
import kotlin.math.min
import app.novelspeak.manga.MangaArchive
import app.novelspeak.manga.MangaDexResolver
import app.novelspeak.manga.MangaHtmlResolver
import app.novelspeak.manga.MangaProvider
/**
 * WebView browser + reader UI.
 *
 * The page itself is untouched; we inject the extractor after load, then drive TTS from the
 * extracted sentences. Reader mode is a presentation-only overlay that strips site chrome,
 * ads and challenge dialogs so the same page reads like a book.
 */
class MainActivity : Activity(), Reader.Listener, AdBlocker.Listener {

    private lateinit var web: WebView
    private lateinit var topBar: LinearLayout
    private lateinit var navCluster: LinearLayout
    private lateinit var addressBox: FrameLayout
    private lateinit var urlDisplayRow: LinearLayout
    private lateinit var urlDisplay: TextView
    private lateinit var urlBar: EditText
    private lateinit var addressClear: FrameLayout
    private lateinit var cancelEdit: TextView
    private lateinit var overflowButton: FrameLayout
    private lateinit var reloadButton: FrameLayout
    private lateinit var reloadGlyph: GlyphView
    private lateinit var siteGlyph: GlyphView
    private lateinit var progressBar: ProgressBar
    private lateinit var suggestionsPopup: PopupWindow
    private lateinit var suggestionsPanel: LinearLayout
    private lateinit var notificationHint: TextView
    private lateinit var chapterTitleView: TextView
    private lateinit var adblockView: FrameLayout
    private lateinit var adblockGlyph: GlyphView
    private lateinit var statusView: TextView
    private lateinit var progressView: TextView
    private lateinit var speedView: TextView
    private lateinit var engineChip: TextView
    private lateinit var voiceView: TextView
    private lateinit var speakerView: TextView
    private lateinit var castButton: TextView
    private var storyBlocks: List<Reader.Block> = emptyList()

    /** Previous web chapter for the auto-mode recap; cleared on imported/shared opens. */
    private var previousChapterBlocks: List<Reader.Block> = emptyList()
    private var previousChapterTitle: String = ""
    private var lastUnresolved = 0
    private val castCoordinator by lazy {
        CastCoordinator(NovelSpeakApp.instance.castStore)
    }
    private lateinit var voicePreview: VoicePreview
    private lateinit var dotView: View
    private lateinit var seekBar: SeekBar
    private lateinit var playButton: FrameLayout
    private lateinit var playGlyph: GlyphView
    private lateinit var readerBtn: FrameLayout
    private lateinit var readerGlyph: GlyphView
    private lateinit var backButton: FrameLayout
    private lateinit var forwardButton: FrameLayout

    private var appendNext = false
    private var seeking = false
    private var sentenceTotal = 0
    private var lastExtractedUrl: String? = null
    private var lastExtractedBlocks = -1
    private var extractionInFlight = false
    private var autoAdvance = false
    private var autoAdvanceCount = 0
    private var autoAppendStart = -1
    // Explicit Read restart: survives an extraction that is already in flight or a block page.
    private var restartRequested = false
    private var manualRestart = false
    private var restartAfterLoad = false
    private var nextRetryPending = false
    private var autoPlayRunnable: Runnable? = null
    private val uiHandler = Handler(Looper.getMainLooper())

    private lateinit var contentRow: LinearLayout
    private lateinit var playerCard: LinearLayout
    private lateinit var miniPlayer: LinearLayout
    private lateinit var miniStatus: TextView
    private lateinit var miniMeta: TextView
    private lateinit var miniPlayButton: FrameLayout
    private lateinit var miniPlayGlyph: GlyphView
    private lateinit var miniProgress: ProgressBar
    private lateinit var sleepButton: FrameLayout
    private lateinit var sleepGlyph: GlyphView
    private var playerCollapsed = false
    private lateinit var readChapterButton: TextView
    private lateinit var nextChapterButton: TextView
    private lateinit var pageHolder: FrameLayout
    private lateinit var homeView: ScrollView
    private lateinit var homeColumn: LinearLayout
    private lateinit var homeContinue: LinearLayout
    private lateinit var homeStats: LinearLayout
    private lateinit var homeMenuButton: FrameLayout
    private lateinit var importMenuButton: FrameLayout
    private var homeVisible = false
    private var shieldBlocked = 0
    private var shieldHidden = 0

    private data class HomeShortcut(
        val label: String,
        val monogram: String,
        val url: String,
        val iconAsset: String,
        val opensLibrary: Boolean = false,
        val opensManga: Boolean = false
    )

    private data class HomeResume(
        val title: String,
        val meta: String,
        val url: String?,
        val importId: String?,
        val position: Int,
        val updatedAt: Long,
        val percent: Int = 0
    )

    private val homeShortcuts = listOf(
        HomeShortcut("Royal Road", "RR", "https://www.royalroad.com/", "royalroad"),
        HomeShortcut("Scribble Hub", "SH", "https://www.scribblehub.com/", "scribblehub"),
        HomeShortcut("WebNovel", "WN", "https://www.webnovel.com/", "webnovel"),
        HomeShortcut("Wattpad", "WP", "https://www.wattpad.com/", "wattpad"),
        HomeShortcut("Gutenberg", "PG", "https://www.gutenberg.org/", "gutenberg"),
        HomeShortcut("Wikipedia", "WI", "https://en.m.wikipedia.org/", "wikipedia"),
        HomeShortcut("Library", "L", "", "library", opensLibrary = true),
        HomeShortcut("Manga", "M", "", "manga", opensManga = true)
    )

    private val homeIconCache = HashMap<String, Bitmap?>()

    /** Bundled shortcut icon (no runtime network); falls back to the monogram. */
    private fun loadHomeIcon(name: String): Bitmap? {
        if (homeIconCache.containsKey(name)) return homeIconCache[name]
        val bitmap = try {
            assets.open("home-icons/" + name + ".png").use { BitmapFactory.decodeStream(it) }
        } catch (t: Throwable) {
            null
        }
        homeIconCache[name] = bitmap
        return bitmap
    }
    private lateinit var library: LibraryStore
    private lateinit var bookmarks: BookmarkStore
    private lateinit var readingStats: ReadingStats
    private val readingTick = ReadingTick()
    private lateinit var wallBanner: TextView
    private lateinit var sleepTimerView: TextView
    private lateinit var importPage: LinearLayout
    private lateinit var importedBooks: ImportedBookStore
    private var currentImportId: String? = null
    private var lastImportedCursor = -1
    private var lastImportedAt = 0L
    private var pendingResumeIndex = -1

    /** True when Android Auto asked to start playback as soon as extraction finishes. */
    private var autoPlayAfterExtract = false
    private var sleepTimerEndsAt = 0L
    private var sleepTimerChapter = false
    private var lastPersistedCursor = -1
    private var lastPersistAt = 0L

    // Chapter prefetch: extract the next chapter in a hidden WebView while the current one
    // plays, then append it instantly so the sentence queue never waits on a page load.
    private var prefetchLink = ""
    private var prefetching = false
    private var prefetchedUrl: String? = null
    private var prefetchedFromUrl: String? = null
    private var prefetchedTitle = ""
    private var prefetchedBlocks: List<Reader.Block>? = null
    private var hiddenWeb: WebView? = null
    private var suppressNextExtract = false

    /** Releases a stuck drag flag if a gesture ends without onStopTrackingTouch. */
    private val seekingTimeout = Runnable {
        seeking = false
        onReaderState(reader.state())
    }
    private var editingUrl = false
    private var pageLoading = false
    private var mainFrameLoadFailed = false
    private var pageFailureMessage: String? = null
    private var lastDisplayedUrl = ""
    // True while the dedicated manga reader owns the shared Reader queue. Browser highlight
    // calls must not be sent to the page for manga block indices.
    private var mangaReadingActive = false
    // Guards against a second tap while the page is still being scrolled and collected.
    private var mangaExtractionRunning = false
    private var mangaSourceUrl: String? = null

    private val reader: Reader get() = NovelSpeakApp.instance.reader

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Initialize before the first WebView navigation so document-start scriptlets and
        // extraction can see prefs/loading state instead of racing app startup.
        AdBlocker.init(applicationContext)
        applyWindowTheme()
        voicePreview = VoicePreview(this, NovelSpeakApp.instance.prefs)
        buildUi()
        configureWebView()
        reader.addListener(this)
        AdBlocker.addListener(this)
        val storage = PrefsLibraryStorage(this)
        library = LibraryStore(storage)
        readingStats = ReadingStats(storage)
        bookmarks = BookmarkStore(storage)
        importedBooks = ImportedBookStore(this)
        onReaderState(reader.state())
        handleShareIntent(intent)
    }

    private fun applyWindowTheme() {
        window.statusBarColor = Palette.BG
        window.navigationBarColor = Palette.BG
        window.setBackgroundDrawable(ColorDrawable(Palette.BG))
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = 0
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Palette.BG)
        }

        // ---- top browser bar ----
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(4))
            setBackgroundColor(Palette.BG)
        }
        navCluster = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        backButton = iconButton(Glyph.BACK, "Back", Design.TOUCH_DP) { navigateBack() }
        forwardButton = iconButton(Glyph.FORWARD, "Forward", Design.TOUCH_DP) { navigateForward() }
        // Phones trade the forward arrow for a readable address; Forward stays in the menu.
        if (resources.configuration.screenWidthDp < 600) forwardButton.visibility = View.GONE
        reloadButton = iconButton(Glyph.RELOAD, "Reload", Design.TOUCH_DP) {
            if (pageLoading) stopLoading() else web.reload()
        }
        reloadGlyph = reloadButton.getChildAt(0) as GlyphView
        navCluster.addView(backButton)
        navCluster.addView(forwardButton)
        navCluster.addView(reloadButton)
        topBar.addView(navCluster)

        addressBox = FrameLayout(this).apply {
            background = rounded(Palette.SURFACE_HIGH, 23)
            minimumHeight = dp(46)
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            ).apply {
                marginStart = dp(2)
                marginEnd = dp(6)
            }
            isClickable = true
            isFocusable = false
            isFocusableInTouchMode = false
            contentDescription = "Address bar"
            setOnClickListener { enterEditMode() }
        }
        urlDisplayRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(4), 0)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            isClickable = true
            isFocusable = false
            isFocusableInTouchMode = false
            contentDescription = "Edit address"
            setOnClickListener { enterEditMode() }
            setOnLongClickListener { showSiteDialog(); true }
        }
        siteGlyph = GlyphView(this, Glyph.LOCK, Palette.ACCENT)
        urlDisplayRow.addView(
            siteGlyph,
            LinearLayout.LayoutParams(dp(15), dp(15)).apply { marginEnd = dp(8) }
        )
        urlDisplay = TextView(this).apply {
            text = "Search or enter address"
            textSize = 13.5f
            setTextColor(Palette.TEXT)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        urlDisplayRow.addView(urlDisplay)

        // Reader and ad-block controls live inside the address pill. This removes the second
        // chrome row entirely; both actions stay one tap away and keep 44 dp targets.
        readerBtn = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(Design.DENSE_TOUCH_DP), dp(Design.DENSE_TOUCH_DP))
                .apply { marginStart = dp(2) }
            background = ripple(Palette.SURFACE_HIGH, 22, oval = true)
            contentDescription = "Turn reader mode on"
            isClickable = true
            isFocusable = true
            setOnClickListener { toggleReader() }
        }
        readerGlyph = GlyphView(this, Glyph.BOOK, Palette.TEXT)
        readerBtn.addView(
            readerGlyph,
            FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER)
        )
        readerGlyph.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        urlDisplayRow.addView(readerBtn)

        adblockView = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(Design.DENSE_TOUCH_DP), dp(Design.DENSE_TOUCH_DP))
                .apply { marginStart = dp(2) }
            background = ripple(Palette.SURFACE_HIGH, 22, oval = true)
            contentDescription = "Ad blocking and site settings"
            isClickable = true
            isFocusable = true
            setOnClickListener { showSiteDialog() }
        }
        adblockGlyph = GlyphView(this, Glyph.SHIELD, Palette.MUTED)
        adblockView.addView(
            adblockGlyph,
            FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER)
        )
        adblockGlyph.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        urlDisplayRow.addView(adblockView)

        addressBox.addView(urlDisplayRow)

        urlBar = EditText(this).apply {
            inputType = InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_GO
            setSingleLine(true)
            hint = "Search or type URL"
            textSize = 14.5f
            setTextColor(Palette.TEXT)
            setHintTextColor(Palette.MUTED)
            background = null
            includeFontPadding = false
            gravity = Gravity.CENTER_VERTICAL
            minHeight = 0
            setSelectAllOnFocus(true)
            setPadding(dp(12), 0, dp(38), 0)
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO ||
                    actionId == EditorInfo.IME_ACTION_DONE
                ) {
                    loadFromBar()
                    true
                } else {
                    false
                }
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(
                    s: CharSequence?,
                    start: Int,
                    count: Int,
                    after: Int
                ) {}

                override fun onTextChanged(
                    s: CharSequence?,
                    start: Int,
                    before: Int,
                    count: Int
                ) {}

                override fun afterTextChanged(s: Editable?) {
                    if (!editingUrl) return
                    addressClear.visibility =
                        if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
                    showSuggestions(s?.toString() ?: "")
                }
            })
        }
        addressBox.addView(urlBar)

        addressClear = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                dp(30),
                dp(30),
                Gravity.END or Gravity.CENTER_VERTICAL
            ).apply { marginEnd = dp(5) }
            background = ripple(Palette.SURFACE, 15, oval = true)
            contentDescription = "Clear address"
            isClickable = true
            isFocusable = true
            visibility = View.GONE
            setOnClickListener {
                urlBar.setText("")
                urlBar.requestFocus()
                showSuggestions("")
            }
        }
        addressClear.addView(
            GlyphView(this, Glyph.CLOSE, Palette.MUTED),
            FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER)
        )
        addressBox.addView(addressClear)
        topBar.addView(addressBox)

        cancelEdit = TextView(this).apply {
            text = "Cancel"
            textSize = 13f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Palette.ACCENT)
            gravity = Gravity.CENTER
            setPadding(dp(10), 0, dp(10), 0)
            minHeight = dp(42)
            isClickable = true
            isFocusable = true
            contentDescription = "Cancel address editing"
            visibility = View.GONE
            setOnClickListener { exitEditMode() }
        }
        topBar.addView(cancelEdit)

        overflowButton = iconButton(Glyph.MORE, "More options", Design.TOUCH_DP) {
            showOverflowMenu()
        }
        topBar.addView(overflowButton)
        root.addView(topBar)

        progressBar = ProgressBar(
            this,
            null,
            android.R.attr.progressBarStyleHorizontal
        ).apply {
            max = 100
            progress = 0
            isIndeterminate = false
            progressTintList = ColorStateList.valueOf(Palette.ACCENT)
            progressBackgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(2)
            )
            visibility = View.GONE
        }
        root.addView(progressBar)

        suggestionsPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(Palette.SURFACE, 16)
            setPadding(dp(6), dp(6), dp(6), dp(6))
            elevation = dp(8).toFloat()
        }
        suggestionsPopup = PopupWindow(
            suggestionsPanel,
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            false
        ).apply {
            isOutsideTouchable = true
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            elevation = dp(8).toFloat()
            setOnDismissListener { suggestionsPanel.removeAllViews() }
        }

        wallBanner = TextView(this).apply {
            textSize = 12f
            setTextColor(Palette.BG)
            background = rounded(Palette.AMBER, 10)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener { showSiteDialog() }
            visibility = View.GONE
        }
        root.addView(
            wallBanner,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(10), dp(2), dp(10), dp(4)) }
        )

        // ---- page ----
        web = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
            setBackgroundColor(Palette.BG)
        }
        web.setOnTouchListener { _, _ ->
            if (editingUrl) exitEditMode()
            false
        }

        // ---- now-playing card ----
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedStroke(Palette.SURFACE, 18, Palette.BORDER, 1)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            elevation = dp(8).toFloat()
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(dp(8), dp(4), dp(8), dp(8))
            }
        }

        // The chapter title belongs to the reading surface, not a second chrome row.
        chapterTitleView = TextView(this).apply {
            textSize = 11.5f
            setTextColor(Palette.MUTED)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(2), 0, 0, dp(2))
            visibility = View.GONE
        }
        card.addView(chapterTitleView)

        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        dotView = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(8) }
            background = oval(Palette.MUTED)
        }
        statusRow.addView(dotView)
        statusView = TextView(this).apply {
            text = "Open a chapter, then tap Read"
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Palette.TEXT)
            maxLines = if (resources.configuration.fontScale >= 1.5f) 2 else 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        statusRow.addView(statusView)
        engineChip = TextView(this).apply {
            text = "idle"
            textSize = 10f
            setTextColor(Palette.MUTED)
            background = rounded(Palette.SURFACE_HIGH, 8)
            setPadding(dp(8), dp(3), dp(8), dp(3))
            visibility = View.GONE
        }
        statusRow.addView(engineChip)
        val collapse = TextView(this).apply {
            text = "▾"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(Palette.MUTED)
            background = ripple(Palette.SURFACE_HIGH, 24, oval = true)
            layoutParams = LinearLayout.LayoutParams(dp(Design.TOUCH_DP), dp(Design.TOUCH_DP))
                .apply { marginStart = dp(6) }
            contentDescription = "Collapse player"
            isClickable = true
            isFocusable = true
            setOnClickListener { setPlayerCollapsed(true) }
        }
        statusRow.addView(collapse)
        card.addView(statusRow)

        voiceView = TextView(this).apply {
            text = ""
            textSize = 12f
            setTextColor(Palette.MUTED)
            setPadding(dp(2), 0, 0, 0)
            minHeight = dp(Design.DENSE_TOUCH_DP)
            gravity = Gravity.CENTER_VERTICAL
            maxLines = if (resources.configuration.fontScale >= 1.5f) 2 else 1
            ellipsize = TextUtils.TruncateAt.END
            contentDescription = "Current voice"
            visibility = View.GONE
            isClickable = true
            isFocusable = true
            setOnClickListener {
                startActivity(
                    Intent(this@MainActivity, SettingsActivity::class.java)
                        .putExtra(SettingsActivity.EXTRA_PAGE, SettingsActivity.PAGE_VOICES)
                )
            }
        }
        card.addView(voiceView)

        speakerView = TextView(this).apply {
            text = ""
            textSize = 12f
            setTextColor(Palette.ACCENT)
            setPadding(dp(2), 0, 0, 0)
            maxLines = if (resources.configuration.fontScale >= 1.5f) 2 else 1
            ellipsize = TextUtils.TruncateAt.END
            visibility = View.GONE
            contentDescription = "Current speaker"
        }
        card.addView(speakerView)

        val progressRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        seekBar = SeekBar(this).apply {
            max = 0
            splitTrack = false
            progressTintList = ColorStateList.valueOf(Palette.ACCENT)
            thumbTintList = ColorStateList.valueOf(Palette.ACCENT)
            progressBackgroundTintList = ColorStateList.valueOf(Palette.BORDER)
            layoutParams = LinearLayout.LayoutParams(0, dp(28), 1f)
            setPadding(dp(6), 0, dp(6), 0)
            contentDescription = "Sentence progress"
        }
        progressView = TextView(this).apply {
            text = "0 / 0"
            textSize = 11f
            setTextColor(Palette.MUTED)
            gravity = Gravity.END
            minWidth = dp(62)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        progressRow.addView(seekBar)
        progressRow.addView(progressView)
        card.addView(progressRow)

        notificationHint = TextView(this).apply {
            textSize = 11f
            setTextColor(Palette.AMBER)
            setPadding(dp(4), dp(4), dp(4), 0)
            maxLines = 2
            isClickable = true
            isFocusable = true
            visibility = View.GONE
            setOnClickListener {
                if (!AppPermissions.notificationsGranted(this@MainActivity)) {
                    AppPermissions.openNotificationSettings(this@MainActivity)
                } else {
                    AppPermissions.openPlaybackChannelSettings(this@MainActivity)
                }
            }
        }
        card.addView(notificationHint)

        sleepTimerView = TextView(this).apply {
            textSize = 11f
            setTextColor(Palette.ACCENT)
            setPadding(dp(4), dp(2), dp(4), 0)
            visibility = View.GONE
            contentDescription = "Sleep timer"
        }
        card.addView(sleepTimerView)

        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, 0)
        }
        readChapterButton = textButton("Read", primary = false, widthDp = 0, heightDp = Design.DENSE_TOUCH_DP) {
            restartReading()
        }
        readChapterButton.contentDescription = "Read chapter"
        actionsRow.addView(readChapterButton)
        nextChapterButton = textButton("Next ch", primary = false, widthDp = 0, heightDp = Design.DENSE_TOUCH_DP) {
            loadNextChapter()
        }
        nextChapterButton.contentDescription = "Next chapter"
        actionsRow.addView(nextChapterButton)
        castButton = textButton("Cast", primary = false, widthDp = 0, heightDp = Design.DENSE_TOUCH_DP) {
            toggleStoryCast()
        }.apply {
            textSize = 11f
            contentDescription = "Story cast"
            setOnLongClickListener {
                showCastDialog()
                true
            }
        }
        // At 1.5x+/narrow widths Read and Next alone fill the row; Cast moves beside speed.
        val stackActions = PlayerChrome.stackActionRow(
            resources.configuration.screenWidthDp,
            resources.configuration.fontScale
        )
        if (!stackActions) actionsRow.addView(castButton)
        val mangaButton = textButton("Manga", primary = false, widthDp = 0, heightDp = Design.DENSE_TOUCH_DP) {
            readMangaChapter()
        }.apply {
            textSize = 11f
            contentDescription = "Read manga on this page"
        }
        actionsRow.addView(mangaButton)
        val speedGroup = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(iconButton(Glyph.MINUS, "Slower", 40) { bumpSpeed(-0.05f) })
            speedView = TextView(this@MainActivity).apply {
                text = "1.00×"
                textSize = 14f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(Palette.TEXT)
                gravity = Gravity.CENTER
                minWidth = dp(54)
            }
            addView(speedView)
            addView(iconButton(Glyph.PLUS, "Faster", 40) { bumpSpeed(0.05f) })
        }
        if (PlayerChrome.stackSpeedRow(
                resources.configuration.screenWidthDp,
                resources.configuration.fontScale
            )
        ) {
            // At 1.3x/2x or on a 320 dp phone the labels and speed chip cannot share one row
            // without clipping the "+" control. Keep the reading actions and move speed below.
            actionsRow.addView(Space(this), LinearLayout.LayoutParams(0, 1, 1f))
            card.addView(actionsRow)
            card.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(2), 0, 0)
                if (stackActions) addView(castButton)
                addView(Space(this@MainActivity), LinearLayout.LayoutParams(0, 1, 1f))
                addView(speedGroup)
            })
        } else {
            actionsRow.addView(Space(this), LinearLayout.LayoutParams(0, 1, 1f))
            actionsRow.addView(speedGroup)
            card.addView(actionsRow)
        }

        val transportRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, 0)
        }
        fun previous() {
            cancelAutoAdvance()
            reader.prevSentence()
        }
        fun next() {
            cancelAutoAdvance()
            reader.nextSentence()
        }
        fun stop() {
            cancelAutoAdvance()
            reader.stop()
        }
        if (resources.configuration.screenWidthDp < 360) {
            // A 320 dp phone cannot fit two equal side columns around Play. Keep one compact
            // strip so the sleep timer is not clipped off the card; all targets still meet the
            // dense minimum and Play keeps the 56 dp primary size.
            val targets = PlayerChrome.compactTransportTargets()
            transportRow.addView(iconButton(Glyph.PREV, "Previous sentence", targets.previousDp) {
                previous()
            })
            playButton = iconButton(
                Glyph.PLAY, "Play", targets.playDp, Palette.ACCENT, Palette.BG, oval = true
            ) { togglePlayback() }
            playGlyph = playButton.getChildAt(0) as GlyphView
            transportRow.addView(playButton)
            transportRow.addView(iconButton(Glyph.NEXT, "Next sentence", targets.nextDp) {
                next()
            })
            transportRow.addView(iconButton(Glyph.STOP, "Stop", targets.stopDp) { stop() })
            sleepButton = iconButton(Glyph.MOON, "Sleep timer", targets.sleepDp) {
                showSleepTimerDialog()
            }
            sleepGlyph = sleepButton.getChildAt(0) as GlyphView
            transportRow.addView(sleepButton)
        } else {
            // Equal side columns keep the 56 dp Play button exactly on the card's centre line,
            // even though the right cluster has two more controls than the left.
            val leftTransport = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            leftTransport.addView(iconButton(Glyph.PREV, "Previous sentence", Design.TOUCH_DP) {
                previous()
            })
            transportRow.addView(leftTransport)
            playButton = iconButton(
                Glyph.PLAY, "Play", Design.PRIMARY_TOUCH_DP, Palette.ACCENT, Palette.BG, oval = true
            ) {
                togglePlayback()
            }
            playGlyph = playButton.getChildAt(0) as GlyphView
            transportRow.addView(playButton)
            val rightTransport = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            rightTransport.addView(iconButton(Glyph.NEXT, "Next sentence", Design.TOUCH_DP) {
                next()
            })
            rightTransport.addView(iconButton(Glyph.STOP, "Stop", Design.DENSE_TOUCH_DP) {
                stop()
            })
            // Sleep timer belongs next to transport, not three taps deep in the overflow.
            sleepButton = iconButton(Glyph.MOON, "Sleep timer", Design.DENSE_TOUCH_DP) {
                showSleepTimerDialog()
            }
            sleepGlyph = sleepButton.getChildAt(0) as GlyphView
            rightTransport.addView(sleepButton)
            transportRow.addView(rightTransport)
        }
        card.addView(transportRow)
        playerCard = card

        // Phone: browser above, player card below. Tablet/landscape: card beside the page.
        // The page slot holds the WebView plus the home tab overlay.
        pageHolder = FrameLayout(this)
        pageHolder.addView(
            web,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        homeView = buildHomeView()
        pageHolder.addView(
            homeView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        importPage = buildImportPage()
        pageHolder.addView(
            importPage,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        contentRow = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        contentRow.addView(
            pageHolder,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        )
        contentRow.addView(card, card.layoutParams)
        root.addView(
            contentRow,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )
        miniPlayer = buildMiniPlayer()
        root.addView(
            miniPlayer,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(8), 0, dp(8), dp(6)) }
        )
        applyAdaptiveLayout()

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && sentenceTotal > 0) {
                    progressView.text = "${progress + 1} / $sentenceTotal"
                    seekBar.contentDescription = "Sentence ${progress + 1} of $sentenceTotal"
                }
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {
                seeking = true
                // A gesture can be interrupted (system navigation, auto chapter advance,
                // notification shade) without onStopTrackingTouch. Do not let the thumb
                // freeze forever.
                uiHandler.removeCallbacks(seekingTimeout)
                uiHandler.postDelayed(seekingTimeout, 4000)
            }

            override fun onStopTrackingTouch(sb: SeekBar?) {
                uiHandler.removeCallbacks(seekingTimeout)
                seeking = false
                cancelAutoAdvance()
                if (sentenceTotal > 0) reader.seek(sb?.progress ?: 0)
            }
        })

        setContentView(root)
        applyInsets(root)
        updateReaderButton()
        updateNotificationHint()
    }

    // ---- Home / new tab -----------------------------------------------------

    /** A 3 dp progress track with an accent fill; zero and 100 render correctly. */
    private fun progressTrack(percent: Int): LinearLayout {
        val p = percent.coerceIn(0, 100)
        val track = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = rounded(Palette.SURFACE_HIGH, 2)
        }
        if (p > 0) {
            track.addView(View(this).apply { background = rounded(Palette.ACCENT, 2) },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, p.toFloat()))
        }
        if (p < 100) {
            track.addView(View(this),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, (100 - p).toFloat()))
        }
        return track
    }

    /**
     * 56 dp collapsed player. It keeps status, transport and sentence progress while returning
     * the rest of the card's height to the page. Tapping the text or the chevron expands.
     */
    private fun buildMiniPlayer(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedStroke(Palette.SURFACE, 16, Palette.BORDER, 1)
            setPadding(dp(12), dp(8), dp(8), dp(8))
            visibility = View.GONE
            isClickable = true
            isFocusable = true
            contentDescription = "Mini player"
            setOnClickListener { setPlayerCollapsed(false) }
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        miniStatus = TextView(this).apply {
            text = "Open a chapter, then tap Read"
            textSize = 13f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Palette.TEXT)
            maxLines = if (resources.configuration.fontScale >= 1.5f) 2 else 1
            ellipsize = TextUtils.TruncateAt.END
        }
        texts.addView(miniStatus)
        miniMeta = TextView(this).apply {
            text = ""
            textSize = 11f
            setTextColor(Palette.MUTED)
            maxLines = if (resources.configuration.fontScale >= 1.5f) 2 else 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(1), 0, 0)
        }
        texts.addView(miniMeta)
        row.addView(texts)

        miniPlayButton = iconButton(
            Glyph.PLAY, "Play", 48, Palette.ACCENT, Palette.BG, oval = true
        ) { togglePlayback() }
        miniPlayGlyph = miniPlayButton.getChildAt(0) as GlyphView
        row.addView(miniPlayButton)

        val expand = TextView(this).apply {
            text = "▴"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(Palette.MUTED)
            background = ripple(Palette.SURFACE_HIGH, 20, oval = true)
            layoutParams = LinearLayout.LayoutParams(dp(Design.DENSE_TOUCH_DP), dp(Design.DENSE_TOUCH_DP))
                .apply { marginStart = dp(4) }
            contentDescription = "Expand player"
            isClickable = true
            isFocusable = true
            setOnClickListener { setPlayerCollapsed(false) }
        }
        row.addView(expand)
        bar.addView(row)

        miniProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            isIndeterminate = false
            progressTintList = ColorStateList.valueOf(Palette.ACCENT)
            progressBackgroundTintList = ColorStateList.valueOf(Palette.BORDER)
            minimumHeight = dp(3)
            setPadding(0, 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3)
            ).apply { topMargin = dp(6) }
        }
        bar.addView(miniProgress)
        return bar
    }

    private fun buildHomeView(): ScrollView {
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            visibility = View.GONE
            contentDescription = "NovelSpeak home"
            setBackgroundColor(Palette.BG)
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(Design.SPACE_XL), 0, dp(Design.SPACE_XL))
        }
        homeColumn = col

        // Wordmark: quiet serif display with one warm rule. Deliberately not a browser clone.
        // Home owns its header, so the empty browser chrome row is not shown at all.
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(this).apply {
            text = "NovelSpeak"
            // A 64 sp effective wordmark splits mid-word on a 320 dp/2x phone.
            textSize = if (resources.configuration.fontScale >= 1.5f) 26f else 32f
            typeface = Typeface.create("serif", Typeface.BOLD)
            setTextColor(Palette.TEXT)
            letterSpacing = -0.01f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            contentDescription = "NovelSpeak"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        homeMenuButton = iconButton(Glyph.MORE, "More options", Design.TOUCH_DP) {
            showOverflowMenu()
        }
        header.addView(homeMenuButton)
        col.addView(header)
        col.addView(TextView(this).apply {
            text = "A quiet place to read."
            textSize = 13f
            setTextColor(Palette.TEXT_SECONDARY)
            setPadding(0, dp(4), 0, 0)
        })
        col.addView(View(this).apply {
            background = rounded(Palette.AMBER, 1)
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(2)).apply { topMargin = dp(14) }
        })

        // Search pill expands the real address bar, so there is one navigation path.
        val search = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ripple(Palette.SURFACE_HIGH, 26)
            setPadding(dp(18), 0, dp(18), 0)
            isClickable = true
            isFocusable = true
            contentDescription = "Home search"
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52)
            ).apply { topMargin = dp(26) }
            setOnClickListener { enterEditMode() }
        }
        search.addView(
            GlyphView(this, Glyph.GLOBE, Palette.MUTED),
            LinearLayout.LayoutParams(dp(17), dp(17)).apply { marginEnd = dp(12) }
        )
        search.addView(TextView(this).apply {
            text = "Search or enter a web address"
            textSize = 14.5f
            setTextColor(Palette.MUTED)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        col.addView(search)

        col.addView(homeSectionTitle("Shortcuts"))
        // At 2x a four-column grid truncates every site name. Two columns keep the labels
        // readable and still fits all eight shortcuts without scrolling.
        val columns = if (resources.configuration.fontScale >= 1.5f) 2 else 4
        val rowCount = (homeShortcuts.size + columns - 1) / columns
        for (row in 0 until rowCount) {
            val rowView = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (i in 0 until columns) {
                val index = row * columns + i
                if (index >= homeShortcuts.size) break
                val shortcut = homeShortcuts[index]
                rowView.addView(
                    homeShortcutCell(shortcut),
                    LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                    )
                )
            }
            col.addView(rowView)
        }

        val continueHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(22), 0, 0)
        }
        continueHeader.addView(TextView(this).apply {
            text = "Continue reading"
            textSize = 15f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Palette.TEXT)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        continueHeader.addView(TextView(this).apply {
            text = "Library"
            textSize = 12.5f
            setTextColor(Palette.ACCENT)
            setPadding(dp(10), dp(6), 0, dp(6))
            isClickable = true
            isFocusable = true
            contentDescription = "Open library"
            setOnClickListener { startActivity(Intent(this@MainActivity, LibraryActivity::class.java)) }
        })
        col.addView(continueHeader)

        homeContinue = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        col.addView(homeContinue)

        homeStats = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        col.addView(homeStats)

        col.addView(TextView(this).apply {
            text = "Local only: no account, no ads, no tracking."
            textSize = 11f
            setTextColor(Palette.FAINT)
            setPadding(0, dp(22), 0, 0)
        })

        scroll.addView(col)
        applyHomeWidth()
        return scroll
    }

    /**
     * Center the Home column inside a 720 dp measure on tablets while keeping the phone's
     * familiar 20 dp gutters. The ScrollView stays full-width; only its child's padding changes.
     */
    private fun applyHomeWidth() {
        if (!::homeColumn.isInitialized) return
        val widthDp = resources.configuration.screenWidthDp
        val pad = dp(Design.contentPadding(widthDp))
        homeColumn.setPadding(pad, dp(Design.SPACE_XL), pad, dp(Design.SPACE_XL))
    }

    private fun homeSectionTitle(label: String): TextView = TextView(this).apply {
        text = label
        textSize = 11.5f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        letterSpacing = 0.08f
        setTextColor(Palette.MUTED)
        setPadding(0, dp(Design.SPACE_XL), 0, dp(Design.SPACE_SM))
    }

    private fun homeShortcutCell(shortcut: HomeShortcut): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(6), 0, dp(6))
            isClickable = true
            isFocusable = true
            contentDescription = "Shortcut " + shortcut.label
            setOnClickListener {
                if (shortcut.opensLibrary) {
                    startActivity(Intent(this@MainActivity, LibraryActivity::class.java))
                } else if (shortcut.opensManga) {
                    startActivity(Intent(this@MainActivity, MangaReaderActivity::class.java))
                } else {
                    hideHome()
                    web.loadUrl(shortcut.url)
                }
            }
            addView(FrameLayout(this@MainActivity).apply {
                // Soft light plate so site icons keep their own colors on the dark tab.
                background = ripple(Palette.PLATE, 25, oval = true)
                layoutParams = LinearLayout.LayoutParams(dp(50), dp(50))
                val icon = loadHomeIcon(shortcut.iconAsset)
                if (icon != null) {
                    addView(ImageView(this@MainActivity).apply {
                        setImageBitmap(icon)
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }, FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER))
                } else {
                    addView(TextView(this@MainActivity).apply {
                        text = shortcut.monogram
                        textSize = 15f
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        setTextColor(Palette.ON_LIGHT)
                        gravity = Gravity.CENTER
                    }, FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                    ))
                }
            })
            addView(TextView(this@MainActivity).apply {
                text = shortcut.label
                textSize = 12f
                setTextColor(Palette.MUTED)
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(Design.SPACE_SM), 0, 0)
            })
        }

    private fun refreshHome() {
        if (!::homeContinue.isInitialized) return
        refreshHomeStats()
        homeContinue.removeAllViews()
        val resumes = ArrayList<HomeResume>()
        try {
            if (::library.isInitialized) {
                for (e in library.listEntries()) {
                    if (e.finished) continue
                    val site = try {
                        app.novelspeak.adblock.UrlTools.host(e.url) ?: ""
                    } catch (t: Throwable) {
                        ""
                    }
                    resumes.add(
                        HomeResume(
                            title = e.title.ifBlank { e.url },
                            meta = (if (site.isEmpty()) "" else site + " · ") + e.percent + "%",
                            url = e.url,
                            importId = null,
                            position = e.sentenceIndex,
                            updatedAt = e.updatedAt,
                            percent = e.percent
                        )
                    )
                }
            }
        } catch (t: Throwable) { }
        try {
            if (::importedBooks.isInitialized) {
                for (b in importedBooks.list()) {
                    if (b.finished) continue
                    val author = if (b.author.isBlank()) "" else b.author + " · "
                    resumes.add(
                        HomeResume(
                            title = b.title,
                            meta = author + b.kind + " · " + b.percent + "%",
                            url = null,
                            importId = b.id,
                            position = b.position,
                            updatedAt = b.updatedAt,
                            percent = b.percent
                        )
                    )
                }
            }
        } catch (t: Throwable) { }
        resumes.sortByDescending { it.updatedAt }
        val top = if (resumes.size > 3) ArrayList(resumes.subList(0, 3)) else resumes
        if (top.isEmpty()) {
            homeContinue.addView(TextView(this).apply {
                text = "Chapters and imported books will appear here."
                textSize = 13f
                setTextColor(Palette.MUTED)
                setPadding(0, dp(4), 0, dp(4))
            })
            homeContinue.addView(TextView(this).apply {
                text = "Import a book"
                textSize = 13f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(Palette.ACCENT)
                background = ripple(Palette.SURFACE_HIGH, 12)
                setPadding(dp(14), 0, dp(14), 0)
                minHeight = dp(Design.DENSE_TOUCH_DP)
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                contentDescription = "Import a book"
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
                setOnClickListener { pickDocumentForImport() }
            })
            return
        }
        for (item in top) {
            homeContinue.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rippleStroke(Palette.SURFACE, Design.RADIUS_MD, Palette.BORDER)
                setPadding(dp(Design.SPACE_MD), dp(12), dp(Design.SPACE_MD), dp(12))
                isClickable = true
                isFocusable = true
                contentDescription = "Continue reading: " + item.title
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
                setOnClickListener {
                    val importId = item.importId
                    if (importId != null) {
                        hideHome()
                        openImportedBook(importId)
                    } else {
                        val url = item.url ?: return@setOnClickListener
                        pendingResumeIndex = item.position
                        hideHome()
                        web.loadUrl(url)
                    }
                }
                // A quiet initial tile gives each book a stable visual anchor without covers.
                addView(TextView(this@MainActivity).apply {
                    text = UiText.initial(item.title)
                    textSize = 18f
                    typeface = Typeface.create("serif", Typeface.BOLD)
                    setTextColor(Palette.ACCENT)
                    gravity = Gravity.CENTER
                    background = rounded(Palette.SURFACE_HIGH, 12)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(12) })
                addView(LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                    )
                    addView(TextView(this@MainActivity).apply {
                        text = item.title
                        textSize = 15f
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        setTextColor(Palette.TEXT)
                        maxLines = 2
                        ellipsize = TextUtils.TruncateAt.END
                    })
                    addView(TextView(this@MainActivity).apply {
                        text = item.meta
                        textSize = 12f
                        setTextColor(Palette.MUTED)
                        setPadding(0, dp(2), 0, 0)
                    })
                    addView(
                        progressTrack(item.percent),
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, dp(3)
                        ).apply { topMargin = dp(8) }
                    )
                })
                addView(TextView(this@MainActivity).apply {
                    text = "›"
                    textSize = 20f
                    setTextColor(Palette.FAINT)
                    gravity = Gravity.CENTER
                    setPadding(dp(10), 0, 0, 0)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                })
            })
        }
    }

    /** A quiet weekly summary; hidden until there is something honest to report. */
    private fun refreshHomeStats() {
        if (!::homeStats.isInitialized) return
        homeStats.removeAllViews()
        val days = try {
            if (::readingStats.isInitialized) readingStats.lastDays(7) else emptyList()
        } catch (t: Throwable) {
            emptyList()
        }
        // Sum raw seconds first: rounding each day to minutes and then adding them reports a
        // week of short sessions as more time than was actually read.
        val seconds = days.sumOf { it.seconds }
        val minutes = ((seconds + 30L) / 60L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val sentences = days.sumOf { it.sentences }
        val activeDays = days.count { it.seconds > 0L || it.sentences > 0 }
        if (minutes <= 0 && sentences <= 0) {
            homeStats.visibility = View.GONE
            return
        }
        val duration = if (minutes > 0) UiText.durationMinutes(minutes) else "under 1 min"
        val meta = UiText.sentenceCount(sentences) + " · " +
            activeDays + if (activeDays == 1) " day" else " days"
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rippleStroke(Palette.SURFACE, Design.RADIUS_MD, Palette.BORDER)
            setPadding(dp(Design.SPACE_LG), dp(14), dp(Design.SPACE_LG), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(18) }
            contentDescription = "Reading this week, $duration, $meta"
        }
        card.addView(TextView(this).apply {
            text = "READING THIS WEEK"
            textSize = 10.5f
            letterSpacing = 0.1f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Palette.MUTED)
        })
        card.addView(TextView(this).apply {
            text = duration
            textSize = 21f
            typeface = Typeface.create("serif", Typeface.BOLD)
            setTextColor(Palette.TEXT)
            setPadding(0, dp(4), 0, 0)
        })
        card.addView(TextView(this).apply {
            text = meta
            textSize = 12f
            setTextColor(Palette.MUTED)
            setPadding(0, dp(3), 0, 0)
        })
        homeStats.addView(card)
        homeStats.visibility = View.VISIBLE
    }

    private fun togglePlayback() {
        if (reader.hasContent()) AppPermissions.requestNotificationsOnce(this)
        reader.toggle()
    }

    private fun setPlayerCollapsed(collapsed: Boolean) {
        if (collapsed && !reader.hasContent()) {
            Toast.makeText(this, "Open a chapter first", Toast.LENGTH_SHORT).show()
            return
        }
        playerCollapsed = collapsed
        applyPlayerVisibility()
    }

    /**
     * Single source of truth for the full card vs the collapsed bar.
     *
     * On Home the player only appears while audio is playing (the existing rule); in the reader it
     * stays reachable whether paused or playing. The bar is only shown when there is content, so
     * collapsing never strands the user without an expand affordance.
     */
    private fun applyPlayerVisibility() {
        if (!::playerCard.isInitialized || !::miniPlayer.isInitialized) return
        val state = reader.state()
        val hasContent = state.total > 0
        val showCard = PlayerChrome.showCard(playerCollapsed, homeVisible, state.playing)
        val showMini = PlayerChrome.showMini(
            playerCollapsed, homeVisible, state.playing, hasContent
        )
        val cardWasVisible = playerCard.visibility == View.VISIBLE
        val miniWasVisible = miniPlayer.visibility == View.VISIBLE
        playerCard.visibility = if (showCard) View.VISIBLE else View.GONE
        miniPlayer.visibility = if (showMini) View.VISIBLE else View.GONE
        if (showCard && !cardWasVisible) animatePlayerIn(playerCard)
        if (showMini && !miniWasVisible) animatePlayerIn(miniPlayer)
        if (showMini) updateMiniPlayer(state)
    }

    /** Restrained entrance for the two player surfaces; reduced-motion users get none. */
    private fun animatePlayerIn(view: View) {
        if (!MotionAndroid.animationsEnabled(this)) return
        view.animate().cancel()
        view.alpha = 0f
        view.translationY = dp(10).toFloat()
        view.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(Motion.durationMs(Design.MOTION_NORMAL, 1f))
            .start()
    }

    private fun updateMiniPlayer(state: Reader.State) {
        if (!::miniStatus.isInitialized) return
        miniStatus.text = state.status
        val speaker = state.speaker
        miniMeta.text = when {
            speaker.isNotEmpty() && speaker != CastIds.NARRATOR -> "Speaking · " + speaker
            state.title.isNotEmpty() -> state.title
            else -> currentVoiceLabel(state)
        }
        miniPlayGlyph.glyph = if (state.playing) Glyph.PAUSE else Glyph.PLAY
        miniPlayGlyph.invalidate()
        miniPlayButton.contentDescription = if (state.playing) "Pause" else "Play"
        val total = state.total
        miniProgress.progress = if (total > 0) {
            ((state.cursor + 1) * 100 / total).coerceIn(0, 100)
        } else {
            0
        }
        miniPlayer.contentDescription =
            "Mini player, " + state.status + ". Tap to expand."
    }

    private fun showHome() {
        if (!::homeView.isInitialized) return
        if (editingUrl) exitEditMode()
        hideKeyboard()
        hideImportedMode()
        homeVisible = true
        refreshHome()
        applyHomeWidth()
        homeView.visibility = View.VISIBLE
        val animateHome = MotionAndroid.animationsEnabled(this)
        DiagLog.line(this, "home shown motion=$animateHome")
        homeView.animate().cancel()
        homeView.alpha = if (animateHome) 0f else 1f
        homeView.translationY = if (animateHome) dp(12).toFloat() else 0f
        if (animateHome) {
            homeView.animate().alpha(1f).translationY(0f)
                .setDuration(Motion.durationMs(Design.MOTION_NORMAL, 1f)).start()
        }
        web.visibility = View.GONE
        if (::topBar.isInitialized) topBar.visibility = View.GONE
        // The player bar only appears on Home while audio is actually playing; otherwise
        // the tab gets the full height (like a browser new-tab page).
        applyPlayerVisibility()
        updateAddressDisplay(null)
        DiagLog.line(this, "home shown")
    }

    private fun hideHome() {
        if (!homeVisible) return
        homeVisible = false
        if (homeView.visibility == View.VISIBLE) homeView.visibility = View.GONE
        web.visibility = View.VISIBLE
        applyPlayerVisibility()
        if (::topBar.isInitialized) topBar.visibility = View.VISIBLE
        if (::navCluster.isInitialized) navCluster.visibility = View.VISIBLE
        if (::addressBox.isInitialized) addressBox.visibility = View.VISIBLE
    }

    /** Two-pane layout above 600dp (tablets, landscape phones); single column otherwise. */
    private fun applyAdaptiveLayout() {
        if (!::contentRow.isInitialized || !::playerCard.isInitialized) return
        val wide = resources.configuration.screenWidthDp >= 600
        if (wide) {
            contentRow.orientation = LinearLayout.HORIZONTAL
            contentRow.gravity = Gravity.TOP
            val pageParams = pageHolder.layoutParams as? LinearLayout.LayoutParams
                ?: LinearLayout.LayoutParams(0, 0)
            pageParams.width = 0
            pageParams.height = ViewGroup.LayoutParams.MATCH_PARENT
            pageParams.weight = 1f
            pageParams.setMargins(0, 0, 0, 0)
            pageHolder.layoutParams = pageParams
            val cardParams = playerCard.layoutParams as? LinearLayout.LayoutParams
                ?: LinearLayout.LayoutParams(dp(360), ViewGroup.LayoutParams.WRAP_CONTENT)
            cardParams.width = dp(360)
            cardParams.height = ViewGroup.LayoutParams.WRAP_CONTENT
            cardParams.weight = 0f
            cardParams.setMargins(dp(8), dp(8), dp(8), dp(8))
            playerCard.layoutParams = cardParams
        } else {
            contentRow.orientation = LinearLayout.VERTICAL
            contentRow.gravity = Gravity.NO_GRAVITY
            val pageParams = pageHolder.layoutParams as? LinearLayout.LayoutParams
                ?: LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0)
            pageParams.width = ViewGroup.LayoutParams.MATCH_PARENT
            pageParams.height = 0
            pageParams.weight = 1f
            pageParams.setMargins(0, 0, 0, 0)
            pageHolder.layoutParams = pageParams
            val cardParams = playerCard.layoutParams as? LinearLayout.LayoutParams
                ?: LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                )
            cardParams.width = ViewGroup.LayoutParams.MATCH_PARENT
            cardParams.height = ViewGroup.LayoutParams.WRAP_CONTENT
            cardParams.weight = 0f
            cardParams.setMargins(dp(8), dp(4), dp(8), dp(8))
            playerCard.layoutParams = cardParams
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyAdaptiveLayout()
        applyHomeWidth()
    }

    /** Keep the browser bar below the status bar and the player card above the nav bar. */
    private fun applyInsets(root: View) {
        root.setOnApplyWindowInsetsListener { v, insets ->
            val top: Int
            val bottom: Int
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                top = bars.top
                bottom = bars.bottom
            } else {
                @Suppress("DEPRECATION")
                top = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                bottom = insets.systemWindowInsetBottom
            }
            v.setPadding(0, top, 0, bottom)
            insets
        }
        root.requestApplyInsets()
    }

    private fun configureWebView() {
        AdBlocker.attach(web)
        val s = web.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.databaseEnabled = true
        s.loadsImagesAutomatically = true
        s.cacheMode = WebSettings.LOAD_DEFAULT
        // A stock WebView UA contains "; wv" and "Version/4.0"; several manga providers sniff
        // that and serve an "open in the app" error instead of the reader. Present the same
        // mobile Chrome identity the desktop regression uses.
        s.userAgentString = s.userAgentString
            .replace("; wv", "")
            .replace(Regex("Version/\\d+(\\.\\d+)*\\s+"), "")
        // The app only shows HTTPS pages (network security config blocks cleartext); never
        // silently upgrade or render mixed content inside an untrusted page.
        s.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        s.useWideViewPort = true
        s.loadWithOverviewMode = true
        s.setSupportZoom(true)
        s.builtInZoomControls = true
        s.displayZoomControls = false
        s.javaScriptCanOpenWindowsAutomatically = false
        s.setSupportMultipleWindows(false)
        s.allowFileAccess = false
        s.allowContentAccess = false
        @Suppress("DEPRECATION")
        s.allowFileAccessFromFileURLs = false
        @Suppress("DEPRECATION")
        s.allowUniversalAccessFromFileURLs = false
        s.mediaPlaybackRequiresUserGesture = true
        s.setGeolocationEnabled(false)
        s.saveFormData = false
        if (Build.VERSION.SDK_INT >= 26) {
            s.safeBrowsingEnabled = true
        }
        CookieManager.getInstance().setAcceptCookie(true)
        if (Build.VERSION.SDK_INT >= 21) {
            // First-party cookies are enough for reader sessions; third-party cookies are a
            // tracking surface the app does not need.
            CookieManager.getInstance().setAcceptThirdPartyCookies(web, false)
        }
        AdBlocker.installDocumentStart(web, NovelSpeakApp.instance.prefs.adblockPopups)
        try {
            if ((applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
                WebView.setWebContentsDebuggingEnabled(true)
            }
        } catch (t: Throwable) {
        }

        web.webViewClient = object : WebViewClient() {
            override fun onPageStarted(
                view: WebView?,
                url: String?,
                favicon: Bitmap?
            ) {
                super.onPageStarted(view, url, favicon)
                hideHome()
                hideImportedMode()
                mainFrameLoadFailed = false
                pageFailureMessage = null
                pageLoading = true
                progressBar.visibility = View.VISIBLE
                progressBar.progress = 0
                setReloadGlyph(true)
                if (!editingUrl) updateAddressDisplay(url)
                updateNavButtons()
                updateReaderButton()
                cancelPrefetch()
                AdBlocker.onPageStarted(url ?: "")
                updateShield()
                dismissSuggestions()
            }

            override fun onPageCommitVisible(view: WebView?, url: String?) {
                super.onPageCommitVisible(view, url)
                if (view != null) AdBlocker.inject(view, url ?: "")
            }

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? = AdBlocker.intercept(request)

            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                if (request == null) return false
                if (AdBlocker.shouldOverride(request, web)) return true
                // Never hand custom schemes (intent:, file:, content:, javascript:) from page
                // content to the WebView. The address bar already normalizes those to search;
                // links from an untrusted page must stay on the open web.
                val scheme = request.url.scheme?.lowercase()
                if (scheme != "http" && scheme != "https" && scheme != "about") {
                    return true
                }
                if (scheme == "http") {
                    // Cleartext is blocked by the release network security config. Loopback
                    // is the exception used by the dev build and the Maestro fixture server.
                    if (UrlInput.isLoopbackHttpUrl(request.url.toString())) {
                        return super.shouldOverrideUrlLoading(view, request)
                    }
                    // Upgrade instead of showing a dead page. Sites without HTTPS fail closed.
                    view?.loadUrl(request.url.buildUpon().scheme("https").build().toString())
                    return true
                }
                return super.shouldOverrideUrlLoading(view, request)
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame == true) {
                    mainFrameLoadFailed = true
                    pageLoading = false
                    progressBar.visibility = View.GONE
                    setReloadGlyph(false)
                    if (!reader.state().playing) {
                        showPageFailure("Page didn't load — check the connection and try again")
                        hideWallBanner()
                    }
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                pageLoading = false
                progressBar.visibility = View.GONE
                setReloadGlyph(false)
                if (url != null) {
                    NovelSpeakApp.instance.prefs.rememberUrl(url)
                    if (!editingUrl) updateAddressDisplay(url)
                }
                val pageTitle = view?.title ?: ""
                if (mainFrameLoadFailed || PageFailure.isErrorPage(pageTitle)) {
                    // WebView error/404 pages are prose-shaped enough for Readability. Never
                    // replace the queue with them: the user would hear "Webpage not available".
                    appendNext = false
                    autoAdvance = false
                    autoAdvanceCount = 0
                    hideWallBanner()
                    WebExtractor.setReader(web, false)
                    if (!reader.state().playing) {
                        showPageFailure(
                            if (PageFailure.isErrorPage(pageTitle)) {
                                "Page didn't load — check the connection and try again"
                            } else {
                                "This page isn't a readable chapter"
                            }
                        )
                        chapterTitleView.visibility = View.GONE
                    }
                    return
                }
                chapterTitleView.text = pageTitle
                chapterTitleView.visibility = if (pageTitle.isEmpty()) View.GONE else View.VISIBLE
                getSharedPreferences("novelspeak", MODE_PRIVATE).edit()
                    .putString("last_url", url ?: "").apply()
                updateNavButtons()
                // Prefetched chapter: its text was appended before the visible page loaded.
                // Tag the live DOM only (for read-along) and never replace the queue.
                if (suppressNextExtract) {
                    suppressNextExtract = false
                    appendNext = false
                    lastExtractedUrl = url
                    lastExtractedBlocks = reader.state().total
                    if (view != null) {
                        WebExtractor.install(web) {
                            WebExtractor.extract(web) { _, _, _ -> }
                            val p = NovelSpeakApp.instance.prefs
                            val host = UrlTools.host(url ?: "") ?: ""
                            val site = app.novelspeak.adblock.PublicSuffixList
                                .registrableDomain(host).ifEmpty { host }
                            WebExtractor.setReader(web, p.readerModeForSite(site))
                            applyReaderPrefs()
                        }
                    }
                    return
                }
                // A duplicate onPageFinished for the same document (ad-driven reload,
                // popunder navigation back, WebView quirk) must not rewind the reader.
                // Retry only when the previous extraction was weak (challenge page)
                // and playback is not in progress.
                val sameUrl = url != null && url == lastExtractedUrl
                val retryWeakPage = !reader.state().playing && lastExtractedBlocks in 0..10
                if (appendNext || !sameUrl || retryWeakPage) {
                    lastExtractedUrl = url
                    lastExtractedBlocks = -1
                    extractNow(append = appendNext)
                } else {
                    // Same document reloaded (ad reload or manual reload): keep the native
                    // reader position and refresh the page-side scripts/theme. Do not run a
                    // discarded full extract + sentence split here (that was the second
                    // chunking pass on every duplicate onPageFinished).
                    try {
                        WebExtractor.install(web)
                        WebExtractor.setReader(web, NovelSpeakApp.instance.prefs.readerMode)
                    } catch (t: Throwable) {
                    }
                }
                appendNext = false
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                super.onProgressChanged(view, newProgress)
                if (newProgress >= 100) {
                    pageLoading = false
                    progressBar.visibility = View.GONE
                    setReloadGlyph(false)
                } else {
                    pageLoading = true
                    progressBar.visibility = View.VISIBLE
                    progressBar.progress = newProgress
                    setReloadGlyph(true)
                }
            }

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?
            ): Boolean = false

            override fun onJsAlert(
                view: WebView?,
                url: String?,
                message: String?,
                result: JsResult?
            ): Boolean {
                if (AdBlocker.isAdLikeDialog(message)) {
                    result?.cancel()
                    return true
                }
                return super.onJsAlert(view, url, message, result)
            }

            override fun onJsConfirm(
                view: WebView?,
                url: String?,
                message: String?,
                result: JsResult?
            ): Boolean {
                if (AdBlocker.isAdLikeDialog(message)) {
                    result?.cancel()
                    return true
                }
                return super.onJsConfirm(view, url, message, result)
            }

            override fun onJsPrompt(
                view: WebView?,
                url: String?,
                message: String?,
                defaultValue: String?,
                result: JsPromptResult?
            ): Boolean {
                if (AdBlocker.isAdLikeDialog(message)) {
                    result?.cancel()
                    return true
                }
                return super.onJsPrompt(view, url, message, defaultValue, result)
            }
        }
    }

    private fun navigateBack() {
        if (web.canGoBack()) {
            web.goBack()
            updateNavButtons()
        }
    }

    private fun navigateForward() {
        if (web.canGoForward()) {
            web.goForward()
            updateNavButtons()
        }
    }

    private fun updateNavButtons() {
        try {
            val canBack = web.canGoBack()
            backButton.isEnabled = canBack
            backButton.alpha = if (canBack) 1f else 0.35f
            val canForward = web.canGoForward()
            forwardButton.isEnabled = canForward
            forwardButton.alpha = if (canForward) 1f else 0.35f
            // On phones the forward arrow would leave no room for the address now that
            // Reader and the shield live inside the pill; it stays in the overflow menu.
            forwardButton.visibility = if (canForward && resources.configuration.screenWidthDp >= 600) {
                View.VISIBLE
            } else {
                View.GONE
            }
        } catch (e: Throwable) {
        }
    }

    private fun loadFromBar() {
        val rawTarget = UrlInput.normalize(urlBar.text.toString()) ?: return
        val target = AdBlocker.cleanNavigation(rawTarget, web.url) ?: rawTarget
        hideKeyboard()
        urlBar.clearFocus()
        setEditingUi(false)
        dismissSuggestions()
        val mangaKind = MangaProvider.detect(target)
        if (mangaKind == MangaProvider.Kind.ANIMEPLANET) {
            // Anime-Planet's reader is behind a Cloudflare verification. Load it in the WebView
            // so the user can complete the check; the Manga action then captures the images
            // through the verified page instead of making an HTTP request.
            hideHome()
            try {
                web.loadUrl(target)
            } catch (t: Throwable) {
                DiagLog.exception(this, "loadUrl failed target=$target", t)
                Toast.makeText(this, "Could not open that address", Toast.LENGTH_SHORT).show()
            }
            return
        }
        if (mangaKind != MangaProvider.Kind.GENERIC) {
            hideHome()
            resolveMangaProvider(target, mangaKind, fromBar = true)
            return
        }
        try {
            web.loadUrl(target)
        } catch (t: Throwable) {
            DiagLog.exception(this, "loadUrl failed target=$target", t)
            Toast.makeText(this, "Could not open that address", Toast.LENGTH_SHORT).show()
        }
    }

    private fun enterEditMode() {
        if (editingUrl) return
        // Home hides the whole browser bar; the search pill brings it back for typing.
        if (::topBar.isInitialized) topBar.visibility = View.VISIBLE
        if (::addressBox.isInitialized) addressBox.visibility = View.VISIBLE
        // A second search pill and a half-cut wordmark behind the keyboard are noise.
        if (homeVisible && ::homeView.isInitialized) homeView.visibility = View.GONE
        val current = web.url ?: lastDisplayedUrl
        setEditingUi(true)
        urlBar.setText(current)
        urlBar.requestFocus()
        // Select all, but put the active end at offset 0 so the editor shows the start of
        // the URL (the domain) instead of scrolling to the path.
        try {
            urlBar.setSelection(urlBar.text.length, 0)
        } catch (t: Throwable) {
            urlBar.setSelection(0, urlBar.text.length)
        }
        addressClear.visibility =
            if (urlBar.text.isNullOrEmpty()) View.GONE else View.VISIBLE
        showKeyboard()
        showSuggestions("")
    }

    private fun exitEditMode() {
        if (!editingUrl) return
        hideKeyboard()
        urlBar.clearFocus()
        setEditingUi(false)
        dismissSuggestions()
        updateAddressDisplay(web.url ?: lastDisplayedUrl)
        if (homeVisible) {
            // Returning to Home keeps its minimal chrome.
            if (::homeView.isInitialized) homeView.visibility = View.VISIBLE
            if (::topBar.isInitialized) topBar.visibility = View.GONE
            if (::addressBox.isInitialized) addressBox.visibility = View.GONE
            if (::navCluster.isInitialized) navCluster.visibility = View.GONE
        }
    }

    private fun setEditingUi(editing: Boolean) {
        editingUrl = editing
        navCluster.visibility = if (editing) View.GONE else View.VISIBLE
        overflowButton.visibility = if (editing) View.GONE else View.VISIBLE
        cancelEdit.visibility = if (editing) View.VISIBLE else View.GONE
        urlDisplayRow.visibility = if (editing) View.GONE else View.VISIBLE
        urlBar.visibility = if (editing) View.VISIBLE else View.GONE
        addressBox.background = if (editing) {
            roundedStroke(Palette.SURFACE, 16, Palette.ACCENT, 1)
        } else {
            rounded(Palette.SURFACE_HIGH, 21)
        }
        if (!editing) {
            addressClear.visibility = View.GONE
        }
    }

    private fun showKeyboard() {
        try {
            urlBar.postDelayed({
                try {
                    val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                    imm.showSoftInput(urlBar, InputMethodManager.SHOW_IMPLICIT)
                } catch (t: Throwable) {
                }
            }, 100)
        } catch (t: Throwable) {
        }
    }

    private fun hideKeyboard() {
        try {
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
                .hideSoftInputFromWindow(urlBar.windowToken, 0)
        } catch (e: Throwable) {
        }
    }

    private fun stopLoading() {
        try {
            web.stopLoading()
        } catch (t: Throwable) {
        }
        pageLoading = false
        progressBar.visibility = View.GONE
        setReloadGlyph(false)
    }

    private fun setReloadGlyph(loading: Boolean) {
        if (!::reloadGlyph.isInitialized) return
        reloadGlyph.setGlyph(
            if (loading) Glyph.CLOSE else Glyph.RELOAD,
            Palette.TEXT
        )
        reloadButton.contentDescription = if (loading) "Stop loading" else "Reload"
    }

    /**
     * Shows the domain in bold and the path/query in a quieter style, like a mobile browser.
     * The full URL is always available when the bar is tapped for editing.
     */
    private fun updateAddressDisplay(url: String?) {
        if (!::urlDisplay.isInitialized) return
        if (homeVisible) {
            lastDisplayedUrl = ""
            urlDisplay.text = "Search or enter a web address"
            urlDisplay.setTextColor(Palette.MUTED)
            siteGlyph.setGlyph(Glyph.GLOBE, Palette.MUTED)
            addressBox.contentDescription = "Address bar"
            return
        }
        val value = url ?: ""
        lastDisplayedUrl = value
        if (value.isEmpty() || value == "about:blank") {
            urlDisplay.text = "Search or enter address"
            urlDisplay.setTextColor(Palette.MUTED)
            siteGlyph.setGlyph(Glyph.GLOBE, Palette.MUTED)
            addressBox.contentDescription = "Address bar"
            return
        }
        val uri = try {
            Uri.parse(value)
        } catch (t: Throwable) {
            null
        }
        val scheme = uri?.scheme?.lowercase() ?: ""
        val host = uri?.host ?: ""
        if (host.isEmpty()) {
            urlDisplay.text = value
            urlDisplay.setTextColor(Palette.TEXT)
            siteGlyph.setGlyph(
                if (scheme == "https") Glyph.LOCK else Glyph.GLOBE,
                if (scheme == "https") Palette.ACCENT else Palette.MUTED
            )
            addressBox.contentDescription = "Address bar, $value"
            return
        }

        val path = buildString {
            append(uri?.encodedPath ?: "")
            uri?.encodedQuery?.let { append("?").append(it) }
        }.let { if (it == "/") "" else it }

        val display = SpannableStringBuilder()
        display.append(host)
        display.setSpan(
            StyleSpan(Typeface.BOLD),
            0,
            display.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        display.setSpan(
            ForegroundColorSpan(Palette.TEXT),
            0,
            display.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        if (path.isNotEmpty()) {
            val start = display.length
            display.append(path)
            display.setSpan(
                ForegroundColorSpan(Palette.MUTED),
                start,
                display.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            display.setSpan(
                RelativeSizeSpan(0.92f),
                start,
                display.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        urlDisplay.text = display
        urlDisplay.setTextColor(Palette.TEXT)
        val secure = scheme == "https"
        siteGlyph.setGlyph(
            if (secure) Glyph.LOCK else if (scheme == "http") Glyph.ALERT else Glyph.GLOBE,
            if (secure) Palette.ACCENT else if (scheme == "http") Palette.AMBER else Palette.MUTED
        )
        urlDisplay.contentDescription = value
        addressBox.contentDescription = "Address bar, $value"
    }

    /**
     * A Harbor-ink bottom sheet rather than the platform PopupMenu: the reader menu is longer
     * than a phone screen at large text, and a scrollable sheet keeps every action reachable.
     * The contents come from [MenuPolicy], so Home never offers page-only actions.
     */
    private fun showOverflowMenu() {
        val actions = MenuPolicy.items(
            home = homeVisible,
            hasContent = reader.hasContent(),
            canForward = web.canGoForward(),
            imported = currentImportId != null
        )
        if (actions.isEmpty()) return

        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedStroke(Palette.SURFACE, Design.RADIUS_LG, Palette.BORDER, 1)
            setPadding(dp(8), dp(10), dp(8), dp(20))
        }
        panel.addView(View(this).apply {
            background = rounded(Palette.FAINT, 2)
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(4)
            }
        })
        panel.addView(TextView(this).apply {
            text = "MENU"
            textSize = 10.5f
            letterSpacing = 0.12f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Palette.MUTED)
            setPadding(dp(14), dp(8), dp(14), dp(6))
        })
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for (action in actions) {
            list.addView(TextView(this).apply {
                text = action.label
                textSize = 15f
                setTextColor(Palette.TEXT)
                gravity = Gravity.CENTER_VERTICAL
                minHeight = dp(Design.TOUCH_DP)
                setPadding(dp(14), dp(11), dp(14), dp(11))
                background = ripple(Palette.SURFACE_HIGH, 12)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    dialog.dismiss()
                    handleOverflow(action.id)
                }
            })
        }
        val longMenu = actions.size > 8 || resources.configuration.fontScale >= 1.5f
        val listHeight = if (longMenu) {
            (resources.displayMetrics.heightPixels * 0.60).toInt()
        } else {
            ViewGroup.LayoutParams.WRAP_CONTENT
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = false
            addView(list)
        }
        panel.addView(
            scroll,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, listHeight)
        )
        dialog.setContentView(panel)
        dialog.setOnShowListener {
            val window = dialog.window ?: return@setOnShowListener
            // Modal sheets stay a thumb-sized panel on tablets instead of spanning 800 dp.
            val width = min(
                resources.displayMetrics.widthPixels - dp(24),
                dp(560)
            ).coerceAtLeast(dp(280))
            window.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
            window.setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            window.setDimAmount(0.55f)
        }
        dialog.show()
    }

    private fun handleOverflow(id: Int) {
        when (id) {
            MenuPolicy.HOME -> showHome()
            MenuPolicy.FORWARD -> navigateForward()
            MenuPolicy.RELOAD -> web.reload()
            MenuPolicy.COPY -> copyLink()
            MenuPolicy.SHARE -> shareLink()
            MenuPolicy.EXTERNAL -> openExternal()
            MenuPolicy.SITE -> showSiteDialog()
            MenuPolicy.LIBRARY -> startActivity(Intent(this, LibraryActivity::class.java))
            MenuPolicy.CONTINUE -> continueReading()
            MenuPolicy.SLEEP -> showSleepTimerDialog()
            MenuPolicy.BOOKMARK -> bookmarkCurrentSentence()
            MenuPolicy.SETTINGS -> startActivity(
                Intent(this, SettingsActivity::class.java)
            )
            MenuPolicy.PRIVACY -> startActivity(
                Intent(this, AboutPrivacyActivity::class.java)
            )
            MenuPolicy.TRANSLATE -> translateCurrentPage()
            MenuPolicy.IMPORT -> pickDocumentForImport()
        }
    }

    /**
     * Publishes the pronunciation table for the page being loaded: global rules merged with
     * this site's own skip phrases (site wins). A null/blank/host-less URL (imported books,
     * shared text) publishes the global table only, so site rules never leak across contexts.
     */
    private fun applyPronunciationRulesFor(url: String?) {
        val p = NovelSpeakApp.instance.prefs
        val host = url?.let { UrlTools.host(it) } ?: ""
        val site = if (host.isEmpty()) "" else
            app.novelspeak.adblock.PublicSuffixList.registrableDomain(host).ifEmpty { host }
        val global = PronunciationRules.parse(p.pronunciationRules)
        val merged = if (site.isEmpty()) global else PronunciationRules.merge(
            global, PronunciationRules.parse(p.pronunciationRulesForSite(site))
        )
        TtsOverrides.set(PronunciationRules.toPairs(merged))
    }

    /** Compact editor for one site's skip phrases; mirrors the Settings pronunciation editor. */
    private fun showSiteRulesEditor(site: String) {
        val p = NovelSpeakApp.instance.prefs
        val input = EditText(this).apply {
            setText(p.pronunciationRulesForSite(site))
            hint = "Please support us on="
            textSize = 14f
            typeface = Typeface.MONOSPACE
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 3
            maxLines = 8
            contentDescription = "Skip phrases for $site"
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        wrap.addView(TextView(this).apply {
            text = "One rule per line, from=to, for $site only. An empty replacement " +
                "skips the phrase (for example a banner repeated every chapter)."
            textSize = 12f
            setTextColor(Palette.MUTED)
        })
        wrap.addView(input, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })
        AlertDialog.Builder(this)
            .setTitle("Skip phrases · $site")
            .setView(wrap)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val text = input.text.toString()
                val problem = PronunciationRules.validate(text)
                p.setPronunciationRulesForSite(site, text)
                applyPronunciationRulesFor(web.url)
                Toast.makeText(
                    this,
                    if (problem != null) "Saved (check rules: $problem)"
                    else "Site skip phrases saved",
                    Toast.LENGTH_SHORT
                ).show()
            }
            .show()
    }

    private fun showSiteDialog() {
        val url = web.url ?: lastDisplayedUrl
        val host = UrlTools.host(url) ?: run {
            Toast.makeText(this, "No site loaded", Toast.LENGTH_SHORT).show()
            return
        }
        val prefs = NovelSpeakApp.instance.prefs
        val secure = url.startsWith("https://")
        val site = app.novelspeak.adblock.PublicSuffixList
            .registrableDomain(host).ifEmpty { host }
        var adblockChanged = false

        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedStroke(Palette.SURFACE, Design.RADIUS_LG, Palette.BORDER, 1)
            setPadding(dp(8), dp(10), dp(8), dp(14))
        }
        panel.addView(View(this).apply {
            background = rounded(Palette.FAINT, 2)
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
        })
        panel.addView(TextView(this).apply {
            text = host
            textSize = 18f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Palette.TEXT)
            setPadding(dp(14), dp(14), dp(14), dp(2))
        })
        panel.addView(TextView(this).apply {
            text = if (secure) "Secure HTTPS connection" else "Not a secure connection"
            textSize = 12f
            setTextColor(if (secure) Palette.ACCENT else Palette.AMBER)
            setPadding(dp(14), 0, dp(14), dp(10))
        })

        fun siteSwitch(
            label: String,
            checked: Boolean,
            onChange: (Boolean) -> Unit
        ) {
            val sw = Switch(this).apply {
                text = label
                textSize = 15f
                setTextColor(Palette.TEXT)
                showText = false
                minHeight = dp(56)
                setPadding(dp(14), 0, dp(10), 0)
                isChecked = checked
                thumbTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(Palette.ACCENT, Palette.TEXT_SECONDARY)
                )
                trackTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(Palette.SWITCH_ON_TRACK, Palette.SWITCH_OFF_TRACK)
                )
                setOnCheckedChangeListener { _, on -> onChange(on) }
            }
            panel.addView(sw, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(6), dp(2), dp(6), dp(2)) })
        }

        siteSwitch("Reader mode", prefs.readerModeForSite(site)) { on ->
            prefs.setReaderModeForSite(site, on)
            WebExtractor.setReader(web, prefs.readerModeForSite(site))
            updateReaderButton()
        }
        siteSwitch(
            "Block ads on this site",
            prefs.adblockEnabled && !AdBlocker.isSiteAllowed(host)
        ) { on ->
            adblockChanged = true
            prefs.setAdblockSiteAllowed(site, !on)
            updateShield()
        }

        val siteActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(6), dp(6), 0)
        }
        siteActions.addView(
            textButton("Blocked requests", primary = false, widthDp = 0, heightDp = Design.DENSE_TOUCH_DP) {
                showBlockedLogDialog()
            }
        )
        siteActions.addView(
            textButton("Pick element", primary = false, widthDp = 0, heightDp = Design.DENSE_TOUCH_DP) {
                dialog.dismiss()
                AdBlocker.startElementPicker(web)
                Toast.makeText(this, "Tap the element to hide", Toast.LENGTH_SHORT).show()
            }
        )
        panel.addView(siteActions)
        panel.addView(
            textButton("Skip phrases for this site", primary = false, widthDp = 0, heightDp = Design.DENSE_TOUCH_DP) {
                showSiteRulesEditor(site)
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(6), dp(2), dp(6), 0) }
        )

        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(8), dp(6), 0)
        }
        footer.addView(textButton("App settings", primary = false, widthDp = 0, heightDp = Design.DENSE_TOUCH_DP) {
            dialog.dismiss()
            AppPermissions.openAppSettings(this)
        })
        footer.addView(Space(this), LinearLayout.LayoutParams(0, 1, 1f))
        footer.addView(textButton("Done", primary = true, widthDp = 0, heightDp = Design.DENSE_TOUCH_DP) {
            dialog.dismiss()
        })
        panel.addView(footer)
        dialog.setContentView(panel)
        dialog.setOnShowListener {
            val window = dialog.window ?: return@setOnShowListener
            window.setLayout(
                min(resources.displayMetrics.widthPixels - dp(24), dp(520)).coerceAtLeast(dp(280)),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            window.setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            window.setDimAmount(0.55f)
        }
        dialog.setOnDismissListener {
            if (adblockChanged) {
                try {
                    web.reload()
                } catch (t: Throwable) {
                }
            }
        }
        dialog.show()
    }

    private fun showBlockedLogDialog() {
        val entries = AdBlocker.blockedEntries()
        val format = SimpleDateFormat("HH:mm:ss", Locale.US)
        val body = if (entries.isEmpty()) {
            "No blocked requests on this page yet."
        } else {
            entries.joinToString("\n\n") { entry ->
                "${format.format(Date(entry.timeMs))}  ${entry.type}  ${entry.host}\n" +
                    "rule: ${entry.rule}\n${entry.url}"
            }
        }
        val view = TextView(this).apply {
            text = body
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(Palette.TEXT)
            setTextIsSelectable(true)
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        val scroll = ScrollView(this).apply { addView(view) }
        AlertDialog.Builder(this)
            .setTitle("Blocked requests (${entries.size})")
            .setView(scroll)
            .setPositiveButton("Copy") { _, _ ->
                try {
                    val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("Blocked requests", body))
                    Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
                } catch (t: Throwable) {
                    Toast.makeText(this, "Could not copy", Toast.LENGTH_SHORT).show()
                }
            }
            .setNeutralButton("Clear") { _, _ ->
                AdBlocker.clearBlockedLog()
                Toast.makeText(this, "Cleared", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun copyLink() {
        val url = web.url ?: lastDisplayedUrl
        if (url.isEmpty()) return
        try {
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("URL", url))
            Toast.makeText(this, "Link copied", Toast.LENGTH_SHORT).show()
        } catch (t: Throwable) {
            DiagLog.exception(this, "copy link failed", t)
        }
    }

    private fun shareLink() {
        val url = web.url ?: lastDisplayedUrl
        if (url.isEmpty()) return
        try {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, url)
            }
            startActivity(Intent.createChooser(send, "Share link"))
        } catch (t: Throwable) {
            DiagLog.exception(this, "share link failed", t)
        }
    }

    private fun openExternal() {
        val url = web.url ?: lastDisplayedUrl
        if (url.isEmpty()) return
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (t: Throwable) {
            Toast.makeText(this, "No app can open this link", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showSuggestions(query: String) {
        if (!editingUrl || isFinishing) return
        val q = query.trim()
        val matches = NovelSpeakApp.instance.prefs.recentUrls()
            .filter { q.isEmpty() || it.contains(q, true) }
            .take(5)
        if (matches.isEmpty()) {
            dismissSuggestions()
            return
        }
        suggestionsPanel.removeAllViews()
        if (q.isEmpty()) {
            suggestionsPanel.addView(TextView(this).apply {
                text = "RECENT"
                textSize = 10f
                letterSpacing = 0.1f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(Palette.MUTED)
                setPadding(dp(10), dp(6), dp(10), dp(4))
            })
        }
        for (url in matches) suggestionsPanel.addView(suggestionRow(url))
        suggestionsPopup.width = resources.displayMetrics.widthPixels - dp(16)
        if (!suggestionsPopup.isShowing) {
            try {
                suggestionsPopup.showAsDropDown(topBar, dp(8), dp(2))
            } catch (t: Throwable) {
                DiagLog.exception(this, "suggestions popup failed", t)
            }
        }
    }

    private fun suggestionRow(url: String): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(9), dp(10), dp(9))
            background = ripple(Palette.SURFACE_HIGH, 12)
            isClickable = true
            isFocusable = true
            addView(
                GlyphView(this@MainActivity, Glyph.GLOBE, Palette.MUTED),
                LinearLayout.LayoutParams(dp(15), dp(15)).apply { marginEnd = dp(10) }
            )
            addView(TextView(this@MainActivity).apply {
                text = url
                textSize = 12.5f
                setTextColor(Palette.TEXT)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    1f
                )
            })
            setOnClickListener {
                urlBar.setText(url)
                urlBar.setSelection(url.length)
                hideKeyboard()
                loadFromBar()
            }
        }

    private fun dismissSuggestions() {
        if (::suggestionsPopup.isInitialized && suggestionsPopup.isShowing) {
            try {
                suggestionsPopup.dismiss()
            } catch (t: Throwable) {
            }
        }
        if (::suggestionsPanel.isInitialized) suggestionsPanel.removeAllViews()
    }

    /**
     * The Read button always restarts the current page from sentence 1. It cancels auto-advance
     * and prefetch, stops the old queue, and re-extracts; a verification/interstitial page is
     * reloaded once so restart is not a silent no-op.
     */
    private fun restartReading() {
        cancelAutoAdvance()
        cancelPrefetch()
        pendingResumeIndex = -1
        manualRestart = true
        restartRequested = true
        if (reader.state().playing) reader.stop()
        DiagLog.line(this, "read restart requested url=" + (web.url ?: ""))
        if (extractionInFlight) {
            DiagLog.line(this, "read restart queued behind extraction")
            return
        }
        extractNow(append = false)
    }

    /** Read a manga chapter: resolve via a provider API, or scan the page for consecutive images. */
    private fun readMangaChapter() {
        if (mangaExtractionRunning) return
        val pageUrl = web.url ?: lastDisplayedUrl
        val kind = MangaProvider.detect(pageUrl)
        DiagLog.line(
            this,
            "manga provider=$kind chapter=${MangaProvider.mangaDexChapterId(pageUrl) ?: "none"} " +
                "url=${pageUrl.take(140)}"
        )
        if (kind == MangaProvider.Kind.ANIMEPLANET) {
            extractAnimePlanetChapter(pageUrl)
            return
        }
        if (kind != MangaProvider.Kind.GENERIC) {
            resolveMangaProvider(pageUrl, kind, fromBar = false)
            return
        }
        startGenericMangaExtraction(pageUrl)
    }

    /** Resolves a known provider without rendering its (sometimes hostile) reader page. */
    private fun resolveMangaProvider(
        pageUrl: String,
        kind: MangaProvider.Kind,
        fromBar: Boolean
    ) {
        if (mangaExtractionRunning) return
        mangaExtractionRunning = true
        val progress = when (kind) {
            MangaProvider.Kind.MANGADEX -> "Resolving MangaDex chapter…"
            MangaProvider.Kind.WEBTOONS -> "Reading Webtoons chapter…"
            MangaProvider.Kind.TAPAS -> "Reading Tapas episode…"
            MangaProvider.Kind.WEEBCENTRAL -> "Reading WeebCentral chapter…"
            MangaProvider.Kind.COMIZY -> "Reading Comizy chapter…"
            else -> "Resolving manga chapter…"
        }
        statusView.text = progress
        if (fromBar) Toast.makeText(this, progress, Toast.LENGTH_SHORT).show()
        val cookie = try {
            android.webkit.CookieManager.getInstance().getCookie(pageUrl)
        } catch (t: Throwable) {
            null
        }
        Thread {
            val resolved: Pair<String, List<String>>? = try {
                when (kind) {
                    MangaProvider.Kind.MANGADEX -> MangaDexResolver
                        .resolve(MangaProvider.mangaDexChapterId(pageUrl)!!)
                        ?.let { it.title to it.urls }
                    MangaProvider.Kind.WEBTOONS,
                    MangaProvider.Kind.TAPAS,
                    MangaProvider.Kind.WEEBCENTRAL,
                    MangaProvider.Kind.COMIZY ->
                        MangaHtmlResolver.resolve(kind, pageUrl, cookie)
                            ?.let { it.title to it.urls }
                    else -> null
                }
            } catch (t: Throwable) {
                DiagLog.exception(this, "manga provider $kind failed", t)
                null
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) {
                    mangaExtractionRunning = false
                    return@runOnUiThread
                }
                if (resolved != null && resolved.second.isNotEmpty()) {
                    mangaExtractionRunning = false
                    DiagLog.line(
                        this,
                        "manga provider=${kind.name.lowercase()} pages=${resolved.second.size} " +
                            "title=\"${resolved.first.take(80)}\""
                    )
                    openMangaReader(resolved.second, resolved.first, pageUrl)
                } else {
                    mangaExtractionRunning = false
                    if (fromBar) {
                        Toast.makeText(
                            this,
                            "Could not resolve this chapter — opening the page",
                            Toast.LENGTH_SHORT
                        ).show()
                        try { web.loadUrl(pageUrl) } catch (ignored: Throwable) {}
                    } else {
                        statusView.text = "Provider resolver unavailable; scanning page…"
                        startGenericMangaExtraction(pageUrl)
                    }
                }
            }
        }.start()
    }

    /**
     * Anime-Planet hosts pages on a Cloudflare-protected CDN and does not send CORS headers for
     * every publisher. The verified WebView already has the rendered images, though, and
     * `saveWebArchive` captures their bytes in MHTML. Use that snapshot instead of making an
     * HTTP request that Cloudflare rejects.
     */
    private fun extractAnimePlanetChapter(pageUrl: String) {
        if (mangaExtractionRunning) return
        mangaExtractionRunning = true
        statusView.text = "Reading Anime-Planet pages…"
        web.evaluateJavascript(
            """
            (function () {
              var area = document.querySelector('.ChapterReader--readerArea');
              var urls = area ? Array.prototype.map.call(area.querySelectorAll('img'), function (img) {
                return img.currentSrc || img.src || img.getAttribute('data-src') || '';
              }).filter(Boolean) : [];
              var unique = [];
              for (var i = 0; i < urls.length; i++) {
                if (unique.indexOf(urls[i]) < 0) unique.push(urls[i]);
              }
              var heading = document.querySelector('h1');
              return {
                title: heading ? heading.textContent.trim() : document.title,
                urls: unique
              };
            })();
            """.trimIndent()
        ) { value ->
            if (isFinishing || isDestroyed) {
                mangaExtractionRunning = false
                return@evaluateJavascript
            }
            val info = try {
                if (value.isNullOrBlank() || value == "null") null
                else org.json.JSONObject(value)
            } catch (t: Throwable) {
                null
            }
            val arr = info?.optJSONArray("urls")
            val urls = ArrayList<String>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val url = arr.optString(i)
                    if (url.startsWith("http://") || url.startsWith("https://")) urls.add(url)
                }
            }
            if (urls.isEmpty()) {
                mangaExtractionRunning = false
                statusView.text =
                    "No Anime-Planet reader pages found — complete the browser check first"
                return@evaluateJavascript
            }
            saveAnimePlanetArchive(pageUrl, info?.optString("title").orEmpty(), urls)
        }
    }

    private fun saveAnimePlanetArchive(
        pageUrl: String,
        title: String,
        urls: List<String>
    ) {
        val dir = java.io.File(cacheDir, "anime-planet")
        if (!dir.exists() && !dir.mkdirs()) {
            mangaExtractionRunning = false
            statusView.text = "Could not store Anime-Planet pages"
            return
        }
        val cutoff = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
        dir.listFiles()?.forEach { old ->
            if (old.isFile && old.lastModified() < cutoff) old.delete()
        }
        val archive = java.io.File(dir, "chapter-${System.currentTimeMillis()}.mhtml")
        try {
            web.saveWebArchive(
                archive.absolutePath,
                false,
                android.webkit.ValueCallback<String> { saved ->
                    if (saved.isNullOrBlank()) {
                        mangaExtractionRunning = false
                        statusView.text = "Anime-Planet page capture failed"
                    } else {
                        Thread {
                            val pages = extractAnimePlanetMhtml(java.io.File(saved), urls)
                            runOnUiThread {
                                if (isFinishing || isDestroyed) {
                                    mangaExtractionRunning = false
                                    return@runOnUiThread
                                }
                                mangaExtractionRunning = false
                                if (pages.isEmpty()) {
                                    statusView.text =
                                        "Anime-Planet pages could not be captured — tap Manga after verification"
                                } else {
                                    val finalTitle =
                                        cleanMangaTitle(title, web.title ?: "Anime-Planet chapter")
                                    DiagLog.line(
                                        this,
                                        "anime-planet pages=${pages.size} title=\"${finalTitle.take(80)}\""
                                    )
                                    openMangaReader(
                                        pages.map { Uri.fromFile(it).toString() },
                                        finalTitle,
                                        pageUrl
                                    )
                                }
                            }
                        }.start()
                    }
                }
            )
        } catch (t: Throwable) {
            archive.delete()
            mangaExtractionRunning = false
            DiagLog.exception(this, "anime-planet archive failed", t)
            statusView.text = "Anime-Planet page capture failed"
        }
    }

    /** Extracts ordered hosted-chapter image parts from the WebView MHTML snapshot. */
    private fun extractAnimePlanetMhtml(
        archive: java.io.File,
        urls: List<String>
    ): List<java.io.File> {
        val dir = archive.parentFile ?: return emptyList()
        val text = try {
            archive.readText(Charsets.ISO_8859_1)
        } catch (t: Throwable) {
            archive.delete()
            return emptyList()
        }
        archive.delete()
        val headerEnd = text.indexOf("\r\n\r\n").takeIf { it >= 0 }
            ?: text.indexOf("\n\n").takeIf { it >= 0 }
            ?: return emptyList()
        val boundary = Regex("""(?i)boundary\s*=\s*"?([^";\r\n]+)""")
            .find(text.substring(0, headerEnd))?.groupValues?.get(1) ?: return emptyList()
        val parts = text.split("--$boundary")
        val byUrl = HashMap<String, Pair<String, String>>()
        for (rawPart in parts) {
            val part = rawPart.removePrefix("\r\n").removePrefix("\n")
            val crlf = part.indexOf("\r\n\r\n")
            val lf = part.indexOf("\n\n")
            val header: String
            val body: String
            when {
                crlf >= 0 -> {
                    header = part.substring(0, crlf)
                    body = part.substring(crlf + 4)
                }
                lf >= 0 -> {
                    header = part.substring(0, lf)
                    body = part.substring(lf + 2)
                }
                else -> continue
            }
            val location = mhtmlHeader(header, "Content-Location") ?: continue
            val type = mhtmlHeader(header, "Content-Type") ?: continue
            if (!type.startsWith("image/", ignoreCase = true)) continue
            val encoding = mhtmlHeader(header, "Content-Transfer-Encoding").orEmpty()
            byUrl[location] = body.trimEnd('\r', '\n') to encoding
        }
        val out = ArrayList<java.io.File>()
        urls.forEachIndexed { index, url ->
            val entry = byUrl[url] ?: return@forEachIndexed
            val (body, encoding) = entry
            val bytes = try {
                if (encoding.equals("base64", ignoreCase = true) || encoding.isEmpty()) {
                    android.util.Base64.decode(
                        body.filterNot { it.isWhitespace() },
                        android.util.Base64.DEFAULT
                    )
                } else {
                    body.toByteArray(Charsets.ISO_8859_1)
                }
            } catch (t: Throwable) {
                null
            } ?: return@forEachIndexed
            if (bytes.isEmpty()) return@forEachIndexed
            val file = java.io.File(dir, "page-${System.currentTimeMillis()}-$index.jpg")
            try {
                file.writeBytes(bytes)
                out.add(file)
            } catch (t: Throwable) {
                file.delete()
            }
        }
        return out
    }

    private fun mhtmlHeader(headers: String, name: String): String? =
        Regex("""(?im)^${Regex.escape(name)}\s*:\s*(.+?)\s*$""")
            .find(headers)?.groupValues?.get(1)?.trim()

    /** Generic DOM/payload scan used by every provider without a dedicated API adapter. */
    private fun startGenericMangaExtraction(pageUrl: String) {
        if (mangaExtractionRunning) return
        mangaExtractionRunning = true
        statusView.text = "Scanning manga pages…"
        val script = try {
            assets.open("manga-extract.js").bufferedReader().use { it.readText() }
        } catch (t: Throwable) {
            DiagLog.exception(this, "manga extractor asset missing", t)
            mangaExtractionRunning = false
            statusView.text = "Manga extractor unavailable"
            return
        }
        web.evaluateJavascript(
            "window.__nsMangaDone=false;window.__nsMangaRunning=false;" +
                "window.__nsMangaResult=null;window.__nsMangaProgress='';",
            null
        )
        web.evaluateJavascript(script, null)

        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        val start = System.currentTimeMillis()
        val poll = object : Runnable {
            override fun run() {
                if (isFinishing || isDestroyed) {
                    mangaExtractionRunning = false
                    return
                }
                web.evaluateJavascript(
                    "window.__nsMangaDone ? window.__nsMangaResult : null"
                ) { value ->
                    if (isFinishing || isDestroyed) return@evaluateJavascript
                    val result = parseMangaResult(value)
                    val elapsed = System.currentTimeMillis() - start
                    if (result != null && result.second.isNotEmpty()) {
                        mangaExtractionRunning = false
                        val urls = result.second
                        val title = cleanMangaTitle(result.first, web.title ?: "Manga")
                        DiagLog.line(
                            this@MainActivity,
                            "manga extract pages=${urls.size} elapsed=${elapsed}ms " +
                                "title=\"${title.take(80)}\" first=${urls.first().take(120)}"
                        )
                        openMangaReader(urls, title, pageUrl)
                    } else if (elapsed > 40000) {
                        mangaExtractionRunning = false
                        statusView.text = "No consecutive manga pages found on this page"
                        DiagLog.line(this@MainActivity, "manga extract empty elapsed=${elapsed}ms")
                    } else {
                        handler.postDelayed(this, 500)
                    }
                }
            }
        }
        handler.postDelayed(poll, 700)
    }

    private fun openMangaReader(urls: List<String>, title: String, referer: String?) {
        if (isFinishing || isDestroyed || urls.isEmpty()) return
        // Keep OCR and the page images together in the dedicated reader: it stacks the
        // chapter, overlays each OCR box and follows the TTS cursor.
        statusView.text = "Found ${urls.size} manga pages. Opening reader…"
        mangaReadingActive = true
        // The reader owns the chapter now. Release the provider page before it can keep
        // running heavy scripts behind the reader (Tapas' mobile page has crashed the
        // emulator renderer while OCR was running). The URL is restored on return.
        if (!referer.isNullOrBlank()) {
            mangaSourceUrl = referer
            try {
                web.stopLoading()
                web.loadUrl("about:blank")
            } catch (t: Throwable) {
                DiagLog.exception(this, "manga webview release failed", t)
            }
        }
        val intent = Intent(this, MangaReaderActivity::class.java).apply {
            putStringArrayListExtra(
                MangaReaderActivity.EXTRA_IMAGE_URLS,
                ArrayList(urls)
            )
            putExtra(MangaReaderActivity.EXTRA_TITLE, title)
            putExtra(MangaReaderActivity.EXTRA_REFERER, referer)
        }
        startActivity(intent)
    }

    /**
     * The extractor returns `{title, urls, count, ...}`; evaluateJavascript gives us that object
     * as JSON text. Defensive parsing keeps a malformed page from crashing the browser activity.
     */
    private fun parseMangaResult(value: String?): Pair<String, List<String>>? {
        if (value.isNullOrBlank() || value == "null") return null
        return try {
            val obj = org.json.JSONObject(value)
            val arr = obj.optJSONArray("urls") ?: return null
            val urls = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) {
                val url = arr.optString(i)
                if (url.startsWith("http://") || url.startsWith("https://")) urls.add(url)
            }
            val title = obj.optString("title")
            title to urls
        } catch (t: Throwable) {
            null
        }
    }

    /** "Read One Piece Manga Chapter 1 in English - Free Online" -> "One Piece Manga Chapter 1". */
    private fun cleanMangaTitle(extracted: String, pageTitle: String): String {
        var title = extracted.ifBlank { pageTitle }
            .replace(Regex("\\s+"), " ")
            .trim()
        title = title.replace(Regex("^read\\s+", RegexOption.IGNORE_CASE), "")
        title = title.replace(
            Regex("\\s+in\\s+English\\b.*$", RegexOption.IGNORE_CASE),
            ""
        )
        title = title.replace(
            Regex("\\s*[-|–—]\\s*(read|free|online|manga online).*$", RegexOption.IGNORE_CASE),
            ""
        )
        // "Chapter 1 | One Piece | Weeb Central" -> "One Piece · Chapter 1".
        Regex("^(Chapter\\s+[^|]+?)\\s*\\|\\s*([^|]+?)\\s*(?:\\|.*)?$")
            .find(title)
            ?.let { title = "${it.groupValues[2].trim()} · ${it.groupValues[1].trim()}" }
        return title.ifBlank { "Manga" }.take(80)
    }

    private fun extractNow(append: Boolean) {
        if (extractionInFlight) {
            DiagLog.line(this, "extract skipped (already running) url=${web.url}")
            return
        }
        extractionInFlight = true
        val auto = autoAdvance
        if (!auto) autoAdvanceCount = 0
        // Wait for the first engine build and cosmetic layer before Readability clones the
        // page; otherwise a hidden ad slot can reach the TTS queue on a cold start. The
        // physical-device cold start measured ~3.7 s for list parsing/indexing, so 1.5 s was
        // not enough and the fixture's ad reached TTS once. Keep the wait bounded so a broken
        // list build still cannot stall reading.
        AdBlocker.whenReady(8000) {
            if (isFinishing || isDestroyed) {
                extractionInFlight = false
                return@whenReady
            }
            AdBlocker.inject(web, web.url ?: "") {
                if (isFinishing || isDestroyed) {
                    extractionInFlight = false
                    return@inject
                }
                extractPageNow(append, auto)
            }
        }
    }

    private fun extractPageNow(append: Boolean, auto: Boolean) {
        val expectedUrl = web.url ?: ""
        // install() is async; extract only once the page-side scripts have actually run.
        WebExtractor.install(web) {
            WebExtractor.extract(web) { title, blocks, wall ->
                DiagLog.line(
                    this,
                    "extract url=${web.url} append=$append auto=$auto title=\"${title.take(60)}\" blocks=${blocks.size}"
                )
                runOnUiThread {
                    extractionInFlight = false
                    if (expectedUrl.isNotEmpty() && web.url != expectedUrl) {
                        // A navigation (or a redirect) landed while the script chain was
                        // waiting. Applying this result would append the previous page's text
                        // to the current chapter.
                        DiagLog.line(
                            this,
                            "extract discarded: page changed expected=$expectedUrl now=${web.url}"
                        )
                        return@runOnUiThread
                    }
                    lastExtractedUrl = web.url
                    lastExtractedBlocks = blocks.size
                    val errorBody = blocks.size <= 3 &&
                        PageFailure.isErrorBody(blocks.firstOrNull()?.text ?: "")
                    val blocked = errorBody ||
                        wall == "challenge" ||
                        PageFailure.isErrorPage(title) ||
                        title.contains("just a moment", true) ||
                        title.contains("security verification", true) ||
                        title.contains("cloudflare", true) ||
                        title.contains("attention required", true)
                    val p = NovelSpeakApp.instance.prefs
                    val wantsRestart = manualRestart || restartRequested
                    if (wantsRestart && (blocked || blocks.size < 2)) {
                        // Restarting on a verification page: reload once, then restart when the
                        // real chapter is available instead of doing nothing.
                        manualRestart = false
                        restartRequested = false
                        restartAfterLoad = true
                        autoAdvance = false
                        DiagLog.line(this, "read restart deferred: page blocked, reloading")
                        Toast.makeText(
                            this, "Page is still verifying — reloading", Toast.LENGTH_SHORT
                        ).show()
                        web.reload()
                        return@runOnUiThread
                    }
                    if (wall == "challenge") {
                        // A verification interstitial is not chapter text. Keep the page
                        // interactive, do not queue its copy for speech, and let the user
                        // solve it before tapping Read again.
                        appendNext = false
                        autoAdvance = false
                        reader.stop()
                        statusView.text = "Security check — finish it in the page, then tap Read"
                        onExtracted(title, wall)
                        WebExtractor.setReader(web, false)
                        return@runOnUiThread
                    }
                    if (blocked && !wantsRestart) {
                        // Never replace or append the queue with a 404, error page or challenge
                        // interstitial, even when the user opened it directly rather than via
                        // Next chapter.
                        appendNext = false
                        autoAdvance = false
                        reader.stop()
                        showPageFailure(
                            if (PageFailure.isErrorPage(title)) {
                                "Page didn't load — check the connection and try again"
                            } else {
                                "This page isn't a readable chapter"
                            }
                        )
                        hideWallBanner()
                        chapterTitleView.visibility = View.GONE
                        WebExtractor.setReader(web, false)
                        if (append) {
                            Toast.makeText(this, "Next chapter not found", Toast.LENGTH_SHORT).show()
                        }
                        return@runOnUiThread
                    }
                    if (append && !wantsRestart && blocks.size < 2) {
                        appendNext = false
                        autoAdvance = false
                        Toast.makeText(this, "Next chapter not found", Toast.LENGTH_SHORT).show()
                        WebExtractor.setReader(web, false)
                    } else if (blocks.isEmpty()) {
                        statusView.text = "No readable text found on this page"
                        autoAdvance = false
                        // Keep the user's reader preference: an empty extraction is not a
                        // reason to throw away the readable theme.
                        WebExtractor.setReader(web, p.readerMode)
                    } else {
                        pageFailureMessage = null
                        val chapterTitle = title.ifEmpty { web.title ?: "" }
                        mangaReadingActive = false
                        applyPronunciationRulesFor(web.url)
                        if (append && !wantsRestart && reader.hasContent()) {
                            autoAppendStart = reader.state().total
                            storyBlocks = storyBlocks + blocks
                            val queue = if (p.storyCast) castChapter(chapterTitle, blocks) ?: blocks else blocks
                            // Extractive recap of the previous chapter, prepended to the
                            // queue only (never into storyBlocks, so cast reapply is clean).
                            // Recap blocks borrow the new chapter's first blockIndex for
                            // highlighting; the highlighted text is the chapter opening.
                            val recapLines = if (p.recapBeforeNextChapter && previousChapterBlocks.isNotEmpty()) {
                                RecapBuilder.recapSentences(
                                    previousChapterTitle, previousChapterBlocks.map { it.text }
                                )
                            } else {
                                emptyList()
                            }
                            val fullQueue = if (recapLines.isEmpty()) queue else
                                recapLines.map { Reader.Block(it, blocks.first().blockIndex) } + queue
                            reader.appendContent(fullQueue, chapterTitle)
                            previousChapterBlocks = blocks
                            previousChapterTitle = chapterTitle
                        } else {
                            autoAppendStart = 0
                            storyBlocks = blocks
                            previousChapterBlocks = blocks
                            previousChapterTitle = chapterTitle
                            val queue = if (p.storyCast) castChapter(chapterTitle, blocks) ?: blocks else blocks
                            reader.setContent(chapterTitle, queue)
                        }
                        statusView.text = "Extracted " + UiText.sentenceCount(blocks.size)
                        onExtracted(title, wall)

                        // Do not hide a Cloudflare challenge: it must stay interactive
                        // until the site finishes verification. Reader mode resumes on
                        // the real page automatically.
                        WebExtractor.setReader(web, if (blocked) false else p.readerMode)
                        if (!append && (wantsRestart || restartAfterLoad)) {
                            manualRestart = false
                            restartRequested = false
                            restartAfterLoad = false
                            autoAdvance = false
                            autoAdvanceCount = 0
                            reader.seek(0)
                            AppPermissions.requestNotificationsOnce(this)
                            reader.play()
                            statusView.text = "Restarted · sentence 1 / " + reader.state().total
                            statusView.contentDescription =
                                "Reader status, restarted at sentence 1 of " + reader.state().total
                            Toast.makeText(
                                this, "Restarted from the beginning", Toast.LENGTH_SHORT
                            ).show()
                            DiagLog.line(this, "read restarted at sentence 1")
                        } else if (p.autoMode && !blocked) {
                            if (auto) {
                                // New chapter: give the page a moment, then start at its
                                // first sentence instead of continuing the old cursor.
                                val start = autoAppendStart
                                autoAdvance = false
                                val run = Runnable {
                                    autoPlayRunnable = null
                                    if (!isFinishing && reader.hasContent()) {
                                        if (start > 0) reader.seek(start)
                                        AppPermissions.requestNotificationsOnce(this)
                                        reader.play()
                                    }
                                }
                                autoPlayRunnable = run
                                uiHandler.postDelayed(run, AUTO_PLAY_DELAY_MS)
                            } else {
                                AppPermissions.requestNotificationsOnce(this)
                                reader.play()
                            }
                        } else if (!p.autoMode) {
                            autoAdvance = false
                        }
                    }
                }
            }
        }
    }

    /** A failure message that survives the Reader's own "Stopped" state notification. */
    private fun showPageFailure(message: String) {
        pageFailureMessage = message
        statusView.text = message
        statusView.contentDescription = "Reader status, " + message
    }

    private fun cancelAutoAdvance() {
        autoAdvance = false
        autoAdvanceCount = 0
        autoAppendStart = -1
        autoPlayRunnable?.let { uiHandler.removeCallbacks(it) }
        autoPlayRunnable = null
    }

    /** Post-extraction wiring: paywall banner, continue-reading resume, library record. */
    private fun onExtracted(title: String, wall: String) {
        val url = web.url ?: lastDisplayedUrl
        if (wall.isNotEmpty()) {
            showWallBanner(wall)
        } else {
            hideWallBanner()
        }
        // Challenge/interstitial pages must never pollute Continue reading.
        val probe = (title + " " + (web.title ?: "")).lowercase()
        val challengePage = probe.contains("just a moment") ||
            probe.contains("attention required") ||
            probe.contains("security verification") ||
            probe.contains("checking your browser") ||
            probe.contains("enable javascript and cookies")
        if (wall.isEmpty() && url.isNotEmpty() && !challengePage) {
            NovelSpeakApp.instance.prefs.lastUrl = url
            val site = UrlTools.host(url) ?: ""
            val total = reader.state().total
            if (total > 0) {
                library.recordProgress(
                    url, title.ifEmpty { web.title ?: "" }, site, 0, total
                )
            }
        }
        applyReaderPrefs()
        if (wall.isEmpty() && pendingResumeIndex > 0 && reader.hasContent()) {
            val total = reader.state().total
            val idx = pendingResumeIndex.coerceIn(0, (total - 1).coerceAtLeast(0))
            pendingResumeIndex = -1
            reader.seek(idx)
            statusView.text = "Resumed at sentence " + (idx + 1) + " / " + total
        }
        if (wall.isEmpty() && autoPlayAfterExtract && reader.hasContent()) {
            autoPlayAfterExtract = false
            reader.play()
        }
        val p = NovelSpeakApp.instance.prefs
        if (wall.isEmpty() && reader.hasContent() && (p.autoMode || reader.state().playing)) {
            // Delay until the TTS engine has finished loading: a hidden WebView extracting a
            // page at the same time as a 100 MB model load peaks memory on low-RAM devices.
            uiHandler.removeCallbacks(prefetchRunnable)
            uiHandler.postDelayed(prefetchRunnable, PREFETCH_DELAY_MS)
        }
    }

    private val prefetchRunnable = Runnable { maybePrefetchNextChapter() }

    // ---- chapter prefetch -----------------------------------------------------

    private fun maybePrefetchNextChapter() {
        if (prefetching || prefetchedBlocks != null) return
        val current = web.url ?: return
        // Do not start a second WebView when the device is already under memory pressure.
        try {
            val am = getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager
            val info = android.app.ActivityManager.MemoryInfo()
            am.getMemoryInfo(info)
            if (info.availMem < PREFETCH_MIN_FREE_BYTES) {
                DiagLog.line(this, "prefetch skipped: low memory " + (info.availMem / (1024 * 1024)) + " MB")
                return
            }
        } catch (t: Throwable) {
        }
        prefetching = true
        val origin = current
        WebExtractor.nextLink(web) { link ->
            runOnUiThread {
                prefetching = false
                if (link.isNullOrEmpty() || link == current || !UrlTools.isHttpUrl(link)) {
                    return@runOnUiThread
                }
                prefetchLink = link
                try {
                    val hw = WebView(this)
                    hw.settings.javaScriptEnabled = true
                    hw.settings.domStorageEnabled = true
                    hw.settings.javaScriptCanOpenWindowsAutomatically = false
                    hw.settings.setSupportMultipleWindows(false)
                    hw.settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    hw.settings.allowFileAccess = false
                    hw.settings.allowContentAccess = false
                    @Suppress("DEPRECATION")
                    hw.settings.allowFileAccessFromFileURLs = false
                    @Suppress("DEPRECATION")
                    hw.settings.allowUniversalAccessFromFileURLs = false
                    hw.settings.mediaPlaybackRequiresUserGesture = true
                    hw.settings.setGeolocationEnabled(false)
                    if (Build.VERSION.SDK_INT >= 26) {
                        hw.settings.safeBrowsingEnabled = true
                    }
                    AdBlocker.attachWebMessages(hw)
                    AdBlocker.installDocumentStart(hw, NovelSpeakApp.instance.prefs.adblockPopups)
                    hiddenWeb = hw
                    hw.webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): WebResourceResponse? = AdBlocker.intercept(request, link)

                        override fun onPageFinished(v: WebView?, u: String?) {
                            if (hiddenWeb !== v || v == null) return
                            // The hidden view must run the same engine + cosmetic pipeline as
                            // the visible page; otherwise a prefetched chapter can bypass ads.
                            // Match the extraction wait so a cold-start build cannot race it.
                            AdBlocker.whenReady(8000) {
                                if (hiddenWeb !== v) return@whenReady
                                AdBlocker.inject(v, link) {
                                    if (hiddenWeb !== v) return@inject
                                    WebExtractor.install(v) {
                                        WebExtractor.extract(v) { t, blocks, wall ->
                                            runOnUiThread {
                                                if (hiddenWeb === v && wall.isEmpty() && blocks.isNotEmpty()) {
                                                    prefetchedUrl = link
                                                    prefetchedFromUrl = origin
                                                    prefetchedTitle = t
                                                    prefetchedBlocks = blocks
                                                    DiagLog.line(
                                                        this@MainActivity,
                                                        "prefetch ready blocks=" + blocks.size + " url=" + link
                                                    )
                                                }
                                                if (hiddenWeb === v) {
                                                    hiddenWeb = null
                                                    try { v.stopLoading(); v.destroy() } catch (e: Throwable) { }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    hw.loadUrl(link)
                } catch (t: Throwable) {
                    DiagLog.exception(this, "prefetch failed", t)
                    cancelPrefetch()
                }
            }
        }
    }

    private fun cancelPrefetch() {
        prefetching = false
        prefetchLink = ""
        prefetchedUrl = null
        prefetchedFromUrl = null
        prefetchedTitle = ""
        prefetchedBlocks = null
        val hw = hiddenWeb
        hiddenWeb = null
        if (hw != null) {
            try { hw.stopLoading(); hw.destroy() } catch (t: Throwable) { }
        }
    }

    private fun showWallBanner(wall: String) {
        if (!::wallBanner.isInitialized) return
        wallBanner.text = when (wall) {
            "login" -> "Login may be required — open this page in NovelSpeak's browser and sign in, then tap Read."
            "subscribe" -> "This chapter may be subscriber-only — the readable text looks partial. No bypass attempted."
            else -> "This page looks like a verification wall — complete it in the browser, then tap Read."
        }
        wallBanner.visibility = View.VISIBLE
    }

    private fun hideWallBanner() {
        if (::wallBanner.isInitialized) wallBanner.visibility = View.GONE
    }

    /** Inject the user's reader typography (font, size, line height, width, theme). */
    private fun applyReaderPrefs() {
        try {
            val p = NovelSpeakApp.instance.prefs
            val style = ReaderStyle.of(
                p.readerFontScale, p.readerFontFamily, p.readerTheme,
                p.readerLineHeight, p.readerWidthPx
            )
            WebExtractor.applyReaderStyle(web, ReaderStyle.buildCss(style))
        } catch (t: Throwable) {
            DiagLog.exception(this, "apply reader style failed", t)
        }
    }

    /** Accumulate reading time locally (no telemetry) for the stats screen. */
    private fun recordReadingTime(state: Reader.State) {
        if (mangaReadingActive) return
        val delta = readingTick.onState(
            state.playing,
            state.total,
            state.cursor,
            SystemClock.elapsedRealtime()
        )
        if (delta.seconds > 0 || delta.sentences > 0) {
            readingStats.addReading(
                delta.seconds,
                delta.sentences,
                UrlTools.host(web.url ?: "") ?: ""
            )
        }
    }

    private fun persistProgressThrottled(state: Reader.State) {
        if (mangaReadingActive) return
        if (currentImportId != null) return
        if (!::library.isInitialized || state.total <= 0) return
        val now = System.currentTimeMillis()
        if (state.cursor == lastPersistedCursor || now - lastPersistAt < 2000L) return
        val url = web.url ?: lastDisplayedUrl
        if (url.isEmpty()) return
        val title = state.title.ifEmpty { web.title ?: "" }
        library.recordProgress(
            url, title, UrlTools.host(url) ?: "", state.cursor, state.total
        )
        lastPersistedCursor = state.cursor
        lastPersistAt = now
    }

    /** Saves the position inside an imported book (separate from URL library progress). */
    private fun persistImportedProgress(state: Reader.State) {
        val id = currentImportId ?: return
        if (state.total <= 0) return
        val now = System.currentTimeMillis()
        if (state.cursor == lastImportedCursor) return
        if (now - lastImportedAt < 1500L) return
        importedBooks.updateProgress(id, state.cursor, state.total)
        lastImportedCursor = state.cursor
        lastImportedAt = now
    }

    // ---- continue reading / library / sharing ---------------------------------

    // ---- EPUB / PDF / text import -------------------------------------------

    private fun pickDocumentForImport() {
        DiagLog.line(this, "import picker open")
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(
                Intent.EXTRA_MIME_TYPES,
                arrayOf("application/epub+zip", "application/pdf", "text/plain")
            )
        }
        try {
            startActivityForResult(intent, REQ_IMPORT_DOCUMENT)
        } catch (t: Throwable) {
            Toast.makeText(this, "No document picker available", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_IMPORT_DOCUMENT) {
            DiagLog.line(
                this,
                "import result ok=" + (resultCode == RESULT_OK) + " uri=" + (data?.data ?: "null")
            )
        }
        if (requestCode != REQ_IMPORT_DOCUMENT || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        try {
            contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (t: Throwable) {
            // Not all providers grant persistable access; the one-shot read still works.
        }
        importDocument(uri, null)
    }

    /** Imports a picked/shared EPUB, PDF or plain-text document into the reader queue. */
    private fun importDocument(uri: Uri, mimeHint: String?) {
        Thread({
            try {
                val name = documentName(uri)
                DiagLog.line(this, "import read name=" + name + " mime=" + (mimeHint ?: "?"))
                val input = contentResolver.openInputStream(uri)
                    ?: return@Thread runOnUiThread {
                        Toast.makeText(this, "Could not read that file", Toast.LENGTH_SHORT).show()
                    }
                val bytes = input.use { readCapped(it, 64 * 1024 * 1024) }
                    ?: return@Thread runOnUiThread {
                        Toast.makeText(this, "File is too large (limit 64 MB)", Toast.LENGTH_SHORT).show()
                    }
                val lower = (name ?: "").lowercase()
                val mime = mimeHint ?: contentResolver.getType(uri) ?: ""
                when {
                    lower.endsWith(".epub") || mime.contains("epub") -> {
                        val result = EpubImporter.import(bytes.inputStream())
                        val book = result.book ?: return@Thread runOnUiThread {
                            DiagLog.line(this, "epub import failed: " + result.error)
                            Toast.makeText(this, result.error.ifBlank { "EPUB import failed" }, Toast.LENGTH_LONG).show()
                        }
                        val blocks = ArrayList<Reader.Block>()
                        var blockIndex = 0
                        var sentences = 0
                        for (chapter in book.chapters) {
                            for (s in SentenceSplitter.split(chapter.text, NovelSpeakApp.instance.prefs.maxSentenceChars)) {
                                if (sentences >= 5000) break
                                blocks.add(Reader.Block(s, blockIndex))
                                sentences++
                            }
                            blockIndex++
                            if (sentences >= 5000) break
                        }
                        runOnUiThread {
                            applyImported(
                                book.title,
                                blocks,
                                "EPUB · " + plural(book.chapters.size, "chapter", "chapters"),
                                book.author
                            )
                        }
                    }
                    lower.endsWith(".pdf") || mime.contains("pdf") -> {
                        val result = PdfTextImporter.import(bytes)
                        if (result.pages.isEmpty()) {
                            return@Thread runOnUiThread {
                                Toast.makeText(
                                    this,
                                    result.error.ifBlank { "PDF has no text layer (OCR not supported)" },
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                        val blocks = ArrayList<Reader.Block>()
                        var sentenceIndex = 0
                        for (page in result.pages) {
                            for (s in SentenceSplitter.split(page.text, NovelSpeakApp.instance.prefs.maxSentenceChars)) {
                                if (sentenceIndex >= 5000) break
                                blocks.add(Reader.Block(s, sentenceIndex))
                                sentenceIndex++
                            }
                        }
                        runOnUiThread {
                            applyImported(
                                UiText.titleFromFileName(name ?: "", "Imported PDF"),
                                blocks,
                                "PDF · " + plural(result.pages.size, "page", "pages"),
                                ""
                            )
                        }
                    }
                    else -> {
                        val text = String(bytes, Charsets.UTF_8)
                        val blocks = ArrayList<Reader.Block>()
                        var i = 0
                        for (s in SentenceSplitter.split(text, NovelSpeakApp.instance.prefs.maxSentenceChars)) {
                            if (i >= 5000) break
                            blocks.add(Reader.Block(s, i))
                            i++
                        }
                        runOnUiThread {
                            applyImported(
                                UiText.titleFromFileName(name ?: "", "Imported text"),
                                blocks,
                                "Text",
                                ""
                            )
                        }
                    }
                }
            } catch (t: Throwable) {
                DiagLog.exception(this, "import failed", t)
                runOnUiThread {
                    Toast.makeText(this, "Import failed: " + t.javaClass.simpleName, Toast.LENGTH_LONG).show()
                }
            }
        }, "ns-import").start()
    }

    /**
     * Persist an imported document and open it. Imports are stored as extracted sentences in
     * app-private storage, indexed for Library/Home, and reopened without the source file.
     */
    private fun applyImported(
        title: String,
        blocks: List<Reader.Block>,
        kind: String,
        author: String
    ) {
        if (blocks.isEmpty()) {
            Toast.makeText(this, "Nothing readable in that file", Toast.LENGTH_SHORT).show()
            return
        }
        val book = importedBooks.save(title, author, kind, blocks.map { it.text })
        DiagLog.line(this, "import save id=" + (book?.id ?: "FAILED") + " sentences=" + blocks.size)
        if (book == null) {
            Toast.makeText(this, "Could not save the imported book", Toast.LENGTH_LONG).show()
            return
        }
        openImportedBook(book.id)
        Toast.makeText(
            this,
            "Saved to Library · " + UiText.sentenceCount(blocks.size),
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun plural(count: Int, one: String, many: String): String =
        count.toString() + " " + (if (count == 1) one else many)

    /** Loads a saved import into the reader so TTS, seek and progress work immediately. */
    private fun openImportedBook(id: String) {
        val book = importedBooks.get(id)
        if (book == null) {
            Toast.makeText(this, "That imported book is no longer available", Toast.LENGTH_SHORT).show()
            return
        }
        val sentences = importedBooks.loadSentences(id)
        if (sentences.isEmpty()) {
            Toast.makeText(this, "The saved text for this book is missing", Toast.LENGTH_SHORT).show()
            return
        }
        val blocks = ArrayList<Reader.Block>(sentences.size)
        for (i in sentences.indices) blocks.add(Reader.Block(sentences[i], i))
        currentImportId = id
        pendingResumeIndex = -1
        storyBlocks = blocks
        mangaReadingActive = false
        val queue = if (NovelSpeakApp.instance.prefs.storyCast) {
            castChapter(book.title, blocks) ?: blocks
        } else {
            blocks
        }
        applyPronunciationRulesFor(null)
        previousChapterBlocks = emptyList()
        previousChapterTitle = ""
        reader.setContent(book.title, queue)
        val start = book.position.coerceIn(0, (queue.size - 1).coerceAtLeast(0))
        if (start > 0) reader.seek(start)
        hideHome()
        hideWallBanner()
        WebExtractor.setReader(web, false)
        showImportPage(book)
        lastImportedCursor = -1
        lastImportedAt = 0L
        statusView.text = "Imported · " + UiText.sentenceCount(blocks.size)
        statusView.contentDescription =
            "Reader status, imported book, " + UiText.sentenceCount(blocks.size)
        updateReaderButton()
        DiagLog.line(this, "import opened id=" + id + " sentences=" + blocks.size + " start=" + start)
    }

    private fun buildImportPage(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(Palette.BG)
        setPadding(dp(28), dp(34), dp(28), dp(24))
        visibility = View.GONE
        contentDescription = "Imported book screen"
        val header = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(this@MainActivity).apply {
            text = "Imported"
            textSize = 12f
            letterSpacing = 0.14f
            setTextColor(Palette.AMBER)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        importMenuButton = iconButton(Glyph.MORE, "More options", Design.TOUCH_DP) {
            showOverflowMenu()
        }
        header.addView(importMenuButton)
        addView(header)
        addView(TextView(this@MainActivity).apply {
            id = View.generateViewId()
            tag = "import-title"
            text = "Imported book"
            textSize = 26f
            typeface = Typeface.create("serif", Typeface.BOLD)
            setTextColor(Palette.TEXT)
            setPadding(0, dp(8), 0, 0)
            maxLines = 4
            ellipsize = TextUtils.TruncateAt.END
        })
        addView(TextView(this@MainActivity).apply {
            tag = "import-meta"
            text = ""
            textSize = 12.5f
            setTextColor(Palette.MUTED)
            setPadding(0, dp(6), 0, 0)
        })
        addView(View(this@MainActivity).apply {
            background = rounded(Palette.AMBER, 1)
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(2)).apply { topMargin = dp(16) }
        })
        addView(TextView(this@MainActivity).apply {
            text = "Use the player controls below. Your position is saved automatically, so you " +
                "can close the app and continue later."
            textSize = 13f
            setTextColor(Palette.TEXT_SECONDARY)
            setLineSpacing(dp(4).toFloat(), 1f)
            setPadding(0, dp(20), 0, 0)
        })
    }

    private fun showImportPage(book: ImportedBook) {
        if (!::importPage.isInitialized) return
        for (i in 0 until importPage.childCount) {
            val child = importPage.getChildAt(i)
            if (child is TextView && child.tag == "import-title") {
                child.text = book.title
            } else if (child is TextView && child.tag == "import-meta") {
                val author = if (book.author.isBlank()) "" else book.author + " · "
                child.text = author + book.kind + " · " +
                    plural(book.sentenceCount, "sentence", "sentences") +
                    (if (book.position > 0) " · " + book.percent + "%" else "")
            }
        }
        importPage.visibility = View.VISIBLE
        web.visibility = View.GONE
        homeView.visibility = View.GONE
        // Web-only controls are meaningless for a stored book.
        if (::readChapterButton.isInitialized) readChapterButton.visibility = View.GONE
        if (::nextChapterButton.isInitialized) nextChapterButton.visibility = View.GONE
        if (::readerBtn.isInitialized) readerBtn.visibility = View.GONE
        if (::adblockView.isInitialized) adblockView.visibility = View.GONE
        // The imported screen owns its header; there is no browser surface to control.
        if (::topBar.isInitialized) topBar.visibility = View.GONE
    }

    /** Leaves imported-book mode (called when a web page starts loading or Home opens). */
    private fun hideImportedMode() {
        if (currentImportId == null) return
        currentImportId = null
        if (::importPage.isInitialized) importPage.visibility = View.GONE
        if (::web.isInitialized) web.visibility = View.VISIBLE
        if (::readChapterButton.isInitialized) readChapterButton.visibility = View.VISIBLE
        if (::nextChapterButton.isInitialized) nextChapterButton.visibility = View.VISIBLE
        if (::readerBtn.isInitialized) readerBtn.visibility = View.VISIBLE
        if (::adblockView.isInitialized) adblockView.visibility = View.VISIBLE
        if (::topBar.isInitialized) topBar.visibility = View.VISIBLE
        if (::navCluster.isInitialized) navCluster.visibility = View.VISIBLE
        if (::addressBox.isInitialized) addressBox.visibility = View.VISIBLE
    }

    private fun documentName(uri: Uri): String? {
        return try {
            contentResolver.query(
                uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null
            )?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (t: Throwable) {
            uri.lastPathSegment
        }
    }

    /**
     * Translation hand-off: opens the current page in the system's translation flow
     * (external browser/app) prefilled with the user's language. No on-device translation
     * is attempted, so no model or account is added to the app.
     */
    private fun translateCurrentPage() {
        val url = web.url ?: lastDisplayedUrl
        if (url.isEmpty()) {
            Toast.makeText(this, "Open a page first", Toast.LENGTH_SHORT).show()
            return
        }
        val target = java.util.Locale.getDefault().language.ifEmpty { "en" }
        val source = try {
            java.net.URLEncoder.encode(url, "UTF-8")
        } catch (t: Throwable) {
            url
        }
        val translate = "https://translate.google.com/translate?sl=auto&tl=" + target + "&u=" + source
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(translate)))
        } catch (t: Throwable) {
            Toast.makeText(this, "No browser available to translate", Toast.LENGTH_SHORT).show()
        }
    }

    /** Saves the sentence currently being spoken (or where playback is paused). */
    private fun bookmarkCurrentSentence() {
        if (!reader.hasContent()) {
            Toast.makeText(this, "Start reading a chapter first", Toast.LENGTH_SHORT).show()
            return
        }
        val url = web.url ?: lastDisplayedUrl
        if (url.isEmpty()) {
            Toast.makeText(this, "No page to bookmark", Toast.LENGTH_SHORT).show()
            return
        }
        val index = reader.currentIndex()
        val snippet = reader.sentenceText(index).ifBlank { "Sentence " + (index + 1) }
        val title = reader.state().title.ifEmpty { web.title ?: "" }
        val mark = bookmarks.add(url, title, index, snippet.take(240))
        if (mark == null) {
            Toast.makeText(this, "Could not save bookmark", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Bookmarked sentence " + (index + 1), Toast.LENGTH_SHORT).show()
        }
    }

    private fun continueReading() {
        val entry = if (::library.isInitialized) library.resumeEntry() else null
        if (entry == null) {
            Toast.makeText(this, "Nothing to continue yet", Toast.LENGTH_SHORT).show()
            return
        }
        pendingResumeIndex = entry.sentenceIndex
        web.loadUrl(entry.url)
    }

    /**
     * Cold start opens the home tab (like a browser's new-tab page). The last chapter is one
     * tap away in Continue reading, so a process restart never silently re-reads an old page.
     */
    private fun openLastPosition() {
        showHome()
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent == null) { openLastPosition(); return }
        // Library "Imported books" rows re-open a stored import in the reader.
        val importId = intent.getStringExtra(LibraryActivity.EXTRA_IMPORT_ID)
        if (!importId.isNullOrEmpty()) {
            hideHome()
            openImportedBook(importId)
            return
        }
        val action = intent.action
        @Suppress("DEPRECATION")
        val stream = if (android.os.Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
        val data = intent.data
        val mime = intent.type ?: ""
        val isDocument = data != null && data.scheme == "content" &&
            DocumentKind.isImportable(mime, data.path)
        if (action == Intent.ACTION_SEND && stream != null && stream.scheme == "content" &&
            DocumentKind.isImportable(mime, stream.path)
        ) {
            importDocument(stream, mime)
            return
        }
        if (action == Intent.ACTION_VIEW && data != null) {
            if (isDocument) {
                importDocument(data, mime)
                return
            }
            if (isMangaArchive(data, mime)) {
                openMangaArchive(data)
                return
            }
            // Library row tap and shared links are the only intents allowed to drive the
            // WebView. An exported activity must never turn an arbitrary `content:`/`file:`/
            // `javascript:` URI from another app into a page load.
            if (!isWebUri(data)) {
                openLastPosition()
                return
            }
            pendingResumeIndex = intent.getIntExtra(
                LibraryActivity.EXTRA_RESUME_SENTENCE, -1
            )
            autoPlayAfterExtract = intent.getBooleanExtra(LibraryActivity.EXTRA_AUTO_PLAY, false)
            web.loadUrl(data.toString())
            return
        }
        if (action == Intent.ACTION_SEND || action == Intent.ACTION_PROCESS_TEXT) {
            val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                ?: intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
            if (!text.isNullOrBlank()) {
                val trimmed = text.trim()
                val sharedUri = Uri.parse(trimmed)
                if (isWebUri(sharedUri)) {
                    web.loadUrl(sharedUri.toString())
                } else {
                    renderSharedText(trimmed)
                }
                return
            }
        }
        openLastPosition()
    }

    private fun isMangaArchive(uri: Uri, mime: String): Boolean {
        val scheme = uri.scheme?.lowercase()
        if (scheme != "content" && scheme != "file") return false
        val name = uri.lastPathSegment ?: uri.path ?: ""
        return MangaArchive.isArchiveMime(mime) || MangaArchive.isArchiveName(name)
    }

    private fun openMangaArchive(uri: Uri) {
        hideHome()
        val name = uri.lastPathSegment ?: uri.path?.substringAfterLast('/') ?: ""
        val title = MangaArchive.titleFor(name)
        val intent = Intent(this, MangaReaderActivity::class.java).apply {
            putExtra(MangaReaderActivity.EXTRA_ARCHIVE_URI, uri.toString())
            putExtra(MangaReaderActivity.EXTRA_TITLE, title)
        }
        startActivity(intent)
    }

    private fun isWebUri(uri: Uri?): Boolean {
        if (uri == null) return false
        val scheme = uri.scheme?.lowercase() ?: return false
        return (scheme == "https" || scheme == "http") && !uri.host.isNullOrBlank()
    }

    /** Reads at most [max] bytes; null means the provider tried to exceed the cap. */
    private fun readCapped(input: java.io.InputStream, max: Int): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        var total = 0
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            total += n
            if (total > max) return null
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    /** Read text shared from another app / selected via ACTION_PROCESS_TEXT. */
    private fun renderSharedText(text: String) {
        val max = NovelSpeakApp.instance.prefs.maxSentenceChars
        val parts = SentenceSplitter.split(text, max)
        if (parts.isEmpty()) {
            statusView.text = "Shared text had nothing to read"
            return
        }
        val blocks = ArrayList<Reader.Block>(parts.size)
        for (i in parts.indices) blocks.add(Reader.Block(parts[i], i))
        storyBlocks = blocks
        mangaReadingActive = false
        val queue = if (NovelSpeakApp.instance.prefs.storyCast) {
            castChapter("Shared text", blocks) ?: blocks
        } else {
            blocks
        }
        applyPronunciationRulesFor(null)
        previousChapterBlocks = emptyList()
        previousChapterTitle = ""
        reader.setContent("Shared text", queue)
        hideWallBanner()
        statusView.text = "Shared text · " + UiText.sentenceCount(blocks.size)
        statusView.contentDescription = "Reader status, shared text queued"
        WebExtractor.setReader(web, false)
        AppPermissions.requestNotificationsOnce(this)
        reader.play()
    }

    // ---- sleep timer ----------------------------------------------------------

    private fun showSleepTimerDialog() {
        val options = arrayOf(
            "Off", "15 minutes", "30 minutes", "45 minutes", "60 minutes", "End of chapter"
        )
        val values = intArrayOf(0, 15, 30, 45, 60, -1)
        val current = NovelSpeakApp.instance.prefs.sleepTimerMinutes
        val selected = when (current) {
            15 -> 1; 30 -> 2; 45 -> 3; 60 -> 4; -1 -> 5; else -> 0
        }
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedStroke(Palette.SURFACE, Design.RADIUS_LG, Palette.BORDER, 1)
            setPadding(dp(8), dp(10), dp(8), dp(20))
        }
        panel.addView(View(this).apply {
            background = rounded(Palette.FAINT, 2)
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
        })
        panel.addView(TextView(this).apply {
            text = "Sleep timer"
            textSize = 18f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Palette.TEXT)
            setPadding(dp(14), dp(14), dp(14), dp(2))
        })
        panel.addView(TextView(this).apply {
            text = "Pause playback automatically"
            textSize = 12f
            setTextColor(Palette.MUTED)
            setPadding(dp(14), 0, dp(14), dp(8))
        })
        fun chip(index: Int): TextView {
            val on = index == selected
            return TextView(this).apply {
                text = options[index]
                textSize = 14.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                gravity = Gravity.CENTER
                minHeight = dp(52)
                setTextColor(if (on) Palette.BG else Palette.TEXT)
                background = ripple(if (on) Palette.ACCENT else Palette.SURFACE_HIGH, 14)
                contentDescription =
                    "Sleep timer, " + options[index] + (if (on) ", selected" else "")
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    dialog.dismiss()
                    applySleepTimer(values[index])
                }
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                ).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
            }
        }
        fun row(vararg indices: Int) {
            panel.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(6), 0, dp(6), 0)
                for (index in indices) addView(chip(index))
            })
        }
        row(0)
        row(1, 2)
        row(3, 4)
        row(5)
        dialog.setContentView(panel)
        dialog.setOnShowListener {
            val window = dialog.window ?: return@setOnShowListener
            window.setLayout(
                min(resources.displayMetrics.widthPixels - dp(24), dp(480)).coerceAtLeast(dp(280)),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            window.setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            window.setDimAmount(0.55f)
        }
        dialog.show()
    }

    private fun applySleepTimer(minutes: Int) {
        NovelSpeakApp.instance.prefs.sleepTimerMinutes = minutes
        uiHandler.removeCallbacks(sleepTick)
        sleepTimerChapter = minutes == -1
        sleepTimerEndsAt = if (minutes > 0) {
            System.currentTimeMillis() + minutes * 60_000L
        } else {
            0L
        }
        if (minutes > 0) {
            uiHandler.post(sleepTick)
            Toast.makeText(this, "Sleep timer: " + minutes + " minutes", Toast.LENGTH_SHORT).show()
        } else if (minutes == -1) {
            Toast.makeText(this, "Will pause at the end of this chapter", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Sleep timer off", Toast.LENGTH_SHORT).show()
        }
        updateSleepTimerView()
    }

    private val sleepTick = object : Runnable {
        override fun run() {
            if (sleepTimerEndsAt <= 0L) return
            if (System.currentTimeMillis() >= sleepTimerEndsAt) {
                sleepTimerEndsAt = 0L
                reader.pause()
                updateSleepTimerView()
                Toast.makeText(this@MainActivity, "Sleep timer: paused", Toast.LENGTH_SHORT).show()
            } else {
                updateSleepTimerView()
                uiHandler.postDelayed(this, 1000L)
            }
        }
    }

    private fun updateSleepTimerView() {
        if (!::sleepTimerView.isInitialized) return
        val remaining = sleepTimerEndsAt - System.currentTimeMillis()
        if (::sleepGlyph.isInitialized) {
            val active = remaining > 0L || sleepTimerChapter
            sleepGlyph.setGlyph(Glyph.MOON, if (active) Palette.ACCENT else Palette.TEXT)
            sleepButton.contentDescription =
                if (active) "Sleep timer active. Change or turn off" else "Sleep timer"
        }
        when {
            remaining > 0L -> {
                val secs = (remaining / 1000L).toInt()
                sleepTimerView.text = String.format("Sleep timer · %d:%02d", secs / 60, secs % 60)
                sleepTimerView.contentDescription =
                    "Sleep timer active, " + (secs / 60) + " minutes " + (secs % 60) + " seconds remaining"
                sleepTimerView.visibility = View.VISIBLE
            }
            sleepTimerChapter -> {
                sleepTimerView.text = "Sleep timer · end of chapter"
                sleepTimerView.contentDescription = "Sleep timer active, end of chapter"
                sleepTimerView.visibility = View.VISIBLE
            }
            else -> sleepTimerView.visibility = View.GONE
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    override fun onQueueFinished() {
        if (manualRestart || restartRequested) return
        if (sleepTimerChapter) {
            sleepTimerChapter = false
            sleepTimerEndsAt = 0L
            updateSleepTimerView()
            cancelAutoAdvance()
            Toast.makeText(this, "Sleep timer: chapter finished, stopped", Toast.LENGTH_SHORT).show()
            return
        }
        val importId = currentImportId
        if (importId != null) {
            importedBooks.markFinished(importId)
            Toast.makeText(this, "Imported book finished", Toast.LENGTH_SHORT).show()
            return
        }
        val p = NovelSpeakApp.instance.prefs
        if (!p.autoMode) {
            val url = web.url ?: lastDisplayedUrl
            if (url.isNotEmpty()) {
                try { library.markFinished(url) } catch (t: Throwable) { }
            }
        }
        DiagLog.line(this, "queue finished auto=" + p.autoMode + " count=" + autoAdvanceCount)
        if (!p.autoMode) return
        if (autoAdvanceCount >= MAX_AUTO_CHAPTERS) {
            Toast.makeText(this, "Auto mode stopped after $MAX_AUTO_CHAPTERS chapters",
                Toast.LENGTH_LONG).show()
            return
        }
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        if (pm.isInteractive) {
            Toast.makeText(this, "Chapter finished — next page in 3 s", Toast.LENGTH_SHORT).show()
        }
        autoAdvanceCount++
        autoAdvance = true
        loadNextChapter()
    }

    private fun loadNextChapter() {
        pendingResumeIndex = -1
        val current = web.url ?: lastDisplayedUrl
        val cached = prefetchedBlocks
        val cachedUrl = prefetchedUrl
        // Only reuse a prefetch made from *this* page and pointing somewhere else. A cache
        // created on chapter N must never be used after the user navigated to N+1 (that was
        // the "Next ch loads the same page again" bug).
        val cacheValid = cached != null && !cachedUrl.isNullOrEmpty() &&
            cachedUrl != current && prefetchedFromUrl == current
        if (cacheValid) {
            // Stop before appending: appendContent() pumps immediately when playback is live,
            // which would generate the next chapter's opening sentences once, and the seek
            // below would generate them a second time. Stop first so they are submitted once.
            val wasPlaying = reader.state().playing
            if (wasPlaying) reader.stop()
            val title = prefetchedTitle
            prefetchedBlocks = null
            prefetchedUrl = null
            prefetchedFromUrl = null
            prefetchedTitle = ""
            prefetchLink = ""
            appendNext = false
            suppressNextExtract = true
            lastExtractedUrl = cachedUrl
            lastExtractedBlocks = cached!!.size
            autoAppendStart = reader.state().total
            storyBlocks = storyBlocks + cached
            mangaReadingActive = false
            val chapterTitle = title.ifEmpty { "Next chapter" }
            val queue = if (NovelSpeakApp.instance.prefs.storyCast) {
                castChapter(chapterTitle, cached) ?: cached
            } else {
                cached
            }
            reader.appendContent(queue, chapterTitle)
            statusView.text = "Prefetched chapter · " + UiText.sentenceCount(cached.size)
            val p = NovelSpeakApp.instance.prefs
            if (wasPlaying || p.autoMode) {
                val start = autoAppendStart
                autoAdvance = false
                uiHandler.postDelayed(Runnable {
                    if (!isFinishing && reader.hasContent()) {
                        if (start > 0) reader.seek(start)
                        reader.play()
                    }
                }, 350L)
            }
            web.loadUrl(cachedUrl)
            return
        }
        if (cached != null || !prefetchedUrl.isNullOrEmpty()) {
            DiagLog.line(
                this,
                "stale prefetch dropped from=" + (prefetchedFromUrl ?: "?") + " current=" + current
            )
            cancelPrefetch()
        }
        WebExtractor.nextLinkEnsured(web) { link ->
            DiagLog.line(this, "next chapter link=" + (link.ifEmpty { "(none)" }))
            runOnUiThread {
                var target = link ?: ""
                if (target.isEmpty() || target == current) {
                    // No usable anchor (icon-only nav, script page, verification wall):
                    // fall back to the numbered chapter URL when it is safe to do so.
                    target = ChapterUrls.nextNumbered(current)
                    if (target.isNotEmpty()) {
                        DiagLog.line(this, "next chapter fallback=" + target)
                    }
                }
                if (target.isEmpty()) {
                    if (pageLoading && !nextRetryPending) {
                        nextRetryPending = true
                        uiHandler.postDelayed({
                            nextRetryPending = false
                            loadNextChapter()
                        }, 900L)
                        return@runOnUiThread
                    }
                    autoAdvance = false
                    Toast.makeText(this, "No next-chapter link found", Toast.LENGTH_SHORT).show()
                } else if (!UrlTools.isHttpUrl(target)) {
                    // A page-controlled next link must not turn into a file/content/intent
                    // load. The WebViewClient scheme guard does not see programmatic loadUrl.
                    autoAdvance = false
                    Toast.makeText(this, "Next link is not a web page", Toast.LENGTH_SHORT).show()
                } else {
                    appendNext = true
                    web.loadUrl(target)
                }
            }
        }
    }

    private fun bumpSpeed(delta: Float) {
        val max = reader.maxSpeed().coerceAtLeast(2.0f)
        val v = (NovelSpeakApp.instance.prefs.speed + delta).coerceIn(0.5f, max)
        reader.setSpeed(v)
        speedView.text = "%.2f×".format(v)
        speedView.contentDescription = "Playback speed ${"%.2f".format(v)} times"
    }

    private fun toggleReader() {
        val p = NovelSpeakApp.instance.prefs
        p.readerMode = !p.readerMode
        WebExtractor.setReader(web, p.readerMode)
        updateReaderButton()
    }

    private fun updateReaderButton() {
        val prefs = NovelSpeakApp.instance.prefs
        val host = UrlTools.host(web.url ?: lastDisplayedUrl) ?: ""
        val site = app.novelspeak.adblock.PublicSuffixList.registrableDomain(host).ifEmpty { host }
        val on = prefs.readerModeForSite(site)
        readerGlyph.setGlyph(Glyph.BOOK, if (on) Palette.ACCENT else Palette.TEXT)
        readerBtn.contentDescription =
            if (on) "Reader mode on. Turn off" else "Reader mode off. Turn on"
        // An unstyled page paints transparent, so the WebView backdrop decides its
        // legibility. Reader mode uses the app surface; the raw page gets the web default
        // white, otherwise black text renders on the dark app background.
        if (::web.isInitialized) {
            web.setBackgroundColor(if (on) Palette.BG else Color.WHITE)
        }
    }

    override fun onReaderState(state: Reader.State) {
        val total = state.total.coerceAtLeast(0)
        sentenceTotal = total
        persistProgressThrottled(state)
        persistImportedProgress(state)
        updateSleepTimerView()
        recordReadingTime(state)
        val chapter = state.title.ifEmpty { web.title ?: "" }
        chapterTitleView.text = chapter
        chapterTitleView.visibility = if (chapter.isEmpty()) View.GONE else View.VISIBLE
        val failure = pageFailureMessage
        if (failure != null && total == 0) {
            statusView.text = failure
            statusView.contentDescription = "Reader status, " + failure
        } else {
            statusView.text = state.status
            statusView.contentDescription = "Reader status, " + state.status
        }
        engineChip.text = state.engine
        engineChip.visibility = if (state.engine.isEmpty()) View.GONE else View.VISIBLE
        val voice = currentVoiceLabel(state)
        voiceView.text = if (voice.isEmpty()) "" else "Voice · " + voice + "  ›"
        voiceView.visibility = if (voice.isEmpty()) View.GONE else View.VISIBLE
        voiceView.contentDescription =
            "Current voice, " + voice + ". Open voice settings"
        if (::speakerView.isInitialized) {
            val speaker = state.speaker
            if (speaker.isNotEmpty() && speaker != CastIds.NARRATOR) {
                speakerView.text = "Speaking · " + speaker
                speakerView.visibility = View.VISIBLE
                speakerView.contentDescription = "Speaking, " + speaker
            } else {
                speakerView.visibility = View.GONE
            }
        }
        if (::castButton.isInitialized) {
            val castOn = NovelSpeakApp.instance.prefs.storyCast
            castButton.text = if (castOn) "Cast on" else "Cast"
            castButton.setTextColor(if (castOn) Palette.ACCENT else Palette.TEXT)
            castButton.contentDescription =
                if (castOn) "Story cast on, long press for the cast"
                else "Story cast off, long press for details"
        }
        progressView.text = if (total > 0) "${state.cursor + 1} / $total" else "0 / 0"
        if (::readChapterButton.isInitialized) {
            readChapterButton.text = PlayerChrome.readActionLabel(total)
            readChapterButton.contentDescription = PlayerChrome.readActionDescription(total)
        }
        speedView.text = "%.2f×".format(NovelSpeakApp.instance.prefs.speed)
        speedView.contentDescription =
            "Playback speed ${"%.2f".format(NovelSpeakApp.instance.prefs.speed)} times"
        // isPressed is true only while the user is actually holding the thumb; the
        // tracking flag alone can stick if a gesture is interrupted (system nav,
        // auto chapter advance), which froze the thumb while the label kept moving.
        val dragging = seeking && seekBar.isPressed
        if (!dragging) {
            seekBar.max = (total - 1).coerceAtLeast(0)
            seekBar.progress = state.cursor.coerceIn(0, (total - 1).coerceAtLeast(0))
        }
        val newMax = (total - 1).coerceAtLeast(0)
        if (seekBar.max != newMax) {
            seeking = false
            uiHandler.removeCallbacks(seekingTimeout)
            seekBar.max = newMax
            seekBar.progress = state.cursor.coerceIn(0, newMax)
        }
        seekBar.contentDescription =
            if (total > 0) "Sentence ${state.cursor + 1} of $total" else "Sentence progress"
        playGlyph.glyph = if (state.playing) Glyph.PAUSE else Glyph.PLAY
        playGlyph.invalidate()
        playButton.contentDescription = if (state.playing) "Pause" else "Play"
        dotView.background = oval(statusColor(state))
        updateReaderButton()
        updateNotificationHint()
        applyPlayerVisibility()
    }

    /** The voice the active engine will actually speak with (state first, prefs fallback). */
    private fun currentVoiceLabel(state: Reader.State): String {
        if (state.voice.isNotEmpty()) return state.voice
        val p = NovelSpeakApp.instance.prefs
        return if (p.engine == Prefs.ENGINE_SHERPA) {
            when {
                p.modelId == Prefs.MODEL_POCKET -> "Pocket · cloned narrator"
                p.modelId == Prefs.MODEL_SUPERTONIC ->
                    "Supertonic · " + VoiceCatalog.label("supertonic", p.supertonicStyle.toString())
                else -> "Kokoro · " + VoiceCatalog.label("kokoro", p.kokoroSid.toString())
            }
        } else {
            p.systemVoiceLabel.ifEmpty { "Device default" }
        }
    }

    private fun statusColor(state: Reader.State): Int {
        val s = state.status.lowercase()
        return when {
            s.contains("error") || s.contains("failed") -> Palette.RED
            state.playing -> Palette.ACCENT
            s.contains("paused") -> Palette.AMBER
            else -> Palette.MUTED
        }
    }

    // ---- story cast -----------------------------------------------------------

    private fun activeNeuralFamily(): String? {
        val p = NovelSpeakApp.instance.prefs
        if (p.engine != Prefs.ENGINE_SHERPA) return null
        val model = ModelManager.model(p.modelId) ?: return null
        if (!ModelManager.isInstalled(this, model.id)) return null
        return when (model.family) {
            "supertonic", "kokoro" -> model.family
            else -> null
        }
    }

    private fun narratorVoiceId(family: String): String? {
        val p = NovelSpeakApp.instance.prefs
        return when (family) {
            "supertonic" -> p.supertonicStyle.toString()
            "kokoro" -> p.kokoroSid.toString()
            else -> null
        }
    }

    private fun currentBookKey(): String =
        currentImportId?.let { "import:$it" }
            ?: bookKeyForUrl(web.url ?: lastDisplayedUrl)

    /** Line corrections are chapter-scoped; the cast itself stays book-scoped. */
    private fun currentChapterKey(): String =
        currentImportId?.let { "import:$it" }
            ?: (web.url ?: lastDisplayedUrl).ifEmpty { "chapter" }

    /**
     * A series key, not a chapter key: every chapter of the same novel must share one cast.
     * Host + the first non-generic path segments covers the common serial layouts
     * (`/novel/<slug>/chapter-5`, `/fiction/<id>/<title>/chapter/1`, `/works/<id>/chapters/<id>`).
     */
    private fun bookKeyForUrl(url: String): String {
        if (url.isBlank()) return "chapter"
        return try {
            val uri = Uri.parse(url)
            val host = uri.host ?: return url
            val generic = setOf(
                "book", "books", "novel", "novels", "read", "reader", "story", "stories",
                "series", "fiction", "works", "work", "chapter", "chapters"
            )
            val raw = uri.pathSegments.filter { it.isNotBlank() }
            // Drop a trailing chapter number ("/novel/demo/1/") but keep numeric novel ids
            // ("/fiction/12345/title/chapter/1").
            val withoutChapterNumber =
                if (raw.isNotEmpty() && raw.last().all { it.isDigit() }) raw.dropLast(1) else raw
            val segments = withoutChapterNumber
                .filter { it.isNotBlank() }
                .filter { seg ->
                    val s = seg.lowercase()
                    s !in generic && !s.startsWith("chapter-") && !s.startsWith("chapitre-") &&
                        !s.endsWith(".html") && !s.endsWith(".htm") && !s.endsWith(".php")
                }
                .take(2)
            if (segments.isEmpty()) host else host + "/" + segments.joinToString("/")
        } catch (t: Throwable) {
            url
        }
    }

    private fun currentChapterTitle(): String =
        reader.state().title.ifEmpty { web.title ?: "" }

    /**
     * Parse [blocks] into narrator/character segments and assign voices. Returns null when the
     * active engine cannot cast (system/Pocket/ZipVoice), so callers keep the narrator-only queue.
     */
    private fun castChapter(title: String, blocks: List<Reader.Block>): List<Reader.Block>? {
        val family = activeNeuralFamily() ?: return null
        if (blocks.isEmpty()) return null
        val result = try {
            castCoordinator.analyze(
                bookKey = currentBookKey(),
                chapterKey = currentChapterKey(),
                title = title,
                narratorVoiceId = narratorVoiceId(family),
                family = family,
                blocks = paragraphBlocks(blocks)
            )
        } catch (t: Throwable) {
            DiagLog.exception(this, "cast analysis failed", t)
            return null
        }
        if (result.analysis.segments.isEmpty()) return null

        // The parser sees whole paragraphs (so a quote with an internal period stays one turn);
        // the TTS queue still gets sentence-sized chunks.
        val maxChars = NovelSpeakApp.instance.prefs.maxSentenceChars
        val out = ArrayList<Reader.Block>(result.analysis.segments.size)
        for (segment in result.analysis.segments) {
            val voice = if (segment.isDialogue) result.voiceFor(segment.speakerId) else null
            val speakerName = if (segment.isDialogue) result.nameFor(segment.speakerId) else ""
            for (chunk in CastChunker.chunks(segment.text, maxChars)) {
                val start = if (segment.isDialogue && segment.charStart >= 0) {
                    segment.charStart + chunk.start
                } else {
                    -1
                }
                val end = if (start >= 0) start + (chunk.end - chunk.start) else -1
                out.add(
                    Reader.Block(
                        text = chunk.text,
                        blockIndex = segment.blockIndex,
                        voiceId = voice,
                        speakerId = segment.speakerId,
                        charStart = start,
                        charEnd = end,
                        speakerName = speakerName,
                        trimSilence = segment.isDialogue
                    )
                )
            }
        }
        val speakers = result.cast.members.count { it.dialogueLines > 0 }
        lastUnresolved = result.analysis.unresolved
        statusView.text = "Cast · $speakers characters" +
            if (result.analysis.unresolved > 0) " · ${result.analysis.unresolved} to review" else ""
        DiagLog.line(
            this,
            "cast chapter=$speakers speakable unresolved=${result.analysis.unresolved} " +
                "segments=${out.size}"
        )
        return out
    }

    /**
     * Rebuild paragraph-sized text from the sentence blocks the extractor returns. Each extracted
     * paragraph shares one `blockIndex`; the 2,000-char cap keeps an imported chapter (one index)
     * from becoming a single unbounded parser input.
     */
    private fun paragraphBlocks(blocks: List<Reader.Block>): List<CastBlock> {
        val out = ArrayList<CastBlock>()
        var currentIndex = Int.MIN_VALUE
        val sb = StringBuilder()
        fun flush() {
            if (sb.isNotEmpty()) {
                out.add(CastBlock(sb.toString(), currentIndex))
                sb.setLength(0)
            }
        }
        for (b in blocks) {
            if (b.text.isBlank()) continue
            if (b.blockIndex != currentIndex || sb.length + b.text.length > 2000) {
                flush()
                currentIndex = b.blockIndex
            }
            if (sb.isNotEmpty()) sb.append(' ')
            sb.append(b.text)
        }
        flush()
        return out
    }

    private fun toggleStoryCast() {
        if (mangaReadingActive) {
            Toast.makeText(
                this,
                "Story cast is for text chapters; manga uses the narrator",
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        if (!reader.hasContent() || storyBlocks.isEmpty()) {
            Toast.makeText(this, "Open a chapter first", Toast.LENGTH_SHORT).show()
            return
        }
        val family = activeNeuralFamily()
        if (family == null) {
            Toast.makeText(
                this,
                "Story cast needs the Supertonic or Kokoro neural voice",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        val p = NovelSpeakApp.instance.prefs
        val wasPlaying = reader.state().playing
        val at = reader.currentIndex()
        val title = currentChapterTitle()
        p.storyCast = !p.storyCast

        if (p.storyCast) {
            val casted = castChapter(title, storyBlocks)
            if (casted == null) {
                p.storyCast = false
                Toast.makeText(this, "Could not cast this chapter", Toast.LENGTH_SHORT).show()
                return
            }
            reader.setContent(title, casted)
            if (at > 0) reader.seek(at.coerceAtMost(casted.size - 1))
            if (wasPlaying) reader.play()
            Toast.makeText(this, "Story cast on", Toast.LENGTH_SHORT).show()
        } else {
            reader.setContent(title, storyBlocks)
            if (at > 0) reader.seek(at.coerceAtMost(storyBlocks.size - 1))
            if (wasPlaying) reader.play()
            statusView.text = "Narrator only"
            Toast.makeText(this, "Narrator only", Toast.LENGTH_SHORT).show()
        }
        updateReaderButton()
    }

    private fun showCastDialog() {
        val family = activeNeuralFamily()
        if (family == null) {
            Toast.makeText(
                this,
                "Story cast needs the Supertonic or Kokoro neural voice",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        val cast = try {
            NovelSpeakApp.instance.castStore.load(currentBookKey())
        } catch (t: Throwable) {
            null
        }
        val prefs = NovelSpeakApp.instance.prefs
        val state = reader.state()
        CastSheet(
            activity = this,
            chapterTitle = currentChapterTitle(),
            cast = cast,
            family = family,
            unresolved = if (prefs.storyCast) lastUnresolved else 0,
            currentSpeakerId = state.speakerId,
            storyCastOn = prefs.storyCast,
            canFixLine = state.speakerId == CastIds.UNKNOWN,
            onToggle = { toggleStoryCast() },
            onRecast = { member ->
                val narrator = cast?.narratorVoiceId ?: narratorVoiceId(family)
                showVoicePicker(family, narrator, member)
            },
            onPreview = { member -> previewCharacter(member, family) },
            onFixLine = { showLineFixPicker(family) },
            onDismiss = { voicePreview.stop() }
        ).show()
    }

    /** Audition a character's saved line with their assigned voice. */
    private fun previewCharacter(member: CastMember, family: String) {
        val voiceId = member.voiceId
        if (voiceId.isNullOrEmpty()) {
            Toast.makeText(this, "Cast this chapter first", Toast.LENGTH_SHORT).show()
            return
        }
        val modelId = NovelSpeakApp.instance.prefs.modelId
        if (modelId.isNullOrEmpty()) {
            Toast.makeText(this, "Install a neural model first", Toast.LENGTH_SHORT).show()
            return
        }
        val line = member.sampleLine.ifBlank {
            "The lantern flickered twice, and then the harbour went dark."
        }
        Toast.makeText(this, "Previewing ${member.name}…", Toast.LENGTH_SHORT).show()
        voicePreview.previewNeuralLine(
            modelId = modelId,
            voiceId = voiceId,
            label = member.name + " · " + VoiceCatalog.label(family, voiceId),
            text = line,
            onStatus = { msg ->
                if (msg.startsWith("Preview finished") || msg.contains("failed") ||
                    msg.contains("Not enough") || msg.contains("unavailable") ||
                    msg.contains("Model not ready") || msg.contains("needs this APK")
                ) {
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                }
            }
        )
    }

    /**
     * Correct the speaker of the line the reader is on. The fix is chapter-scoped and persisted,
     * so replaying the chapter or reopening the book keeps the correction.
     */
    private fun showLineFixPicker(family: String) {
        val block = reader.currentBlock()
        if (block == null || block.charStart < 0) {
            Toast.makeText(this, "Play a dialogue line first", Toast.LENGTH_SHORT).show()
            return
        }
        val cast = try {
            NovelSpeakApp.instance.castStore.load(currentBookKey())
        } catch (t: Throwable) {
            null
        }
        val members = cast?.members
            ?.sortedWith(compareByDescending<CastMember> { it.dialogueLines }.thenBy { it.name })
            .orEmpty()
        val labels = ArrayList<String>()
        val narratorId = cast?.narratorVoiceId ?: narratorVoiceId(family)
        labels.add(
            "Narrator · " + VoiceCatalog.label(family, narratorId ?: "0")
        )
        for (member in members) {
            val voice = member.voiceId?.let { VoiceCatalog.label(family, it) } ?: "auto-assigned"
            labels.add(member.name + " · " + voice)
        }
        labels.add("Unknown · keep with narrator")

        AlertDialog.Builder(this)
            .setTitle("Who is speaking?")
            .setItems(labels.toTypedArray()) { _, which ->
                val speakerId = when (which) {
                    0 -> CastIds.NARRATOR
                    labels.size - 1 -> CastIds.UNKNOWN
                    else -> members[which - 1].id
                }
                val name = labels[which].substringBefore(" · ")
                NovelSpeakApp.instance.castStore.setLineFix(
                    currentBookKey(),
                    currentChapterKey(),
                    LineFix(block.blockIndex, block.charStart, speakerId)
                )
                reapplyStoryCast()
                Toast.makeText(this, "Line assigned to $name", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showVoicePicker(family: String, narratorId: String?, member: CastMember) {
        val voices = VoiceCatalog.forFamily(family).filter { it.id != narratorId }
        if (voices.isEmpty()) {
            Toast.makeText(this, "No character voices available", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = voices.map { it.label }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Voice for " + member.name)
            .setItems(labels) { _, which ->
                val voice = voices[which]
                NovelSpeakApp.instance.castStore.setVoice(currentBookKey(), member.id, voice.id)
                reapplyStoryCast()
                Toast.makeText(
                    this, member.name + " · " + voice.label, Toast.LENGTH_SHORT
                ).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** Rebuild the current chapter from [storyBlocks] using the persisted cast. */
    private fun reapplyStoryCast() {
        if (mangaReadingActive) return
        if (!reader.hasContent() || storyBlocks.isEmpty()) return
        val wasPlaying = reader.state().playing
        val at = reader.currentIndex()
        val title = currentChapterTitle()
        val casted = castChapter(title, storyBlocks) ?: return
        reader.setContent(title, casted)
        val safe = at.coerceIn(0, (casted.size - 1).coerceAtLeast(0))
        if (safe > 0) reader.seek(safe)
        if (wasPlaying) reader.play()
    }

    override fun onHighlight(blockIndex: Int) {
        if (currentImportId != null || mangaReadingActive) return
        if (NovelSpeakApp.instance.prefs.highlight) {
            WebExtractor.highlight(web, blockIndex)
        }
    }

    override fun onWordHighlight(blockIndex: Int, charStart: Int, charEnd: Int) {
        if (currentImportId != null || mangaReadingActive) return
        val p = NovelSpeakApp.instance.prefs
        if (!p.highlight || !p.readerWordHighlight) return
        WebExtractor.highlightWord(web, blockIndex, charStart, charEnd)
    }

    override fun onSegmentHighlight(
        blockIndex: Int,
        charStart: Int,
        charEnd: Int,
        speaker: String
    ) {
        if (currentImportId != null || mangaReadingActive) return
        val p = NovelSpeakApp.instance.prefs
        if (!p.highlight) return
        // Dialogue segments carry exact source offsets; narration keeps the whole-block mark.
        if (charStart >= 0 && charEnd > charStart) {
            WebExtractor.highlightWord(web, blockIndex, charStart, charEnd)
        }
    }

    private fun updateShield() {
        if (!::adblockView.isInitialized) return
        renderShield(shieldBlocked, shieldHidden)
    }

    /**
     * The shield is an icon with its state in the accessibility description. The old "Ad 0/122"
     * label was cryptic and cost a whole chrome row.
     */
    private fun renderShield(blocked: Int, hidden: Int) {
        shieldBlocked = blocked
        shieldHidden = hidden
        val p = NovelSpeakApp.instance.prefs
        val host = UrlTools.host(web.url ?: "") ?: ""
        val allowed = host.isNotEmpty() && AdBlocker.isSiteAllowed(host)
        val description = when {
            !p.adblockEnabled -> "Ad blocking is off. Open site settings"
            allowed -> "Ad blocking is allowed on this site. Open site settings"
            blocked > 0 || hidden > 0 ->
                "Ad blocking on. $blocked blocked, $hidden hidden on this page. Open site settings"
            else -> "Ad blocking on. No ads blocked on this page yet. Open site settings"
        }
        adblockGlyph.setGlyph(
            Glyph.SHIELD,
            when {
                !p.adblockEnabled -> Palette.MUTED
                allowed -> Palette.AMBER
                else -> Palette.ACCENT
            }
        )
        adblockView.contentDescription = description
    }

    override fun onAdBlockStats(blocked: Int, hidden: Int) {
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            if (!::adblockView.isInitialized) return@runOnUiThread
            renderShield(blocked, hidden)
        }
    }

    override fun onAdBlockElementPicked(selector: String) {
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            val label = if (selector.length > 72) selector.take(72) + "…" else selector
            Toast.makeText(this, "Hidden on this site: $label", Toast.LENGTH_SHORT).show()
            try {
                web.reload()
            } catch (t: Throwable) {
                DiagLog.exception(this, "adblock picker reload failed", t)
            }
        }
    }

    private fun updateNotificationHint() {
        if (!::notificationHint.isInitialized) return
        val state = reader.state()
        val granted = AppPermissions.notificationsGranted(this)
        val channelOn = PlaybackService.channelEnabled(this)
        val show = (!granted || !channelOn) && (state.total > 0 || state.playing)
        notificationHint.visibility = if (show) View.VISIBLE else View.GONE
        if (!show) return
        notificationHint.text = if (!granted) {
            "Playback controls hidden · Allow notifications"
        } else {
            "Playback controls muted · Open notification settings"
        }
        notificationHint.contentDescription = notificationHint.text
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == AppPermissions.REQ_NOTIFICATIONS) {
            updateNotificationHint()
            if (AppPermissions.notificationsGranted(this)) {
                PlaybackService.refresh(this)
            }
        }
    }

    override fun onBackPressed() {
        when (BackPolicy.decide(
            imported = currentImportId != null,
            editing = editingUrl,
            suggestionsShowing = ::suggestionsPopup.isInitialized && suggestionsPopup.isShowing,
            home = homeVisible,
            canGoBack = web.canGoBack()
        )) {
            // Leave the stored book instead of driving the hidden WebView's history.
            BackPolicy.Action.LEAVE_IMPORT -> showHome()
            BackPolicy.Action.EXIT_EDIT -> exitEditMode()
            BackPolicy.Action.DISMISS_SUGGESTIONS -> suggestionsPopup.dismiss()
            BackPolicy.Action.EXIT_HOME, BackPolicy.Action.EXIT_APP -> super.onBackPressed()
            BackPolicy.Action.WEB_BACK -> {
                web.goBack()
                updateNavButtons()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        try { web.onResume() } catch (t: Throwable) { }
        val returnUrl = mangaSourceUrl
        if (returnUrl != null && web.url == "about:blank") {
            mangaSourceUrl = null
            web.loadUrl(returnUrl)
        }
        updateReaderButton()
        val prefs = NovelSpeakApp.instance.prefs
        val host = UrlTools.host(web.url ?: "") ?: ""
        val site = app.novelspeak.adblock.PublicSuffixList.registrableDomain(host).ifEmpty { host }
        WebExtractor.setReader(web, prefs.readerModeForSite(site))
        applyReaderPrefs()
        updateShield()
        updateNotificationHint()
        AdBlocker.inject(web, web.url ?: "")
    }

    override fun onPause() {
        super.onPause()
        // Stop page timers while reading with the screen off; the reader and media
        // service are independent of the WebView, so playback continues.
        if (!reader.state().playing) {
            try { web.onPause() } catch (t: Throwable) { }
        }
    }

    override fun onDestroy() {
        if (::voicePreview.isInitialized) voicePreview.release()
        dismissSuggestions()
        cancelPrefetch()
        uiHandler.removeCallbacks(prefetchRunnable)
        uiHandler.removeCallbacks(sleepTick)
        reader.removeListener(this)
        AdBlocker.removeListener(this)
        if (isFinishing) {
            try {
                web.loadUrl("about:blank")
                web.destroy()
            } catch (t: Throwable) { }
        }
        super.onDestroy()
    }

    // ---- tiny design system ------------------------------------------------

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
        }

    private fun roundedStroke(
        color: Int,
        radiusDp: Int,
        strokeColor: Int,
        strokeDp: Int
    ): GradientDrawable = rounded(color, radiusDp).apply {
        setStroke(dp(strokeDp), strokeColor)
    }

    private fun oval(color: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
        }

    private fun ripple(color: Int, radiusDp: Int, oval: Boolean = false): RippleDrawable {
        val content = GradientDrawable().apply {
            setColor(color)
            if (oval) shape = GradientDrawable.OVAL else cornerRadius = dp(radiusDp).toFloat()
        }
        val mask = GradientDrawable().apply {
            setColor(Color.WHITE)
            if (oval) shape = GradientDrawable.OVAL else cornerRadius = dp(radiusDp).toFloat()
        }
        return RippleDrawable(ColorStateList.valueOf(Palette.RIPPLE), content, mask)
    }

    /** Ripple card with a 1dp border, for surfaces on the dark ink background. */
    private fun rippleStroke(color: Int, radiusDp: Int, strokeColor: Int): RippleDrawable {
        val content = roundedStroke(color, radiusDp, strokeColor, 1)
        val mask = GradientDrawable().apply {
            setColor(Color.WHITE)
            cornerRadius = dp(radiusDp).toFloat()
        }
        return RippleDrawable(ColorStateList.valueOf(Palette.RIPPLE), content, mask)
    }

    private fun textButton(
        label: String,
        primary: Boolean,
        widthDp: Int,
        heightDp: Int,
        onClick: () -> Unit
    ): TextView = TextView(this).apply {
        text = label
        textSize = 12f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gravity = Gravity.CENTER
        setTextColor(if (primary) Palette.BG else Palette.TEXT)
        background = ripple(if (primary) Palette.ACCENT else Palette.SURFACE_HIGH, 12)
        setPadding(dp(12), dp(6), dp(12), dp(6))
        minWidth = 0
        minimumHeight = dp(heightDp)
        isClickable = true
        isFocusable = true
        // Wrap height instead of a hard height: at 2x font scale the label grows and would
        // otherwise be clipped by the old fixed 32/44 dp box.
        layoutParams = LinearLayout.LayoutParams(
            if (widthDp > 0) dp(widthDp) else ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(8) }
        setOnClickListener { onClick() }
    }

    private fun iconButton(
        glyph: Glyph,
        description: String,
        sizeDp: Int,
        background: Int = Palette.SURFACE_HIGH,
        foreground: Int = Palette.TEXT,
        oval: Boolean = false,
        onClick: () -> Unit
    ): FrameLayout {
        val size = dp(sizeDp)
        val container = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(size, size).apply { marginEnd = dp(4) }
            this.background = ripple(background, sizeDp / 2, oval)
            contentDescription = description
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
        val icon = GlyphView(this, glyph, foreground)
        container.addView(
            icon,
            FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER)
        )
        icon.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        return container
    }

    companion object {
        private const val DEFAULT_URL = "https://www.royalroad.com/"
        private const val REQ_IMPORT_DOCUMENT = 1001
        private const val PREFETCH_DELAY_MS = 12_000L
        private const val PREFETCH_MIN_FREE_BYTES = 350L * 1024 * 1024

        /** Pause between a chapter's extraction and its first spoken sentence. */
        private const val AUTO_PLAY_DELAY_MS = 2500L

        /** Stop a runaway auto-advance loop (wrong next-links, redirect chains). */
        private const val MAX_AUTO_CHAPTERS = 40
    }
}

// ---- palette + drawn icons -------------------------------------------------

private enum class Glyph {
    PLAY, PAUSE, STOP, PREV, NEXT, BACK, FORWARD, RELOAD, GEAR, MENU, MORE,
    CLOSE, LOCK, GLOBE, ALERT, PLUS, MINUS, SHIELD, BOOK, MOON
}

private class GlyphView(
    context: android.content.Context,
    var glyph: Glyph,
    color: Int
) : View(context) {

    private val density = resources.displayMetrics.density
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.FILL
    }

    fun setGlyph(g: Glyph, color: Int) {
        glyph = g
        stroke.color = color
        fill.color = color
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val s = min(width, height) * 0.42f
        when (glyph) {
            Glyph.PLAY -> {
                val p = Path()
                p.moveTo(cx - s * 0.45f, cy - s)
                p.lineTo(cx + s, cy)
                p.lineTo(cx - s * 0.45f, cy + s)
                p.close()
                canvas.drawPath(p, fill)
            }
            Glyph.PAUSE -> {
                val w = s * 0.34f
                val gap = s * 0.22f
                canvas.drawRoundRect(
                    cx - gap / 2 - w, cy - s, cx - gap / 2, cy + s, w / 2, w / 2, fill
                )
                canvas.drawRoundRect(
                    cx + gap / 2, cy - s, cx + gap / 2 + w, cy + s, w / 2, w / 2, fill
                )
            }
            Glyph.STOP -> canvas.drawRoundRect(
                cx - s * 0.72f, cy - s * 0.72f, cx + s * 0.72f, cy + s * 0.72f,
                s * 0.18f, s * 0.18f, fill
            )
            Glyph.PREV -> {
                val p = Path()
                p.moveTo(cx + s * 0.55f, cy - s)
                p.lineTo(cx - s * 0.35f, cy)
                p.lineTo(cx + s * 0.55f, cy + s)
                p.close()
                canvas.drawPath(p, fill)
                canvas.drawRoundRect(
                    cx - s * 0.78f, cy - s, cx - s * 0.48f, cy + s,
                    s * 0.12f, s * 0.12f, fill
                )
            }
            Glyph.NEXT -> {
                val p = Path()
                p.moveTo(cx - s * 0.55f, cy - s)
                p.lineTo(cx + s * 0.35f, cy)
                p.lineTo(cx - s * 0.55f, cy + s)
                p.close()
                canvas.drawPath(p, fill)
                canvas.drawRoundRect(
                    cx + s * 0.48f, cy - s, cx + s * 0.78f, cy + s,
                    s * 0.12f, s * 0.12f, fill
                )
            }
            Glyph.BACK -> {
                val p = Path()
                p.moveTo(cx + s * 0.35f, cy - s * 0.8f)
                p.lineTo(cx - s * 0.45f, cy)
                p.lineTo(cx + s * 0.35f, cy + s * 0.8f)
                canvas.drawPath(p, stroke)
            }
            Glyph.FORWARD -> {
                val p = Path()
                p.moveTo(cx - s * 0.35f, cy - s * 0.8f)
                p.lineTo(cx + s * 0.45f, cy)
                p.lineTo(cx - s * 0.35f, cy + s * 0.8f)
                canvas.drawPath(p, stroke)
            }
            Glyph.RELOAD -> {
                val r = RectF(cx - s * 0.75f, cy - s * 0.75f, cx + s * 0.75f, cy + s * 0.75f)
                canvas.drawArc(r, -55f, 285f, false, stroke)
                val p = Path()
                p.moveTo(cx + s * 0.55f, cy - s * 0.95f)
                p.lineTo(cx + s * 0.05f, cy - s * 0.72f)
                p.lineTo(cx + s * 0.58f, cy - s * 0.38f)
                p.close()
                canvas.drawPath(p, fill)
            }
            Glyph.MENU -> {
                val half = s * 0.8f
                for (i in -1..1) {
                    val y = cy + i * s * 0.45f
                    canvas.drawLine(cx - half, y, cx + half, y, stroke)
                }
            }
            Glyph.GEAR -> {
                val r = s * 0.55f
                canvas.drawCircle(cx, cy, r, stroke)
                canvas.drawCircle(cx, cy, r * 0.34f, stroke)
                for (i in 0 until 8) {
                    val a = Math.toRadians((i * 45).toDouble())
                    val x1 = cx + (r * 0.85f * Math.cos(a)).toFloat()
                    val y1 = cy + (r * 0.85f * Math.sin(a)).toFloat()
                    val x2 = cx + (r * 1.18f * Math.cos(a)).toFloat()
                    val y2 = cy + (r * 1.18f * Math.sin(a)).toFloat()
                    canvas.drawLine(x1, y1, x2, y2, stroke)
                }
            }
            Glyph.MORE -> {
                for (i in -1..1) {
                    canvas.drawCircle(cx, cy + i * s * 0.58f, s * 0.14f, fill)
                }
            }
            Glyph.MOON -> {
                val crescent = Path().apply {
                    fillType = Path.FillType.EVEN_ODD
                    addOval(
                        RectF(cx - s * 0.82f, cy - s * 0.95f, cx + s * 0.82f, cy + s * 0.95f),
                        Path.Direction.CW
                    )
                    addOval(
                        RectF(cx - s * 0.18f, cy - s * 1.05f, cx + s * 1.18f, cy + s * 0.78f),
                        Path.Direction.CW
                    )
                }
                canvas.drawPath(crescent, fill)
            }
            Glyph.CLOSE -> {
                canvas.drawLine(
                    cx - s * 0.62f, cy - s * 0.62f,
                    cx + s * 0.62f, cy + s * 0.62f,
                    stroke
                )
                canvas.drawLine(
                    cx + s * 0.62f, cy - s * 0.62f,
                    cx - s * 0.62f, cy + s * 0.62f,
                    stroke
                )
            }
            Glyph.LOCK -> {
                val shackle = RectF(
                    cx - s * 0.44f,
                    cy - s * 0.88f,
                    cx + s * 0.44f,
                    cy + s * 0.38f
                )
                canvas.drawArc(shackle, 180f, 180f, false, stroke)
                canvas.drawRoundRect(
                    cx - s * 0.64f,
                    cy - s * 0.08f,
                    cx + s * 0.64f,
                    cy + s * 0.86f,
                    s * 0.16f,
                    s * 0.16f,
                    fill
                )
            }
            Glyph.GLOBE -> {
                canvas.drawCircle(cx, cy, s * 0.86f, stroke)
                canvas.drawLine(cx - s * 0.86f, cy, cx + s * 0.86f, cy, stroke)
                canvas.drawOval(
                    RectF(
                        cx - s * 0.38f,
                        cy - s * 0.86f,
                        cx + s * 0.38f,
                        cy + s * 0.86f
                    ),
                    stroke
                )
            }
            Glyph.ALERT -> {
                val p = Path()
                p.moveTo(cx, cy - s * 0.92f)
                p.lineTo(cx + s * 0.92f, cy + s * 0.76f)
                p.lineTo(cx - s * 0.92f, cy + s * 0.76f)
                p.close()
                canvas.drawPath(p, stroke)
                canvas.drawLine(cx, cy - s * 0.34f, cx, cy + s * 0.22f, stroke)
                canvas.drawCircle(cx, cy + s * 0.49f, s * 0.11f, fill)
            }
            Glyph.PLUS -> {
                canvas.drawLine(cx - s * 0.7f, cy, cx + s * 0.7f, cy, stroke)
                canvas.drawLine(cx, cy - s * 0.7f, cx, cy + s * 0.7f, stroke)
            }
            Glyph.MINUS -> canvas.drawLine(cx - s * 0.7f, cy, cx + s * 0.7f, cy, stroke)
            Glyph.SHIELD -> {
                val p = Path()
                p.moveTo(cx, cy - s * 0.95f)
                p.lineTo(cx + s * 0.72f, cy - s * 0.62f)
                p.lineTo(cx + s * 0.72f, cy + s * 0.05f)
                p.cubicTo(
                    cx + s * 0.72f, cy + s * 0.55f,
                    cx + s * 0.32f, cy + s * 0.86f,
                    cx, cy + s
                )
                p.cubicTo(
                    cx - s * 0.32f, cy + s * 0.86f,
                    cx - s * 0.72f, cy + s * 0.55f,
                    cx - s * 0.72f, cy + s * 0.05f
                )
                p.lineTo(cx - s * 0.72f, cy - s * 0.62f)
                p.close()
                canvas.drawPath(p, stroke)
            }
            Glyph.BOOK -> {
                val p = Path()
                p.moveTo(cx, cy - s * 0.55f)
                p.cubicTo(
                    cx - s * 0.35f, cy - s * 0.85f,
                    cx - s * 0.7f, cy - s * 0.85f,
                    cx - s * 0.9f, cy - s * 0.7f
                )
                p.lineTo(cx - s * 0.9f, cy + s * 0.65f)
                p.cubicTo(
                    cx - s * 0.6f, cy + s * 0.5f,
                    cx - s * 0.3f, cy + s * 0.55f,
                    cx, cy + s * 0.8f
                )
                p.cubicTo(
                    cx + s * 0.3f, cy + s * 0.55f,
                    cx + s * 0.6f, cy + s * 0.5f,
                    cx + s * 0.9f, cy + s * 0.65f
                )
                p.lineTo(cx + s * 0.9f, cy - s * 0.7f)
                p.cubicTo(
                    cx + s * 0.7f, cy - s * 0.85f,
                    cx + s * 0.35f, cy - s * 0.85f,
                    cx, cy - s * 0.55f
                )
                canvas.drawPath(p, stroke)
                canvas.drawLine(cx, cy - s * 0.55f, cx, cy + s * 0.8f, stroke)
            }
        }
    }
}
