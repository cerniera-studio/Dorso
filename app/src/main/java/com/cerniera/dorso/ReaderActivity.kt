package com.cerniera.dorso

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.window.java.layout.WindowInfoTrackerCallbackAdapter
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowLayoutInfo
import com.cerniera.kit.Card
import com.cerniera.kit.eyebrow
import com.cerniera.kit.Crash
import com.cerniera.kit.Kit
import com.cerniera.kit.pressable
import com.cerniera.kit.px
import com.cerniera.kit.Row
import com.cerniera.kit.Sheet
import com.cerniera.kit.Toggle
import com.cerniera.kit.rounded
import com.cerniera.kit.text
import com.cerniera.kit.withAlpha

/**
 * The reader: the spread full screen, the bars out of the way (a swipe from the edge brings them
 * back), the crease read from Jetpack WindowManager and the camera hole from the display cut-out.
 *
 * Giulietta's trim: pull the ribbon at the head of the spine (or tap it, or the top edge) and a slim
 * bar comes down with type size, paper, marks, settings and the shelf, then rises after 3.2 s untouched.
 */
class ReaderActivity : Activity() {
    private lateinit var reader: ReaderView
    private lateinit var trim: android.widget.HorizontalScrollView
    private lateinit var trimRow: LinearLayout
    /** The selection's bar: look it up, search it, mark it, copy it. */
    private lateinit var bar: LinearLayout
    private lateinit var root: FrameLayout
    /** Postille: the slip beside a link's number, saying where it goes (31 Dec 2026). */
    private lateinit var slip: LinearLayout
    /** The ribbon marker at the head of the spine: pull it, or tap it, for the trim. */
    private lateinit var ribbon: Ribbon
    private var article: Article? = null
    /** Zibaldone, when the book open is the commonplace book (17 Dec 2026), and when it was last set. */
    private var book: Zibaldone.Book? = null
    private var bookStamp = 0L
    /** Opened from a passage in Zibaldone: the spine and Back return to the commonplace book. */
    private var fromBook = false
    private var tracker: WindowInfoTrackerCallbackAdapter? = null
    private val onLayout = androidx.core.util.Consumer<WindowLayoutInfo> { info -> posture(info) }
    private val hideTrim = Runnable { showTrim(false) }

    private var backCallback: OnBackInvokedCallback? = null

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        if (Crash.show(this, "Dorso")) return
        Stock.load(this); Stock.apply(this)
        window.setDecorFitsSystemWindows(false)
        @Suppress("DEPRECATION")      // Android 15 and later leave the bars clear by themselves; 12 to 14 need telling
        run { window.statusBarColor = 0; window.navigationBarColor = 0 }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            backCallback = OnBackInvokedCallback { back() }.also {
                onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, it)
            }
        }
        val id = intent.getStringExtra(EXTRA_ID)
        val a = if (id == Zibaldone.ID) Zibaldone.book(this).also { book = it; bookStamp = Zibaldone.stamp(this) }.article
            else id?.let { Store.get(this, it) } ?: run { finish(); return }
        fromBook = intent.getBooleanExtra(EXTRA_FROM_BOOK, false)
        // A passage opened from Zibaldone: the book opens at its line
        val at = intent.getIntExtra(EXTRA_AT, -1)
        if (at >= 0 && book == null) a.offset = at
        article = a
        a.openedAt = System.currentTimeMillis(); keep(a)
        Nightstand.seatFrom(this, intent)

        paper = Paper(this).apply { on = prefs().getBoolean("sound", true) }
        reader = ReaderView(this).apply {
            typeStep = prefs().getInt("type", 2)
            paper = this@ReaderActivity.paper
            tapTurns = prefs().getBoolean("tapTurns", false)
            onMoved = { off, p -> article?.let { it.offset = off; it.progress = p; keep(it) } }
            onTopEdge = { showTrim(true) }
            onSpine = { back() }
            onMiddle = { showTrim(trim.visibility != View.VISIBLE) }
            onMarks = { article?.let { keep(it) } }
            // Every mark made or rubbed out is copied into Zibaldone as it stands
            onNotes = { article?.let { keep(it); if (book == null) runCatching { Zibaldone.sync(this@ReaderActivity, it) } } }
            onSelection = { sel -> showBar(sel) }
            onLink = { l -> showLink(l) }
            onShape = { placeRibbon() }
            onCover = { article?.let { keep(it) } }
            onShutTap = { hint() }
            canFold = book == null
        }
        trimRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = rounded(Kit.RAISED, px(22).toFloat(), Kit.HAIRLINE, px(1))
            setPadding(px(6), px(4), px(6), px(4))
            addView(button("A−") { size(-1) })
            addView(button("A+") { size(1) })
            addView(button("Paper") { showPaper() })
            addView(if (book != null) button("Sources") { showSources() } else button("Marks") { showMarks() })
            addView(button("Settings") { showSettings() })
            addView(button("Shelf") { shelf() })
        }
        // In a narrow window the trim scrolls sideways rather than losing its ends
        trim = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = false; setPadding(px(10), px(8), px(10), px(12))
            visibility = View.GONE
            addView(trimRow)
        }
        trimRow.elevation = px(6).toFloat()
        bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(px(4), px(2), px(4), px(2))
            elevation = px(8).toFloat()
            visibility = View.GONE
        }
        slip = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(16), px(14), px(12), px(8))
            elevation = px(10).toFloat()
            isClickable = true        // a tap on it is its own, never the page's beneath
            visibility = View.GONE
        }
        val root = FrameLayout(this)
        root.addView(reader, FrameLayout.LayoutParams(-1, -1))
        ribbon = Ribbon(this, resources.displayMetrics.density).apply {
            contentDescription = "Reading tools"
            visibility = View.GONE
            onTap = { showTrim(trim.visibility != View.VISIBLE || trim.alpha < 1f) }
            onPull = { k -> pullTrim(k) }
            onLet = { open -> showTrim(open) }
        }
        // The ribbon beneath the trim: when the trim comes down it lies over the ribbon's head
        root.addView(ribbon, FrameLayout.LayoutParams(px(60), px(70), Gravity.TOP or Gravity.START))
        root.addView(trim, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = px(6) })
        root.addView(bar, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START))
        root.addView(slip, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START))
        this.root = root
        shutHint = text(SHUT_HINT, 10.5f, Kit.Fixed.IVORY, 500).apply {
            letterSpacing = .2f; gravity = Gravity.CENTER
            setPadding(px(16), px(9), px(16), px(9))
            background = rounded(withAlpha(0x000000, .55f), px(18).toFloat())
            alpha = 0f; maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
        }
        root.addView(shutHint, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { setMargins(px(16), 0, px(16), px(28)) })
        root.setOnApplyWindowInsetsListener { _, insets ->
            val cut = insets.displayCutout?.boundingRects.orEmpty()
            reader.setCutouts(cut.map { Rect(it) })
            (trim.layoutParams as FrameLayout.LayoutParams).topMargin = px(6) + (insets.displayCutout?.safeInsetTop ?: 0)
            insets
        }
        setContentView(root)
        // For the emulator walk: photograph the back swing (debug builds only)
        if (BuildConfig.DEBUG) {
            frames = object : android.content.BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) { reader.swingFrames(filesDir) }
            }
            registerReceiver(frames, android.content.IntentFilter("com.cerniera.dorso.SWING_FRAMES"), Context.RECEIVER_EXPORTED)
        }
        // Only once the window has its content: before that the decor view doesn't exist yet
        window.insetsController?.let {
            it.hide(WindowInsets.Type.systemBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        reader.show(a, intent.getIntExtra("plate", -1))
        if (at >= 0 && book == null) {
            val end = intent.getIntExtra(EXTRA_END, at)
            if (end > at) root.post { reader.beckon(at, end) }
        }
    }

    /** Saves where you are: a read in the shelf's store, Zibaldone in its own few preferences. */
    private fun keep(a: Article) { if (book != null) Zibaldone.remember(this, a) else Store.put(this, a) }

    private lateinit var paper: Paper
    private lateinit var shutHint: TextView

    /** On the shut book: unfold to read, swipe for another cover. Or a word on something just done. Rises, waits, sinks. */
    private fun hint(words: String = SHUT_HINT) {
        shutHint.text = words
        shutHint.animate().cancel()
        shutHint.translationY = px(10).toFloat()
        shutHint.animate().setStartDelay(0).alpha(1f).translationY(0f).setDuration(Kit.SETTLE).setInterpolator(Kit.ease).withEndAction {
            shutHint.animate().alpha(0f).setStartDelay(2400).setDuration(Kit.GLIDE).start()
        }.start()
    }

    private var frames: android.content.BroadcastReceiver? = null

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            backCallback?.let { runCatching { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) } }
            backCallback = null
        }
        frames?.let { runCatching { unregisterReceiver(it) } }
        if (::paper.isInitialized) paper.release()
        super.onDestroy()
    }

    /** The folded pages, each with its opening words; tap one to turn to it. */
    private fun showMarks() {
        val a = article ?: return
        Sheet.show(this, "Marks") { sh ->
            if (a.marks.isEmpty() && a.notes.isEmpty() && reader.refs.isEmpty() && !canBringLinks(a)) {
                sh.body.addView(text("Nothing marked yet. Take a page's top corner and fold it down to mark the page; tap the fold to smooth it out. Press and hold a word to select it, then highlight or underline the passage.", 14.5f, Kit.MUTED).apply { setLineSpacing(0f, 1.3f) })
                return@show
            }
            if (a.marks.isNotEmpty()) {
                sh.body.addView(eyebrow("Folded pages"), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(8) })
                val card = Card(this)
                for (m in a.marks) {
                    val words = reader.wordsAt(m.offset)
                    val pct = (100 * reader.fractionAt(m.offset)).toInt()
                    card.row(Row(this, words, "$pct% of the way in", null) { sh.dismiss(); reader.goTo(m.offset) })
                }
                sh.body.addView(card)
            }
            if (a.notes.isNotEmpty()) {
                sh.body.addView(eyebrow("Highlights and underlines"), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(8); topMargin = if (a.marks.isEmpty()) 0 else px(22) })
                val card = Card(this)
                for (n in a.notes) {
                    val pct = (100 * reader.fractionAt(n.start)).toInt()
                    val kind = if (n.kind == Note.HIGHLIGHT) "Highlighted" else "Underlined"
                    card.row(Row(this, "“" + reader.passage(n.start, n.end, 140) + "”", "$kind · $pct% of the way in", null) { sh.dismiss(); reader.goTo(n.start) })
                }
                sh.body.addView(card)
            }
            // Postille: the read's links, numbered as in its margin; or, saved before they were kept, a way to have them back
            if (reader.refs.isNotEmpty() || canBringLinks(a)) {
                sh.body.addView(eyebrow("Links"), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(8); topMargin = if (a.marks.isEmpty() && a.notes.isEmpty()) 0 else px(22) })
                val card = Card(this)
                if (reader.refs.isEmpty()) card.row(Row(this, "Bring back its links", "Saved before Dorso kept them. Fetches the page once; your place and marks stay.", null) { sh.dismiss(); bringLinks() })
                reader.refs.forEachIndexed { i, r ->
                    card.row(Row(this, "${r.n}  ·  ${r.words}", Postille.parts(r.url).first, null) { sh.dismiss(); reader.goToLink(i) })
                }
                sh.body.addView(card)
            }
        }
    }

    // ---- Postille: where a link goes, and what to do with it (31 Dec 2026)

    /** The note open beside the page, the links being fetched, and what each fetch came to. */
    private var openLink: ReaderView.OpenLink? = null
    private val fetching = HashSet<String>()
    private val said = HashMap<String, String>()
    /** Reads shelved from here, by the link that led to them (it may have led on to another address). */
    private val shelved = HashMap<String, String>()

    private fun shelvedFrom(url: String): Article? =
        shelved[url]?.let { Store.get(this, it) } ?: Shelving.onShelf(this, url)

    /**
     * The slip beside a number: the site in full, so you see whose page it is, the rest of the address
     * beneath, and three things to do with it. It lies under the link's own words, or over them where
     * the foot of the page leaves no room, and never on them.
     */
    private fun showLink(l: ReaderView.OpenLink?) {
        val was = openLink?.ref?.n
        openLink = l
        if (l == null) {
            if (slip.visibility == View.VISIBLE) slip.animate().alpha(0f).setDuration(Kit.QUICK).withEndAction { slip.visibility = View.GONE }.start()
            return
        }
        showTrim(false)
        val url = l.ref.url
        val (site, rest) = Postille.parts(url)
        slip.removeAllViews()
        slip.background = rounded(Kit.RAISED, px(22).toFloat(), Kit.HAIRLINE, px(1))
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; isBaselineAligned = true }
        head.addView(text("${l.ref.n}", 13f, Kit.CHAMPAGNE, 600).apply { letterSpacing = .06f }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = px(10) })
        head.addView(text(site, 17f, Kit.INK, 500).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.START }, LinearLayout.LayoutParams(0, -2, 1f))
        slip.addView(head, LinearLayout.LayoutParams(-1, -2).apply { marginEnd = px(8) })
        if (rest.isNotEmpty()) slip.addView(text(rest, 13f, Kit.MUTED).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END; setLineSpacing(0f, 1.2f) },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(3); marginEnd = px(8) })
        val have = shelvedFrom(url)
        val state = if (url in fetching) said[url] ?: "Fetching the page…" else said[url] ?: have?.let { "On the shelf · ${it.minutes} min" }
        if (state != null) slip.addView(text(state, 13f, Kit.CHAMPAGNE, 500), LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(8); marginEnd = px(8) })
        val acts = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun act(label: String, says: String, lead: Boolean = false, onTap: (TextView) -> Unit) = acts.addView(text(label, 15f, if (lead) Kit.GROUND else Kit.INK, 500).apply {
            gravity = Gravity.CENTER; minHeight = px(48); minWidth = px(64); maxLines = 1
            setPadding(px(10), px(8), px(10), px(8))
            // The drawn pill is slimmer than its 48 dp of reach
            if (lead) background = android.graphics.drawable.InsetDrawable(rounded(Kit.CHAMPAGNE, px(20).toFloat()), 0, px(4), 0, px(4))
            contentDescription = says
            pressable()
            setOnClickListener { onTap(this) }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        when {
            url in fetching -> act("Shelving…", "Shelving this page") {}
            // Opened over this read, so Back returns to the line you left
            have != null -> act("Read", "Read it in Dorso", lead = true) { reader.closeLink(); open(this, have.id, -1, -1, fromBook = true) }
            else -> act("Shelve", "Put this page on Dorso's shelf", lead = true) { shelve(url) }
        }
        act("Open", "Open $site") {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)) }
                .onSuccess { reader.closeLink() }
                .onFailure { said[url] = "No app on this phone opens it"; showLink(openLink) }
        }
        act("Copy", "Copy the address") { b ->
            getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(android.content.ClipData.newPlainText("Link", url))
            b.text = "Copied"
        }
        slip.addView(acts, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(8) })
        val m = px(12)
        // Under the text, clear of the margin, so the numbers beside it can still be reached
        val w = minOf(l.box.width().toInt(), px(320)).coerceAtLeast(minOf(px(220), root.width - 2 * m))
        slip.layoutParams = (slip.layoutParams as FrameLayout.LayoutParams).apply { width = w }
        slip.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        val h = slip.measuredHeight
        // On its number's side of the page, where the finger already is
        slip.translationX = (if (l.left) l.box.left else l.box.right - w).coerceIn(m.toFloat(), (root.width - w - m).coerceAtLeast(m).toFloat())
        val below = l.box.bottom + px(8)
        slip.translationY = (if (below + h <= root.height - m) below else l.box.top - h - px(8)).coerceIn(m.toFloat(), (root.height - h - m).coerceAtLeast(m).toFloat())
        if (slip.visibility != View.VISIBLE || was != l.ref.n) {
            slip.animate().cancel()
            slip.visibility = View.VISIBLE; slip.alpha = 0f; slip.scaleX = .96f; slip.scaleY = .96f
            slip.pivotX = if (l.left) 0f else w.toFloat(); slip.pivotY = if (below + h <= root.height - m) 0f else h.toFloat()
        }
        slip.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(Kit.QUICK).setInterpolator(Kit.ease).withEndAction(null).start()
    }

    /** Fetches a link's page onto the shelf while you read on; the slip, or a word at the foot, says how it went. */
    private fun shelve(url: String) {
        if (!fetching.add(url)) return
        said.remove(url)
        fun show() { openLink?.takeIf { it.ref.url == url }?.let { showLink(it) } }
        show()
        // Only secure pages are fetched; nearly every old address answers at its secure one
        Shelving.fetch(applicationContext, url.replaceFirst(Regex("^http://"), "https://"), null, once = true,
            onPictures = { said[url] = "Fetching the pictures…"; if (!isDestroyed) show() }) { o ->
            fetching.remove(url); said.remove(url)
            val a = o.article
            when {
                a == null -> said[url] = o.problem ?: "Couldn't read that page."
                o.teaser -> { shelved[url] = a.id; said[url] = "On the shelf as a preview: only ${o.words} words came through" }
                else -> shelved[url] = a.id
            }
            if (isFinishing || isDestroyed) return@fetch
            if (openLink?.ref?.url == url) show()
            else hint(if (a == null) "COULDN'T SHELVE ${Postille.parts(url).first.uppercase()}" else "ON THE SHELF  ·  ${a.title.uppercase()}")
        }
    }

    /** A read from the web, saved before its links were kept. */
    private fun canBringLinks(a: Article) = book == null && !a.linked && a.url.startsWith("http")

    /** Fetches such a read's page once more, only for its links: the text, your place and your marks stay as they are. */
    private fun bringLinks() {
        val id = article?.id ?: return
        hint("FETCHING ITS LINKS")
        Shelving.links(applicationContext, article ?: return) { blocks, whole, problem ->
            val a = article
            if (isFinishing || isDestroyed || a == null || a.id != id) return@links
            if (blocks == null) { hint((problem ?: "Couldn't read that page.").uppercase()); return@links }
            val now = a.copy(blocks = Postille.restore(a.blocks, blocks), linked = whole, offset = reader.currentOffset())
            article = now
            keep(now); reader.show(now)
            val n = reader.refs.size
            hint(when (n) { 0 -> if (whole) "NO LINKS IN THIS ONE" else "ONLY A PREVIEW CAME THROUGH, WITH NO LINKS"; 1 -> "ITS LINK IS BACK IN THE MARGIN"; else -> "ITS $n LINKS ARE BACK IN THE MARGIN" })
        }
    }

    // ---- Zibaldone

    /** The reads the commonplace book's passages came from, each with how many; tap one to turn to its section. */
    private fun showSources() {
        val b = book ?: return
        Sheet.show(this, "Sources") { sh ->
            if (b.sections.isEmpty()) {
                sh.body.addView(text("Nothing gathered yet. Highlight or underline a passage in any read and it is copied into Zibaldone with where it came from. It stays even after the read has left the shelf.", 14.5f, Kit.MUTED).apply { setLineSpacing(0f, 1.3f) })
                return@show
            }
            val card = Card(this)
            b.sections.forEachIndexed { k, g ->
                val p0 = g.first()
                val sub = listOfNotNull("${g.size} passage${if (g.size == 1) "" else "s"}", p0.site.takeIf { it.isNotBlank() }, if (p0.gone) "off the shelf" else null).joinToString(" · ")
                card.row(Row(this, p0.title, sub, null) { sh.dismiss(); reader.sections.getOrNull(k)?.let { reader.goTo(it.first) } })
            }
            sh.body.addView(card)
        }
    }

    /** Takes a passage out of the book: a kept one for good, a live one rubbed out of its read too. */
    private fun removePassage(p: Zibaldone.Passage) {
        val words = if (p.gone) "Take this passage out of Zibaldone for good? Its read has left the shelf, so nothing else holds it."
            else "Take this passage out of Zibaldone? Its marks in “${p.title}” are rubbed out too: Zibaldone holds every passage you mark."
        Sheet.show(this, "Remove the passage", action = "Remove" to { sh: Sheet ->
            if (p.gone) Zibaldone.forget(this, p.id) else Zibaldone.rubOut(this, p)
            sh.dismiss(); refreshBook()
        }) { sh -> sh.body.addView(text(words, 14.5f, Kit.MUTED).apply { setLineSpacing(0f, 1.3f) }) }
    }

    /** A kept passage's read, shared to Dorso again: its passages go back onto its pages. */
    private fun fetchAgain(p: Zibaldone.Passage) {
        Sheet.show(this, p.title, action = "Fetch it" to { sh: Sheet ->
            sh.dismiss()
            startActivity(Intent(this, MainActivity::class.java).setAction(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, p.url).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            finish()
        }) { sh -> sh.body.addView(text("This read has left the shelf. Fetch it again? Every passage you kept from it goes back onto its pages, marked as before.", 14.5f, Kit.MUTED).apply { setLineSpacing(0f, 1.3f) }) }
    }

    /** Sets the commonplace book again (a passage came or went), keeping your place. */
    private fun refreshBook() {
        if (book == null) return
        val at = reader.currentOffset()
        val b = Zibaldone.book(this)
        book = b; bookStamp = Zibaldone.stamp(this)
        b.article.offset = at
        article = b.article
        reader.show(b.article)
    }

    private fun prefs() = getSharedPreferences("dorso", Context.MODE_PRIVATE)

    // ---- Paper

    /** The paper the book is printed on: night, sepia, white, or the phone's light. */
    private fun showPaper() = Options.paper(this) { setStock() }

    /** Sets the page in the chosen stock, keeping your place, and repaints the trim to match. */
    private fun setStock() {
        val wasDark = Kit.dark
        Stock.apply(this)
        article?.let { it.offset = reader.currentOffset(); reader.show(it) }
        if (wasDark != Kit.dark) paintTrim()
        if (::ribbon.isInitialized) ribbon.invalidate()
    }

    private fun paintTrim() {
        trimRow.background = rounded(Kit.RAISED, px(22).toFloat(), Kit.HAIRLINE, px(1))
        for (i in 0 until trimRow.childCount) (trimRow.getChildAt(i) as? TextView)?.setTextColor(Kit.INK)
    }

    // ---- The selection

    private var selection: ReaderView.Selection? = null

    /**
     * The bar over a selection: Define (one word), Search, Highlight, Underline, Copy. Marks already
     * on the passage are shown lit (tap to rub that one out), and Remove rubs out every mark in it.
     */
    private fun showBar(sel: ReaderView.Selection?) {
        selection = sel
        if (sel == null) {
            if (bar.visibility == View.VISIBLE) bar.animate().alpha(0f).setDuration(Kit.QUICK).withEndAction { bar.visibility = View.GONE }.start()
            return
        }
        showTrim(false)
        bar.removeAllViews()
        bar.background = rounded(Kit.RAISED, px(22).toFloat(), Kit.HAIRLINE, px(1))
        fun add(label: String, on: Boolean = false, onTap: () -> Unit) = bar.addView(text(label, 14.5f, if (on) Kit.GROUND else Kit.INK, 500).apply {
            setPadding(px(14), px(9), px(14), px(9))
            // A mark already on the passage is shown lit; tapping it rubs it out
            if (on) background = rounded(Stock.ACCENT, px(18).toFloat())
            pressable()
            setOnClickListener { onTap() }
        }, LinearLayout.LayoutParams(-2, -2).apply { setMargins(px(2), px(2), px(2), px(2)) })
        fun copy(t: String) {
            getSystemService(android.content.ClipboardManager::class.java)
                ?.setPrimaryClip(android.content.ClipData.newPlainText("Dorso", t))
            reader.clearSelection()
        }
        val b = book
        val entry = b?.let { reader.entryAt(sel.start).takeIf { it >= 0 } ?: reader.entryAt((sel.start + sel.end) / 2) } ?: -1
        val p = if (b != null && entry >= 0) b.passages.getOrNull(entry) else null
        if (b != null) {
            // Zibaldone: a passage opens at its line in its read, goes out with its source, or comes out of the book
            if (p != null) {
                if (!p.gone) add("Open") { reader.clearSelection(); open(this, p.read, p.start, p.end, fromBook = true) }
                else if (p.url.startsWith("http")) add("Fetch again") { reader.clearSelection(); fetchAgain(p) }
                if (Lookup.isWord(sel.text)) add("Define") { define(sel.text); reader.clearSelection() }
                add("Share") { reader.clearSelection(); Zibaldone.share(this, p) }
                add("Copy") { copy(Zibaldone.shared(p)) }
                add("Remove") { reader.clearSelection(); removePassage(p) }
            } else {
                if (Lookup.isWord(sel.text)) add("Define") { define(sel.text); reader.clearSelection() }
                add("Search") { search(sel.text); reader.clearSelection() }
                add("Copy") { copy(sel.text) }
            }
        } else {
            if (Lookup.isWord(sel.text)) add("Define") { define(sel.text); reader.clearSelection() }
            add("Search") { search(sel.text); reader.clearSelection() }
            add("Highlight", Note.HIGHLIGHT in sel.kinds) { reader.toggle(Note.HIGHLIGHT) }
            add("Underline", Note.UNDERLINE in sel.kinds) { reader.toggle(Note.UNDERLINE) }
            if (sel.kinds.isNotEmpty()) add("Remove") { reader.erase(null) }
            add("Copy") { copy(sel.text) }
        }
        // Above the selection if there's room, else beneath its handles; never off the window
        bar.measure(View.MeasureSpec.makeMeasureSpec(root.width, View.MeasureSpec.AT_MOST), View.MeasureSpec.UNSPECIFIED)
        val bw = bar.measuredWidth; val bh = bar.measuredHeight
        val m = px(12).toFloat()
        val x = (sel.box.centerX() - bw / 2f).coerceIn(m, (root.width - bw - m).coerceAtLeast(m))
        var y = sel.box.top - bh - px(12)
        if (y < m + px(24)) y = sel.box.bottom + px(40)
        bar.translationX = x; bar.translationY = y.coerceAtMost(root.height - bh - m)
        if (bar.visibility != View.VISIBLE) { bar.visibility = View.VISIBLE; bar.alpha = 0f; bar.scaleX = .96f; bar.scaleY = .96f }
        bar.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(Kit.QUICK).setInterpolator(Kit.ease).start()
    }

    private fun search(q: String) {
        val web = Intent(Intent.ACTION_WEB_SEARCH).putExtra(android.app.SearchManager.QUERY, q)
        runCatching { startActivity(web) }.onFailure {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.google.com/search?q=" + android.net.Uri.encode(q)))) }
        }
    }

    /** What a word means, on a sheet over the page, so you never leave the book; the web is one tap further. */
    private fun define(selected: String) {
        val word = Lookup.headword(selected)
        Sheet.show(this, word, action = "Search" to { sh -> sh.dismiss(); search("define $word") }) { sh ->
            val wait = text("Looking it up…", 14.5f, Kit.MUTED)
            sh.body.addView(wait)
            Thread {
                val got = runCatching { Lookup.define(selected) }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    sh.body.removeView(wait)
                    val entry = got.getOrNull()
                    if (entry == null) {
                        val why = if (got.isFailure) "The dictionary couldn't be reached. Search the web for it instead?" else "No entry for “$word” in the dictionary. It may be a name, or too new; Search looks further."
                        sh.body.addView(text(why, 14.5f, Kit.MUTED).apply { setLineSpacing(0f, 1.3f) })
                        return@runOnUiThread
                    }
                    entry.phonetic?.let { sh.body.addView(text(it, 15f, Kit.MUTED), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(14) }) }
                    for ((k, sense) in entry.senses.withIndex()) {
                        sh.body.addView(eyebrow(sense.partOfSpeech), LinearLayout.LayoutParams(-1, -2).apply { topMargin = if (k == 0) 0 else px(18); bottomMargin = px(6) })
                        for ((i, d) in sense.definitions.withIndex()) {
                            val line = android.text.SpannableStringBuilder("${i + 1}.  ").append(d.first)
                            d.second?.let { ex ->
                                val s0 = line.length
                                line.append("\n“").append(ex).append("”")
                                line.setSpan(android.text.style.ForegroundColorSpan(Kit.MUTED), s0, line.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                            }
                            sh.body.addView(text(line, 15.5f, Kit.INK).apply { setLineSpacing(0f, 1.3f) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(8) })
                        }
                    }
                    sh.body.addView(text("Wiktionary, via the Free Dictionary API", 11.5f, Kit.MUTED), LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(20) })
                }
            }.start()
        }
    }

    private fun button(label: String, onTap: (View) -> Unit) = text(label, 15f, Kit.INK, 500).apply {
        setPadding(px(18), px(10), px(18), px(10))
        pressable()
        setOnClickListener { onTap(it); poke() }
    }

    private fun size(d: Int) {
        reader.typeStep = reader.typeStep + d
        prefs().edit().putInt("type", reader.typeStep).apply()
        article?.let { it.offset = reader.currentOffset(); keep(it) }
    }

    private fun showTrim(on: Boolean) {
        trim.removeCallbacks(hideTrim)
        if (on && ::bar.isInitialized && reader.hasSelection) reader.clearSelection()
        if (on) reader.closeLink()
        val far = -(trim.height.takeIf { it > 0 } ?: px(64)).toFloat()
        if (on) {
            if (trim.visibility != View.VISIBLE) { trim.visibility = View.VISIBLE; trim.alpha = 0f; trim.translationY = far }
            trim.animate().alpha(1f).translationY(0f).setDuration(Kit.SETTLE).setInterpolator(Kit.ease).start()
            ribbonTo(1f)
            poke()
        } else if (trim.visibility == View.VISIBLE) {
            trim.animate().alpha(0f).translationY(far).setDuration(Kit.QUICK).setInterpolator(Kit.ease)
                .withEndAction { trim.visibility = View.GONE }.start()
            ribbonTo(0f)
        }
    }

    /** The ribbon pulled [k] of the way: the trim comes down with the finger. */
    private fun pullTrim(k: Float) {
        trim.removeCallbacks(hideTrim)
        trim.animate().cancel()
        if (trim.visibility != View.VISIBLE) trim.visibility = View.VISIBLE
        reader.closeLink()
        val far = -(trim.height.takeIf { it > 0 } ?: px(64)).toFloat()
        trim.translationY = far * (1f - k); trim.alpha = k
        ribbon.drop = k
    }

    private fun ribbonTo(k: Float) {
        if (!::ribbon.isInitialized) return
        android.animation.ValueAnimator.ofFloat(ribbon.drop, k).apply {
            duration = Kit.SETTLE; interpolator = Kit.ease
            addUpdateListener { ribbon.drop = it.animatedValue as Float }
            start()
        }
    }

    /** Hangs the ribbon at the head of the spine; none on the shut book. */
    private fun placeRibbon() {
        if (!::ribbon.isInitialized) return
        ribbon.translationX = reader.spineX - px(60) / 2f
        ribbon.visibility = if (reader.closed) View.GONE else View.VISIBLE
        ribbon.invalidate()
        if (!reader.closed) root.postDelayed({ firstGuide() }, 700)
    }

    /** The first time a book lies open: how to read, in pictures. Once only; it stays under Settings. */
    private fun firstGuide() {
        if (isFinishing || reader.closed || prefs().getBoolean("guided", false)) return
        prefs().edit().putBoolean("guided", true).apply()
        Guide.show(this)
    }

    /**
     * What doesn't need a place on the trim, in the family's settings order and the shelf's words:
     * How to read first, as every app's How it works (30 Nov 2026), then Reading (tap to turn), then
     * The page (paper, sound).
     */
    private fun showSettings() {
        Sheet.show(this, "Settings") { sh ->
            fun head(t: String) = sh.body.addView(eyebrow(t), LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = px(8); topMargin = px(22)
            })
            val help = Card(this)
            help.row(Row(this, "How to read", Options.GUIDE_NOTE, null) { sh.dismiss(); Guide.show(this) })
            sh.body.addView(help)
            head("Reading")
            val reading = Card(this)
            reading.row(Row(this, "Tap to turn", Options.TAP_TURN_NOTE, Toggle(this, reader.tapTurns) { on ->
                reader.tapTurns = on; Options.setTapTurns(this, on)
            }))
            sh.body.addView(reading)
            head("The page")
            val look = Card(this)
            look.row(Row(this, "Paper", Stock.tone.title, null) { sh.dismiss(); showPaper() })
            look.row(Row(this, "Sound of the pages", Options.SOUND_NOTE, Toggle(this, paper.on) { on ->
                paper.on = on; Options.setSound(this, on); if (on) paper.turn(false)
            }))
            sh.body.addView(look)
        }
    }

    private fun poke() { trim.removeCallbacks(hideTrim); trim.postDelayed(hideTrim, Kit.RECEDE_MS) }

    override fun onStart() {
        super.onStart()
        if (!::reader.isInitialized) return
        runCatching {
            tracker = WindowInfoTrackerCallbackAdapter(WindowInfoTracker.getOrCreate(this)).also {
                it.addWindowLayoutInfoListener(this, mainExecutor, onLayout)
            }
        }
    }

    override fun onStop() {
        tracker?.removeWindowLayoutInfoListener(onLayout)
        tracker = null
        super.onStop()
    }

    private fun posture(info: WindowLayoutInfo) {
        val f = info.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull()
        // The crease only divides the page when the phone is open flat or half open across it
        if (f == null) { reader.setFold(null, true); return }
        val r = Rect(f.bounds)
        // Bounds are in window coordinates; the reader fills the window
        reader.setFold(r, f.orientation == FoldingFeature.Orientation.VERTICAL)
    }

    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        if (!::reader.isInitialized) return
        val wasDark = Kit.dark
        Stock.apply(this)
        if (wasDark != Kit.dark) { article?.let { it.offset = reader.currentOffset(); reader.show(it) }; paintTrim() }
    }

    override fun onResume() {
        super.onResume()
        if (!::reader.isInitialized) return
        // Another screen may have set the phone's light meanwhile: put the stock's back
        val wasDark = Kit.dark
        Stock.apply(this)
        if (wasDark != Kit.dark) { article?.let { it.offset = reader.currentOffset(); reader.show(it) }; paintTrim() }
        // Back from a read opened at a passage: if a mark changed there, the book follows
        if (book != null && Zibaldone.stamp(this) != bookStamp) refreshBook()
    }

    override fun onPause() {
        super.onPause()
        if (!::reader.isInitialized) return
        article?.let { it.offset = reader.currentOffset(); keep(it) }
        Nightstand.refresh(this)
        ReadingProvider.changed(this)
    }

    /**
     * Back to the shelf. A book opened from the widget (or from Fold Widgets) starts a task of its
     * own with nothing beneath it, so finishing alone dropped you on the home screen: bring the
     * shelf up in this task (or return to the one already beneath), then close the book.
     */
    private fun shelf() {
        Kit.follow(this)       // the shelf is in the phone's light, whatever the paper
        startActivity(Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    /** The spine or Back: onto the shelf, or back to Zibaldone if the read was opened at one of its passages. */
    private fun back() {
        // Back puts an open note away first, as it would any slip lying on the page
        if (openLink != null) { reader.closeLink(); return }
        if (!fromBook) { shelf(); return }
        finish()
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    @Deprecated("Back closes the book onto the shelf")
    override fun onBackPressed() { back() }

    companion object {
        private const val SHUT_HINT = "UNFOLD TO READ  ·  SWIPE FOR ANOTHER COVER"
        const val EXTRA_ID = "id"
        const val EXTRA_AT = "at"
        const val EXTRA_END = "end"
        const val EXTRA_FROM_BOOK = "fromBook"
        fun open(c: Context, id: String) = c.startActivity(Intent(c, ReaderActivity::class.java).putExtra(EXTRA_ID, id))
        /** Opens a read at a passage (from Zibaldone), the passage drawn to the eye as the page settles. */
        fun open(c: Context, id: String, at: Int, end: Int, fromBook: Boolean) = c.startActivity(Intent(c, ReaderActivity::class.java)
            .putExtra(EXTRA_ID, id).putExtra(EXTRA_AT, at).putExtra(EXTRA_END, end).putExtra(EXTRA_FROM_BOOK, fromBook))
    }
}
