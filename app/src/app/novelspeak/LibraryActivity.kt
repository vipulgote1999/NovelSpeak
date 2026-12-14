package app.novelspeak

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.Space
import android.widget.TextView
import android.widget.Toast
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import app.novelspeak.library.Bookmark
import app.novelspeak.library.BookmarkStore
import app.novelspeak.library.ImportedBook
import app.novelspeak.library.ImportedBookStore
import app.novelspeak.library.LibraryEntry
import app.novelspeak.library.LibraryGrid
import app.novelspeak.library.LibraryStore
import app.novelspeak.library.PrefsLibraryStorage
import app.novelspeak.library.FeedParser
import app.novelspeak.library.SeriesGrouping
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Local library screen: every chapter NovelSpeak has opened, newest first.
 *
 * Rows show title, site and progress ("42%") or "Finished". Tapping a row reopens the chapter in
 * [MainActivity] through an explicit ACTION_VIEW intent carrying [EXTRA_RESUME_SENTENCE] and
 * [EXTRA_FROM_LIBRARY]. Deleting one entry and clearing the whole library are available; clearing
 * asks for confirmation.
 *
 * Framework-only and built programmatically like [MainActivity]/[SettingsActivity] (no AndroidX,
 * no XML layouts). Data comes from [LibraryStore] over [PrefsLibraryStorage].
 */
class LibraryActivity : Activity() {

    private lateinit var store: LibraryStore
    private lateinit var bookmarks: BookmarkStore
    private lateinit var imports: ImportedBookStore
    private lateinit var list: ListView
    private lateinit var clearAction: TextView
    private lateinit var searchWrap: LinearLayout
    private lateinit var searchField: EditText
    private var query = ""
    private var filter = Filter.ALL
    private val filterButtons = LinkedHashMap<Filter, TextView>()
    private val adapter = LibraryAdapter()
    private var renderedColumns = 1

    private sealed class Row {
        data class Header(val title: String) : Row()
        data class Entry(val entry: LibraryEntry) : Row()
        data class Book(val book: ImportedBook) : Row()
        data class Mark(val mark: Bookmark) : Row()
        data class Empty(
            val message: String,
            val libraryEmpty: Boolean = false,
            val showImport: Boolean = false
        ) : Row()

        /** Two cards side by side on medium/expanded windows; [right] is null for an odd tail. */
        data class Pair(val left: Row, val right: Row?) : Row()
    }

    private inner class LibraryAdapter : BaseAdapter() {
        var rows: List<Row> = emptyList()

        override fun getCount(): Int = rows.size

        override fun getItem(position: Int): Any = rows[position]

        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = rows[position]
            val view = when (row) {
                is Row.Header -> sectionHeader(row.title)
                is Row.Entry -> entryRow(row.entry)
                is Row.Book -> importRow(row.book)
                is Row.Mark -> bookmarkRow(row.mark)
                is Row.Empty -> emptyView(row.message, row.libraryEmpty, row.showImport)
                is Row.Pair -> pairView(row.left, row.right)
            }
            // ListView owns row layout; ignore the LinearLayout margins used by the old
            // ScrollView and let the 8 dp divider provide the spacing.
            view.layoutParams = AbsListView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            return view
        }
    }

    private enum class Filter(val label: String) {
        ALL("All"),
        CHAPTERS("Chapters"),
        SERIES("Series"),
        IMPORTED("Imported"),
        FINISHED("Finished")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyWindowTheme()
        val storage = PrefsLibraryStorage(this)
        store = LibraryStore(storage)
        bookmarks = BookmarkStore(storage)
        imports = ImportedBookStore(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Palette.BG)
        }
        root.addView(buildTopBar())
        searchWrap = buildSearchBar()
        root.addView(searchWrap)

        list = ListView(this).apply {
            divider = ColorDrawable(Color.TRANSPARENT)
            dividerHeight = dp(8)
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            setPadding(dp(16), dp(4), dp(16), dp(20))
            adapter = this@LibraryActivity.adapter
        }
        root.addView(
            list,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )
        setContentView(root)
        applyInsets(root)
        applyContentWidth()
    }

    /** Center the search field and rows inside a 720 dp measure on tablets. */
    private fun applyContentWidth() {
        val pad = dp(Design.contentPadding(resources.configuration.screenWidthDp))
        if (::searchWrap.isInitialized) {
            searchWrap.setPadding(pad, dp(4), pad, dp(8))
        }
        if (::list.isInitialized) {
            list.setPadding(pad, dp(4), pad, dp(20))
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyContentWidth()
        // The manifest handles screenSize without recreating the activity, so the adapter must
        // switch between one and two columns itself when the window crosses 600 dp.
        if (LibraryGrid.columns(newConfig.screenWidthDp) != renderedColumns) render()
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    /** Keep the top bar below the status bar and the list above the navigation bar. */
    private fun applyInsets(root: View) {
        root.setOnApplyWindowInsetsListener { view, insets ->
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
            view.setPadding(0, top, 0, bottom)
            insets
        }
        root.requestApplyInsets()
    }

    private fun applyWindowTheme() {
        window.statusBarColor = Palette.BG
        window.navigationBarColor = Palette.BG
        window.setBackgroundDrawable(ColorDrawable(Palette.BG))
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = 0
    }

    private fun buildTopBar(): LinearLayout {
        // At 2x on a phone narrower than 411 dp the title and both actions cannot share a row
        // without reducing the title to "Li…". Put the actions on their own second row.
        val stackActions = resources.configuration.fontScale >= 1.5f &&
            resources.configuration.screenWidthDp < 411
        val outer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(6))
        }
        outer.addView(bar)
        val back = TextView(this).apply {
            text = "←"
            textSize = 20f
            gravity = Gravity.CENTER
            setTextColor(Palette.TEXT)
            background = ripple(Palette.SURFACE_HIGH, 24, oval = true)
            layoutParams = LinearLayout.LayoutParams(dp(Design.TOUCH_DP), dp(Design.TOUCH_DP))
            contentDescription = "Back"
            isClickable = true
            isFocusable = true
            setOnClickListener { finish() }
        }
        bar.addView(back)
        bar.addView(TextView(this).apply {
            text = "Library"
            textSize = 20f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Palette.TEXT)
            setPadding(dp(12), 0, 0, 0)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            contentDescription = "Library"
        })
        val importAction = TextView(this).apply {
            text = "Import"
            textSize = 12f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            setTextColor(Palette.ACCENT)
            background = ripple(Palette.SURFACE_HIGH, 12)
            setPadding(dp(14), 0, dp(14), 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(Design.DENSE_TOUCH_DP)
            ).apply { marginEnd = dp(6) }
            contentDescription = "Import from file"
            isClickable = true
            isFocusable = true
            setOnClickListener { openImportPicker() }
        }
        val feedAction = TextView(this).apply {
            text = "Feed"
            textSize = 12f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            setTextColor(Palette.ACCENT)
            background = ripple(Palette.SURFACE_HIGH, 12)
            setPadding(dp(14), 0, dp(14), 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(Design.DENSE_TOUCH_DP)
            ).apply { marginEnd = dp(6) }
            contentDescription = "Browse an RSS or OPDS feed"
            isClickable = true
            isFocusable = true
            setOnClickListener { showFeedDialog() }
        }
        clearAction = TextView(this).apply {
            text = "Clear"
            textSize = 12f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            setTextColor(Palette.RED)
            background = ripple(Palette.SURFACE_HIGH, 12)
            setPadding(dp(14), 0, dp(14), 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(Design.DENSE_TOUCH_DP)
            )
            contentDescription = "Clear library"
            isClickable = true
            isFocusable = true
            setOnClickListener { confirmClear() }
        }
        if (stackActions) {
            val actions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                setPadding(dp(16), 0, dp(16), dp(4))
            }
            actions.addView(importAction)
            actions.addView(feedAction)
            actions.addView(clearAction)
            outer.addView(actions)
        } else {
            bar.addView(importAction)
            bar.addView(feedAction)
            bar.addView(clearAction)
        }
        return outer
    }

    private fun buildSearchBar(): LinearLayout {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(8))
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(Palette.SURFACE_HIGH, Design.RADIUS_PILL)
            minimumHeight = dp(46)
            setPadding(dp(16), 0, dp(6), 0)
        }
        var clearButton: TextView? = null
        searchField = EditText(this).apply {
            hint = "Search library"
            textSize = 14f
            setTextColor(Palette.TEXT)
            setHintTextColor(Palette.MUTED)
            background = null
            includeFontPadding = false
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            contentDescription = "Search library"
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    query = s?.toString().orEmpty()
                    clearButton?.visibility = if (query.isEmpty()) View.GONE else View.VISIBLE
                    render()
                }
            })
        }
        box.addView(searchField)
        val clear = TextView(this).apply {
            text = "✕"
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(Palette.MUTED)
            background = ripple(Palette.SURFACE, 18, oval = true)
            layoutParams = LinearLayout.LayoutParams(dp(Design.DENSE_TOUCH_DP), dp(Design.DENSE_TOUCH_DP))
            contentDescription = "Clear search"
            isClickable = true
            isFocusable = true
            visibility = View.GONE
            setOnClickListener { searchField.setText("") }
        }
        clearButton = clear
        box.addView(clear)
        wrap.addView(box)

        val largeText = resources.configuration.fontScale >= 1.5f
        val chips = LinearLayout(this).apply {
            orientation = if (largeText) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        val chipRows = if (largeText) {
            listOf(
                LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL },
                LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            )
        } else {
            emptyList()
        }
        for ((index, f) in Filter.values().withIndex()) {
            val chip = TextView(this).apply {
                text = f.label
                textSize = 12f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                gravity = Gravity.CENTER
                setPadding(dp(14), dp(8), dp(14), dp(8))
                minimumHeight = dp(Design.DENSE_TOUCH_DP)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(8) }
                isClickable = true
                isFocusable = true
                contentDescription = "Filter: " + f.label
                setOnClickListener {
                    filter = f
                    updateFilterChips()
                    render()
                }
            }
            filterButtons[f] = chip
            if (largeText) {
                chipRows[index / 2].addView(chip)
            } else {
                chips.addView(chip)
            }
        }
        if (largeText) {
            chipRows.forEachIndexed { index, row ->
                row.setPadding(0, if (index == 0) 0 else dp(6), 0, 0)
                chips.addView(row)
            }
            wrap.addView(chips)
        } else {
            val chipScroll = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                addView(chips)
            }
            wrap.addView(chipScroll)
        }
        updateFilterChips()
        return wrap
    }

    private fun updateFilterChips() {
        for ((f, chip) in filterButtons) {
            val on = f == filter
            chip.setTextColor(if (on) Palette.BG else Palette.TEXT)
            chip.background = ripple(if (on) Palette.ACCENT else Palette.SURFACE_HIGH, 17)
            chip.isSelected = on
        }
    }

    /** Rebuilds the list from storage, applying the search query and the active filter. */
    private fun render() {
        val columns = LibraryGrid.columns(resources.configuration.screenWidthDp)
        renderedColumns = columns
        val rawEntries = try {
            store.listEntries()
        } catch (t: Throwable) {
            emptyList<LibraryEntry>()
        }
        val rawMarks = try {
            bookmarks.list()
        } catch (t: Throwable) {
            emptyList<Bookmark>()
        }
        val rawBooks = try {
            imports.list()
        } catch (t: Throwable) {
            emptyList<ImportedBook>()
        }
        val q = query.trim().lowercase()
        fun match(value: String): Boolean = q.isEmpty() || value.lowercase().contains(q)

        val filteredEntries = rawEntries.filter { entry ->
            val allowed = when (filter) {
                Filter.ALL, Filter.CHAPTERS, Filter.SERIES -> true
                Filter.IMPORTED -> false
                Filter.FINISHED -> entry.finished
            }
            allowed && (match(entry.title) || match(entry.site) || match(entry.url))
        }
        // Series shows one row per story: its most recently read chapter, which opens
        // exactly where the user left that series.
        val entries = if (filter == Filter.SERIES) {
            SeriesGrouping.group(filteredEntries).map { it.latest }
        } else {
            filteredEntries
        }
        val books = rawBooks.filter { book ->
            val allowed = when (filter) {
                Filter.ALL, Filter.IMPORTED -> true
                Filter.CHAPTERS, Filter.SERIES -> false
                Filter.FINISHED -> book.finished
            }
            allowed && (match(book.title) || match(book.author) || match(book.kind))
        }
        val marks = if (filter == Filter.ALL) {
            rawMarks.filter { match(it.snippet) || match(it.title) }
        } else {
            emptyList()
        }

        if (::searchWrap.isInitialized) {
            // Bookmarks-only libraries still need the search field.
            searchWrap.visibility =
                if (rawEntries.isEmpty() && rawBooks.isEmpty() && rawMarks.isEmpty()) {
                    View.GONE
                } else {
                    View.VISIBLE
                }
        }
        if (entries.isEmpty() && marks.isEmpty() && books.isEmpty()) {
            val noneAtAll = rawEntries.isEmpty() && rawBooks.isEmpty() && rawMarks.isEmpty()
            val importedEmpty = !noneAtAll && filter == Filter.IMPORTED && rawBooks.isEmpty()
            val finishedEmpty = !noneAtAll && filter == Filter.FINISHED &&
                entries.isEmpty() && books.isEmpty()
            val seriesEmpty = !noneAtAll && filter == Filter.SERIES &&
                entries.isEmpty() && books.isEmpty()
            clearAction.visibility = if (noneAtAll) View.GONE else View.VISIBLE
            adapter.rows = listOf(
                Row.Empty(
                    when {
                        noneAtAll -> EMPTY_TEXT
                        q.isNotEmpty() -> "No results for “" + query.trim() + "”."
                        importedEmpty -> "No imported books yet."
                        finishedEmpty -> "Nothing finished yet. Chapters you complete appear here."
                        seriesEmpty -> "No series yet. Chapters you open are grouped here by story."
                        else -> "No matches. Try a different search or filter."
                    },
                    libraryEmpty = noneAtAll,
                    showImport = importedEmpty && q.isEmpty()
                )
            )
            adapter.notifyDataSetChanged()
            return
        }
        clearAction.visibility = if (entries.isEmpty() && books.isEmpty()) View.GONE else View.VISIBLE
        val multipleSections = listOf(entries.isNotEmpty(), books.isNotEmpty(), marks.isNotEmpty())
            .count { it } > 1

        // The adapter recycles rows, so opening a 200-entry library only creates the visible
        // screen instead of 200 cards (the stress test's 250 ms frame). At 600 dp each adapter
        // row holds two cards; headers stay full width and never share a row with a card.
        val rows = ArrayList<Row>(entries.size + books.size + marks.size + 3)
        fun addCards(header: String?, cards: List<Row>) {
            if (cards.isEmpty()) return
            if (multipleSections && header != null) rows.add(Row.Header(header))
            if (columns == 1) {
                rows.addAll(cards)
            } else {
                for (pair in LibraryGrid.pairs(cards)) {
                    rows.add(Row.Pair(pair.first, pair.second))
                }
            }
        }
        addCards("CHAPTERS", entries.map { Row.Entry(it) })
        addCards("IMPORTED BOOKS", books.map { Row.Book(it) })
        addCards("BOOKMARKS", marks.map { Row.Mark(it) })
        adapter.rows = rows
        adapter.notifyDataSetChanged()
        list.setSelection(0)
    }

    /** One adapter row with two cards sharing the width, or a spacer for an odd tail. */
    private fun pairView(left: Row, right: Row?): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            isBaselineAligned = false
        }
        // WRAP_CONTENT, not MATCH_PARENT: ListView measures this row with an unspecified
        // height, and MATCH_PARENT children collapse to the 1 px spacer on an odd tail.
        val leftParams = LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
        ).apply { if (right != null) marginEnd = dp(4) }
        row.addView(cardView(left), leftParams)
        if (right != null) {
            row.addView(
                cardView(right),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { marginStart = dp(4) }
            )
        } else {
            row.addView(Space(this), LinearLayout.LayoutParams(0, 1, 1f))
        }
        return row
    }

    private fun cardView(row: Row): View = when (row) {
        is Row.Entry -> entryRow(row.entry)
        is Row.Book -> importRow(row.book)
        is Row.Mark -> bookmarkRow(row.mark)
        else -> throw IllegalArgumentException("not a library card")
    }

    /** EPUB/PDF/TXT imports: durable copies that reopen in the reader for TTS. */
    private fun importRow(book: ImportedBook): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ripple(Palette.SURFACE, 18)
            setPadding(dp(14), dp(12), dp(6), dp(12))
            isClickable = true
            isFocusable = true
            contentDescription = "Imported book, " + book.title
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
            setOnClickListener {
                val intent = Intent(this@LibraryActivity, MainActivity::class.java)
                    .putExtra(EXTRA_IMPORT_ID, book.id)
                try {
                    startActivity(intent)
                    finish()
                } catch (t: Throwable) {
                    Toast.makeText(this@LibraryActivity, "Could not open the book", Toast.LENGTH_SHORT).show()
                }
            }
        }
        card.addView(TextView(this).apply {
            text = UiText.initial(book.title)
            textSize = 18f
            typeface = Typeface.create("serif", Typeface.BOLD)
            setTextColor(Palette.ACCENT)
            gravity = Gravity.CENTER
            background = rounded(Palette.SURFACE_HIGH, 12)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(12) })
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(TextView(this).apply {
            text = book.title
            textSize = 15f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Palette.TEXT)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        val author = if (book.author.isBlank()) "" else book.author + " · "
        val state = if (book.finished) "Finished" else book.percent.toString() + "%"
        texts.addView(TextView(this).apply {
            text = author + book.kind + " · " + UiText.sentenceCount(book.sentenceCount) + " · " + state
            textSize = 12f
            setTextColor(if (book.finished) Palette.ACCENT else Palette.MUTED)
            setPadding(0, dp(3), 0, 0)
        })
        card.addView(texts)
        card.addView(TextView(this).apply {
            text = "✕"
            textSize = 17f
            gravity = Gravity.CENTER
            setTextColor(Palette.FAINT)
            background = ripple(Palette.SURFACE, 22, oval = true)
            layoutParams = LinearLayout.LayoutParams(dp(Design.TOUCH_DP), dp(Design.TOUCH_DP)).apply { marginStart = dp(6) }
            contentDescription = "Delete imported book: " + book.title
            isClickable = true
            isFocusable = true
            setOnClickListener {
                confirmDelete(
                    "Remove imported book?",
                    "\"" + book.title + "\" and its saved text will be removed from this device."
                ) {
                    imports.remove(book.id)
                    render()
                    Toast.makeText(this@LibraryActivity, "Imported book removed", Toast.LENGTH_SHORT).show()
                }
            }
        })
        return card
    }

    private fun sectionHeader(label: String): TextView = TextView(this).apply {
        text = label
        textSize = 10f
        letterSpacing = 0.12f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(Palette.MUTED)
        setPadding(dp(6), dp(12), dp(6), dp(6))
    }

    private fun bookmarkRow(mark: Bookmark): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ripple(Palette.SURFACE, 18)
            setPadding(dp(14), dp(12), dp(6), dp(12))
            isClickable = true
            isFocusable = true
            contentDescription = "Bookmark entry, " + mark.snippet.take(40)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
            setOnClickListener {
                val intent = Intent(this@LibraryActivity, MainActivity::class.java)
                    .setAction(Intent.ACTION_VIEW)
                    .setData(Uri.parse(mark.url))
                    .putExtra(EXTRA_RESUME_SENTENCE, mark.sentenceIndex)
                    .putExtra(EXTRA_FROM_LIBRARY, true)
                try {
                    startActivity(intent)
                    finish()
                } catch (t: Throwable) {
                    Toast.makeText(this@LibraryActivity, "Could not open the bookmark", Toast.LENGTH_SHORT).show()
                }
            }
        }
        card.addView(TextView(this).apply {
            text = "“"
            textSize = 22f
            typeface = Typeface.create("serif", Typeface.BOLD)
            setTextColor(Palette.ACCENT)
            gravity = Gravity.CENTER
            background = rounded(Palette.SURFACE_HIGH, 12)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(12) })
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(TextView(this).apply {
            text = "“" + mark.snippet.take(160) + "”"
            textSize = 14f
            setTextColor(Palette.TEXT)
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
        })
        texts.addView(TextView(this).apply {
            text = mark.title.ifBlank { mark.url }
            textSize = 11.5f
            setTextColor(Palette.MUTED)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(3), 0, 0)
        })
        card.addView(texts)
        card.addView(TextView(this).apply {
            text = "✕"
            textSize = 17f
            gravity = Gravity.CENTER
            setTextColor(Palette.FAINT)
            background = ripple(Palette.SURFACE, 22, oval = true)
            layoutParams = LinearLayout.LayoutParams(dp(Design.TOUCH_DP), dp(Design.TOUCH_DP)).apply { marginStart = dp(6) }
            contentDescription = "Delete bookmark: " + mark.snippet.take(40)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                confirmDelete(
                    "Remove bookmark?",
                    "The saved sentence from \"" + mark.title + "\" will be removed."
                ) {
                    bookmarks.remove(mark.url, mark.createdAt)
                    render()
                    Toast.makeText(this@LibraryActivity, "Bookmark removed", Toast.LENGTH_SHORT).show()
                }
            }
        })
        return card
    }

    /**
     * The first-run Library is a dead end no longer: it names the state and offers the two
     * actions that can fill it (browse, or import a file) instead of sending the user back to
     * the overflow menu.
     */
    private fun emptyView(
        message: String = EMPTY_TEXT,
        libraryEmpty: Boolean = false,
        showImport: Boolean = false
    ): View {
        if (showImport) {
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(24), dp(40), dp(24), dp(24))
            }
            col.addView(TextView(this).apply {
                text = "No imported books yet"
                textSize = 18f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(Palette.TEXT)
                gravity = Gravity.CENTER
            })
            col.addView(TextView(this).apply {
                text = "EPUB, PDF and text files you import appear here."
                textSize = 13f
                setTextColor(Palette.MUTED)
                gravity = Gravity.CENTER
                setPadding(0, dp(8), 0, 0)
            })
            val import = emptyAction("Import a book", primary = true) { openImportPicker() }
            import.contentDescription = "Import a book"
            col.addView(import, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(20) })
            return col
        }
        if (!libraryEmpty) {
            return TextView(this).apply {
                text = message
                textSize = 14f
                setTextColor(Palette.MUTED)
                gravity = Gravity.CENTER
                setLineSpacing(dp(4).toFloat(), 1f)
                setPadding(dp(24), dp(72), dp(24), dp(24))
            }
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(56), dp(24), dp(24))
        }
        col.addView(TextView(this).apply {
            text = "Aa"
            textSize = 26f
            typeface = Typeface.create("serif", Typeface.BOLD)
            setTextColor(Palette.ACCENT)
            gravity = Gravity.CENTER
            background = rounded(Palette.SURFACE_HIGH, 32)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(64), dp(64)))
        col.addView(TextView(this).apply {
            text = "Your library is empty"
            textSize = 20f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Palette.TEXT)
            gravity = Gravity.CENTER
            setPadding(0, dp(20), 0, 0)
        })
        col.addView(TextView(this).apply {
            text = "Chapters and imported books appear here."
            textSize = 13.5f
            setTextColor(Palette.MUTED)
            gravity = Gravity.CENTER
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(0, dp(8), 0, 0)
        })
        val browse = emptyAction("Browse a site", primary = true) { finish() }
        browse.contentDescription = "Browse a site"
        col.addView(browse, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(24) })
        val import = emptyAction("Import a book", primary = false) { openImportPicker() }
        import.contentDescription = "Import a book"
        col.addView(import, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })
        return col
    }

    private fun emptyAction(label: String, primary: Boolean, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            setTextColor(if (primary) Palette.BG else Palette.TEXT)
            background = if (primary) {
                ripple(Palette.ACCENT, 14)
            } else {
                rippleStroke(Palette.SURFACE_HIGH, 14, Palette.BORDER)
            }
            minHeight = dp(Design.TOUCH_DP)
            setPadding(dp(18), dp(12), dp(18), dp(12))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    /**
     * Library owns the picker so cancelling returns here, not to the reader. Only a chosen file
     * is handed to MainActivity (its ACTION_VIEW path already imports content documents).
     */
    // ---- RSS / OPDS feed browsing ----

    private fun showFeedDialog() {
        val input = EditText(this).apply {
            setText(NovelSpeakApp.instance.prefs.lastFeedUrl)
            hint = "https://example.com/feed.xml"
            textSize = 14f
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
            contentDescription = "Feed URL"
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        AlertDialog.Builder(this)
            .setTitle("RSS / OPDS feed")
            .setMessage("Paste a feed or catalog URL. Articles open in the reader; OPDS books download into your library.")
            .setView(input)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Browse") { _, _ ->
                var url = input.text.toString().trim()
                if (url.isNotEmpty() && !url.startsWith("http://") && !url.startsWith("https://")) {
                    url = "https://$url"
                }
                if (url.isEmpty()) return@setPositiveButton
                NovelSpeakApp.instance.prefs.lastFeedUrl = url
                loadFeed(url)
            }
            .show()
    }

    private fun loadFeed(url: String) {
        Toast.makeText(this, "Loading feed…", Toast.LENGTH_SHORT).show()
        Thread({
            val bytes = fetchBytes(url, 1_100_000)
            val items = bytes?.let { FeedParser.parse(String(it, Charsets.UTF_8), url) }.orEmpty()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (items.isEmpty()) {
                    Toast.makeText(this, "No readable feed at that address", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                val labels = items.map { item ->
                    val badge = if (item.epubUrl != null) " · EPUB" else ""
                    item.title + badge + if (item.author.isNotBlank()) "\n${item.author}" else ""
                }.toTypedArray()
                AlertDialog.Builder(this)
                    .setTitle("Feed")
                    .setItems(labels) { _, which -> openFeedItem(items[which]) }
                    .setNegativeButton("Close", null)
                    .show()
            }
        }, "ns-feed-load").start()
    }

    private fun openFeedItem(item: FeedParser.FeedItem) {
        val epub = item.epubUrl
        if (epub != null) {
            downloadOpdsBook(item, epub)
            return
        }
        val host = runCatching { URL(item.link).host }.getOrNull().orEmpty()
        openEntry(LibraryEntry(item.link, item.title, host, 0, 0, System.currentTimeMillis()))
    }

    private fun downloadOpdsBook(item: FeedParser.FeedItem, epubUrl: String) {
        Toast.makeText(this, "Downloading ${item.title.take(40)}…", Toast.LENGTH_SHORT).show()
        Thread({
            val bytes = fetchBytes(epubUrl, 64 * 1024 * 1024)
            val result = bytes?.let { EpubImporter.import(ByteArrayInputStream(it)) }
            val book = result?.book
            var savedSentences = 0
            var saveError: String? = null
            if (bytes == null) {
                saveError = "Download failed or file too large (limit 64 MB)"
            } else if (book == null) {
                saveError = result?.error?.ifBlank { "EPUB import failed" } ?: "EPUB import failed"
            } else {
                val sentences = ArrayList<String>()
                for (chapter in book.chapters) {
                    for (s in SentenceSplitter.split(
                        chapter.text, NovelSpeakApp.instance.prefs.maxSentenceChars
                    )) {
                        if (sentences.size >= 5000) break
                        sentences.add(s)
                    }
                    if (sentences.size >= 5000) break
                }
                val saved = imports.save(
                    book.title.ifBlank { item.title },
                    book.author.ifBlank { item.author },
                    "EPUB",
                    sentences
                )
                savedSentences = sentences.size
                if (saved == null) saveError = "Could not save the imported book"
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (saveError != null) {
                    Toast.makeText(this, saveError, Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(
                        this,
                        "Saved to Library · " + UiText.sentenceCount(savedSentences),
                        Toast.LENGTH_LONG
                    ).show()
                    render()
                }
            }
        }, "ns-feed-download").start()
    }

    /** Bounded foreground GET (http/https only); null on any failure or when over [capBytes]. */
    private fun fetchBytes(urlText: String, capBytes: Int): ByteArray? {
        return try {
            val connection = (URL(urlText).openConnection() as? HttpURLConnection) ?: return null
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("User-Agent", "NovelSpeak/1.8 (Android feed reader)")
            connection.setRequestProperty("Accept", "*/*")
            val code = connection.responseCode
            if (code !in 200..299) return null
            val finalProtocol = connection.url.protocol
            if (finalProtocol != "http" && finalProtocol != "https") return null
            val out = java.io.ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (out.size() + n > capBytes) return null
                    out.write(buffer, 0, n)
                }
            }
            out.toByteArray()
        } catch (t: Throwable) {
            DiagLog.exception(this, "feed fetch failed", t)
            null
        }
    }

    private fun openImportPicker() {
        try {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(
                    Intent.EXTRA_MIME_TYPES,
                    arrayOf("application/epub+zip", "application/pdf", "text/plain")
                )
            }
            startActivityForResult(intent, REQ_IMPORT_DOCUMENT)
        } catch (t: Throwable) {
            Toast.makeText(this, "Could not open the document picker", Toast.LENGTH_SHORT).show()
        }
    }

    @Deprecated("Activity result is the only API available without AndroidX")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_IMPORT_DOCUMENT || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        try {
            val mime = contentResolver.getType(uri)
            val open = Intent(this, MainActivity::class.java)
                .setAction(Intent.ACTION_VIEW)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            // setType() clears data and setData() clears type; only this call keeps both.
            if (mime.isNullOrEmpty()) open.data = uri else open.setDataAndType(uri, mime)
            startActivity(open)
        } catch (t: Throwable) {
            Toast.makeText(this, "Could not open that file", Toast.LENGTH_SHORT).show()
        }
    }

    private fun entryRow(entry: LibraryEntry): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ripple(Palette.SURFACE, 18)
            setPadding(dp(14), dp(12), dp(6), dp(12))
            isClickable = true
            isFocusable = true
            contentDescription = "Library entry, " + entry.title.ifBlank { entry.url } +
                ", " + (if (entry.finished) "finished" else entry.percent.toString() + " percent read")
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
            setOnClickListener { openEntry(entry) }
        }
        card.addView(TextView(this).apply {
            text = UiText.initial(entry.title)
            textSize = 18f
            typeface = Typeface.create("serif", Typeface.BOLD)
            setTextColor(Palette.ACCENT)
            gravity = Gravity.CENTER
            background = rounded(Palette.SURFACE_HIGH, 12)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(12) })
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f
            )
        }
        texts.addView(TextView(this).apply {
            text = entry.title.ifBlank { entry.url }
            textSize = 15f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Palette.TEXT)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        val meta = ArrayList<String>(3)
        val site = siteName(entry)
        if (site.isNotEmpty()) meta.add(site)
        meta.add(if (entry.finished) "Finished" else "${entry.percent}%")
        val updated = relativeTime(entry.updatedAt)
        if (updated.isNotEmpty()) meta.add(updated)
        texts.addView(TextView(this).apply {
            text = meta.joinToString(" · ")
            textSize = 12f
            setTextColor(if (entry.finished) Palette.ACCENT else Palette.MUTED)
            setPadding(0, dp(3), 0, 0)
        })
        if (!entry.finished && entry.percent in 1..99) {
            texts.addView(progressTrack(entry.percent))
        }
        card.addView(texts)
        card.addView(deleteButton(entry))
        return card
    }

    private fun progressTrack(percent: Int): View {
        val clamped = percent.coerceIn(0, 100)
        val track = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = rounded(Palette.SURFACE_HIGH, 2)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(3)
            ).apply {
                topMargin = dp(8)
                marginEnd = dp(10)
            }
        }
        track.addView(View(this).apply {
            background = rounded(Palette.ACCENT, 2)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, clamped / 100f)
        })
        track.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f - clamped / 100f)
        })
        return track
    }

    private fun deleteButton(entry: LibraryEntry): TextView = TextView(this).apply {
        text = "✕"
        textSize = 17f
        gravity = Gravity.CENTER
        setTextColor(Palette.FAINT)
        background = ripple(Palette.SURFACE, 22, oval = true)
        layoutParams = LinearLayout.LayoutParams(dp(Design.TOUCH_DP), dp(Design.TOUCH_DP)).apply { marginStart = dp(6) }
        contentDescription = "Delete entry: " + entry.title
        isClickable = true
        isFocusable = true
        setOnClickListener {
            confirmDelete(
                "Remove from library?",
                "\"" + entry.title + "\" and its reading position will be removed from this device."
            ) {
                store.remove(entry.url)
                render()
                Toast.makeText(this@LibraryActivity, "Removed from library", Toast.LENGTH_SHORT).show()
            }
        }
    }

    /** One destructive confirmation path for chapters, imports and bookmarks. */
    private fun confirmDelete(title: String, message: String, onDelete: () -> Unit) {
        confirmSheet(title, message, "Remove", onDelete)
    }

    /** Harbor-ink confirmation with a clearly destructive action. */
    private fun confirmSheet(
        title: String,
        message: String,
        confirmLabel: String,
        onConfirm: () -> Unit
    ) {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(Palette.SURFACE, Design.RADIUS_LG).apply {
                setStroke(dp(1), Palette.BORDER)
            }
            setPadding(dp(20), dp(12), dp(20), dp(18))
        }
        panel.addView(View(this).apply {
            background = rounded(Palette.FAINT, 2)
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
        })
        panel.addView(TextView(this).apply {
            text = title
            textSize = 18f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Palette.TEXT)
            setPadding(0, dp(14), 0, dp(6))
        })
        panel.addView(TextView(this).apply {
            text = message
            textSize = 13.5f
            setTextColor(Palette.MUTED)
            setLineSpacing(dp(3).toFloat(), 1f)
        })
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(0, dp(18), 0, 0)
        }
        actions.addView(TextView(this).apply {
            text = "Cancel"
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            setTextColor(Palette.TEXT)
            background = ripple(Palette.SURFACE_HIGH, 12)
            minHeight = dp(Design.TOUCH_DP)
            setPadding(dp(16), 0, dp(16), 0)
            isClickable = true
            isFocusable = true
            setOnClickListener { dialog.dismiss() }
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(8) })
        actions.addView(TextView(this).apply {
            text = confirmLabel
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            setTextColor(Palette.BG)
            background = ripple(Palette.RED, 12)
            minHeight = dp(Design.TOUCH_DP)
            setPadding(dp(18), 0, dp(18), 0)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                dialog.dismiss()
                onConfirm()
            }
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        panel.addView(actions)
        dialog.setContentView(panel)
        dialog.setOnShowListener {
            val window = dialog.window ?: return@setOnShowListener
            window.setLayout(
                minOf(resources.displayMetrics.widthPixels - dp(24), dp(480))
                    .coerceAtLeast(dp(280)),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            window.setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            window.setDimAmount(0.55f)
        }
        dialog.show()
    }

    /**
     * Opens the chapter in [MainActivity]. The intent is the contract MainActivity must handle:
     * ACTION_VIEW + data url + [EXTRA_RESUME_SENTENCE] + [EXTRA_FROM_LIBRARY].
     */
    private fun openEntry(entry: LibraryEntry) {
        if (entry.url.isBlank()) {
            Toast.makeText(this, "This chapter has no saved link", Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(this, MainActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .setData(Uri.parse(entry.url))
            .putExtra(EXTRA_RESUME_SENTENCE, entry.sentenceIndex)
            .putExtra(EXTRA_FROM_LIBRARY, true)
        try {
            startActivity(intent)
            finish()
        } catch (t: Throwable) {
            Toast.makeText(this, "Could not open the chapter", Toast.LENGTH_SHORT).show()
        }
    }

    private fun confirmClear() {
        confirmSheet(
            "Clear library?",
            "This removes all saved chapters and reading positions from this device.",
            "Clear"
        ) {
            store.clear()
            imports.clear()
            render()
            Toast.makeText(this, "Library cleared", Toast.LENGTH_SHORT).show()
        }
    }

    /** Prefer the stored site label; fall back to the url host for entries saved by other code. */
    private fun siteName(entry: LibraryEntry): String {
        if (entry.site.isNotBlank()) return entry.site
        return try {
            Uri.parse(entry.url).host ?: ""
        } catch (t: Throwable) {
            ""
        }
    }

    private fun relativeTime(updatedAt: Long): String {
        if (updatedAt <= 0L) return ""
        val delta = System.currentTimeMillis() - updatedAt
        return when {
            delta < MINUTE_MS -> "just now"
            delta < HOUR_MS -> "${delta / MINUTE_MS} min ago"
            delta < DAY_MS -> "${delta / HOUR_MS} h ago"
            delta < WEEK_MS -> "${delta / DAY_MS} d ago"
            else -> SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(updatedAt))
        }
    }

    // ---- small design system (same constants as MainActivity/SettingsActivity) ----

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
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

    private fun rippleStroke(color: Int, radiusDp: Int, strokeColor: Int): RippleDrawable {
        val content = rounded(color, radiusDp).apply { setStroke(dp(1), strokeColor) }
        val mask = GradientDrawable().apply {
            setColor(Color.WHITE)
            cornerRadius = dp(radiusDp).toFloat()
        }
        return RippleDrawable(ColorStateList.valueOf(Palette.RIPPLE), content, mask)
    }

    companion object {
        /** Extra: sentence index MainActivity should seek to after extraction. */
        const val EXTRA_RESUME_SENTENCE = "resumeSentence"

        /** Extra: true when the launch came from this library screen. */
        const val EXTRA_FROM_LIBRARY = "fromLibrary"

        /** Extra: true when playback should start as soon as extraction finishes (Android Auto). */
        const val EXTRA_AUTO_PLAY = "autoPlay"

        /** Extra: id of a stored import (EPUB/PDF/text) to open in the reader. */
        const val EXTRA_IMPORT_ID = "importId"

        private const val REQ_IMPORT_DOCUMENT = 1002

        /** Shown when no chapter has been opened and no book imported yet. */
        const val EMPTY_TEXT = "Chapters and imported books appear here."

        private const val MINUTE_MS = 60_000L
        private const val HOUR_MS = 60 * MINUTE_MS
        private const val DAY_MS = 24 * HOUR_MS
        private const val WEEK_MS = 7 * DAY_MS
    }
}

