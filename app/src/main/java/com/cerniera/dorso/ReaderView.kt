package com.cerniera.dorso

import android.animation.ValueAnimator
import android.content.Context
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.TypefaceSpan
import android.util.TypedValue
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import androidx.core.graphics.ColorUtils
import com.cerniera.kit.Hinge
import com.cerniera.kit.Kit
import com.cerniera.kit.withAlpha
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import org.json.JSONArray
import org.json.JSONObject

/**
 * The spread. An article set as a printed book: justified and hyphenated, paragraphs indented
 * rather than spaced, a running head and a folio on each page, and the crease as the spine.
 *
 * Shapes:
 * - Upright cover: one page.
 * - Turned cover (short and wide): two short pages side by side, so no line runs the full width.
 * - Main screen: one page each side of the crease, the gutter wider than the crease, so no text
 *   ever sits under the hinge. If the crease runs across (main screen turned, or the phone half
 *   folded that way), one page above it and one below.
 * - Text never sits under the camera hole: a page it would touch starts below it.
 * - Dog-ears: take a page's top outer corner and draw it in and down, and the corner folds over
 *   along a crease set by your finger (up to a quarter of the page down), marking the page. A tap
 *   on the fold smooths it out. Marks are kept by character, so they survive a change of type.
 * - The jacket: on the cover screen the book is shut (when it opens there, or when the phone folds
 *   shut under it), showing its printed jacket ([Jacket]). Tap it or take its edge and it opens on
 *   the same leaf as the pages, onto the endpaper and then your page. Unfolded, it lies open.
 *
 * Where you are is a character: the one that starts the line you were reading. After any fold, turn
 * or type size, the pages are cut afresh so that line starts the left page ([Pager]).
 *
 * The doctrine:
 * - Turning is by hand: take the page and turn it. Tapping the page's edges to turn is an option,
 *   off unless chosen on the trim ("Tap to turn").
 * - Membrane: a page is one sheet hinged at the spine (on the main screen, the crease itself). Take
 *   it anywhere and it rolls over a soft cylinder square to your pull, so lifting the lower corner
 *   folds it diagonally, as paper does; the next page shows beneath, the roll casts a shadow, and the
 *   print shows faintly through. Let go past halfway, or flick, and it goes over with the sound of
 *   paper; otherwise it settles back. A tap lifts it from the lower corner the same way.
 * - Concentrato: turn quickly and the running heads and folios fall away, leaving only text; they
 *   return when you stop.
 * - Giulietta: no toolbar. Pull the ribbon (or touch the top edge) for type, paper, marks and settings; touch the spine for the shelf.
 */
class ReaderView(c: Context) : View(c) {

    enum class Mode { SINGLE, SIDE, STACK }

    var onMoved: ((offset: Int, progress: Float) -> Unit)? = null
    var onTopEdge: (() -> Unit)? = null
    var onSpine: (() -> Unit)? = null
    var onMiddle: (() -> Unit)? = null

    private val dp = resources.displayMetrics.density
    private var article: Article? = null
    private var text: CharSequence = ""
    private var offset = 0

    /** Index into [SIZES]. */
    var typeStep = 2
        set(v) { field = v.coerceIn(0, SIZES.size - 1); relayout() }

    /** The crease in this view's coordinates (null: none reported), and whether it runs top to bottom. */
    private var fold: Rect? = null
    private var foldVertical = true
    private var cutouts: List<Rect> = emptyList()

    fun setFold(r: Rect?, vertical: Boolean) { if (r == fold && vertical == foldVertical) return; fold = r; foldVertical = vertical; relayout() }
    fun setCutouts(r: List<Rect>) { if (r == cutouts) return; cutouts = r; relayout() }

    // ---- Layout state
    var mode = Mode.SINGLE; private set
    private var layout: StaticLayout? = null
    private val textRects = arrayOf(RectF(), RectF())
    private var split = 0f
    private var gutterW = 0f
    private var starts = IntArray(1)
    private var spreads: List<IntArray> = listOf(intArrayOf(0, -1))
    private var spread = 0

    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { isSubpixelText = true }
    private val chrome = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val shade = Paint()
    private val line = Paint(Paint.ANTI_ALIAS_FLAG)

    // ---- Turning: the leaf between spread [leafA] and the one after it, held by the hand
    private val leaf = Leaf().apply { dpScale = c.resources.displayMetrics.density }
    private var leafA = -1
    /** One page, going back: the page before, sliding out from behind the fold (-1 when not). */
    private var slipA = -1
    /** How far its fore-edge has come onto the page, px from the left edge. */
    private var slipX = 0f
    private var slipAnim: ValueAnimator? = null
    private var slipBmp: Bitmap? = null
    private val swing = Swing(c.resources.displayMetrics.density)
    /** Which side the leaf started on: 1 the recto (turning forward), -1 the verso (turning back). */
    private var sigma = 1
    private var leafAnim: ValueAnimator? = null
    private var rectoBmp: Bitmap? = null
    private var versoBmp: Bitmap? = null

    /**
     * Whether a tap at a page's edge turns it (21 Nov 2026, Mechack: off by default; pages turn by
     * taking the page and turning it). A tap anywhere then brings the trim.
     */
    var tapTurns = false

    /** The sound of the paper, played as a page goes over. */
    var paper: Paper? = null

    // ---- Dog-ears: a page's top outer corner folded down marks it
    /** Called when a page is marked or unmarked, to save the read. */
    var onMarks: (() -> Unit)? = null
    private var cornerSide = -1          // the page whose corner the finger came down on
    private var folding = false
    private var foldU = 0f; private var foldW = 0f
    private var fadeMark: Mark? = null; private var fadePage = -1; private var fadeK = 0f

    // ---- The jacket: on the cover screen the book is shut, until you open it
    /** True while the jacket is showing. Shut when the book opens on the cover screen or the phone folds shut. */
    var closed = false; private set
    private var wasOpen: Boolean? = null
    private var fromJacket = false
    private var slipJacket = false
    /** Jacket drawings by design, for the size on screen (pre-warmed off the UI thread). */
    private val jackets = HashMap<Int, Bitmap>()
    private val jacketWorker = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val jacketPending = HashSet<Int>()
    @Volatile private var jacketGen = 0
    private var jacketCacheKey = ""
    private var endpaperBmp: Bitmap? = null
    /** The design lying underneath while a cover turns, and the one being turned to. */
    private var jacketUnder = -1
    private var jacketTo = -1
    /** Called when the cover's design changes, to save the read. */
    var onCover: (() -> Unit)? = null
    /** Called when the shut book is tapped: unfold to read. */
    var onShutTap: (() -> Unit)? = null
    private var lastTurnAt = 0L

    // ---- Selecting, and marking passages as you would a printed copy
    /** What is selected, for the activity's bar: the range, its words, where it sits on screen, and the note it is, if one. */
    class Selection(val start: Int, val end: Int, val text: String, val box: RectF, val kinds: Set<Int>)
    /** Called with the selection when it settles, and with null when it goes (or while a handle is held). */
    var onSelection: ((Selection?) -> Unit)? = null
    /** Called when a passage is marked or unmarked, to save the read. */
    var onNotes: (() -> Unit)? = null
    private var plain = ""
    /** Where the opening's drop cap stands, its letter, and its small capitals as written (Zibaldone quotes them back). */
    private var capAt = -1; private var capLetter = ""; private var capLead = ""
    /** Zibaldone: each entry's characters, in order. */
    var entries: List<IntArray> = emptyList(); private set
    /** Where each heading starts, and its words (Zibaldone's sections). */
    var sections: List<Pair<Int, String>> = emptyList(); private set
    /** The entry (Zibaldone) a character lies in, or -1. */
    fun entryAt(off: Int) = entries.indexOfFirst { off >= it[0] && off < it[1] }
    /** Folding a page's corner (off in Zibaldone, whose pages are set afresh as passages come and go). */
    var canFold = true
    private var selStart = -1; private var selEnd = -1
    /** Where the finger took hold of a handle, relative to the handle's line. */
    private var grabDx = 0f; private var grabDy = 0f
    /** What the finger holds: 0 nothing, 1 the start handle, 2 the end handle, 3 a long press growing word by word. */
    private var grip = 0
    private var anchorS = 0; private var anchorE = 0
    private val markPath = android.graphics.Path()
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    val hasSelection get() = selStart in 0 until selEnd
    private var chromeAlpha = 1f
    private var chromeAnim: ValueAnimator? = null
    private val restoreChrome = Runnable { fadeChrome(1f, Kit.SETTLE) }

    fun show(a: Article, plate: Int = -1) {
        if (article?.id != a.id || article?.linked != a.linked) closeLink()
        // The same read shown again (a new paper, a new light) keeps a plate that was open
        if (article?.id != a.id) held = null
        article = a
        offset = a.offset.coerceAtLeast(0)
        loadPlates(a)
        text = build(a)
        // Zibaldone: each entry carries the marks it was made with, drawn as on the read's own page
        if (a.id == Zibaldone.ID) {
            a.notes.clear()
            var i = 0
            for (b in a.blocks) if (b.kind == Block.ENTRY) {
                val r = entries.getOrNull(i++) ?: break
                if (b.marks and Zibaldone.HL != 0) a.notes += Note(r[0], r[1], Note.HIGHLIGHT)
                if (b.marks and Zibaldone.UL != 0) a.notes += Note(r[0], r[1], Note.UNDERLINE)
            }
        }
        // A new read with a frontispiece opens on it, under its tissue, as a book does
        if (held == null && a.progress == 0f && a.offset == 0 && plateFront.firstOrNull() == true) held = Pager.code(0, Pager.TISSUE)
        if (plate >= 0 && plate < plateFiles.size) held = Pager.code(plate, Pager.TISSUE)
        relayout()
    }

    /** Where the reader is now: the start of the left page's first line. */
    fun currentOffset() = offset

    // ---- Setting the text

    private fun build(a: Article): CharSequence {
        val sb = SpannableStringBuilder()
        capAt = -1; capLetter = ""; capLead = ""
        val led = ArrayList<Ref>()
        /** A block's links, its words set from [at]; [cut] letters were taken off its head (a drop cap). */
        fun lead(b: Block, at: Int, cut: Int = 0) = b.links.forEach { l ->
            val st = (at + l.start - cut).coerceIn(at, sb.length); val en = (at + l.end - cut).coerceIn(st, sb.length)
            if (l.end <= b.text.length) led += Ref(led.size + 1, st, max(en, st + 1).coerceAtMost(sb.length), l.url, b.text.substring(l.start, l.end))
        }
        val ents = ArrayList<IntArray>(); val secs = ArrayList<Pair<Int, String>>()
        fun span(o: Any, from: Int) = sb.setSpan(o, from, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        // Sizes are set relative to the body (RelativeSizeSpan-like, via AbsoluteSizeSpan on dip), applied at layout
        var s = sb.length
        sb.append(a.title).append('\n')
        span(TypefaceSpan(Kit.display(context)), s); span(Rel(1.85f), s); span(ForegroundColorSpan(Stock.INK), s)
        val by = listOf(a.site, a.byline).filter { it.isNotBlank() }.joinToString("  ·  ").uppercase()
        if (by.isNotEmpty()) {
            s = sb.length; sb.append(by).append('\n')
            span(TypefaceSpan(Kit.sans(context, 500)), s); span(Rel(.62f), s); span(ForegroundColorSpan(Stock.ACCENT), s)
        }
        s = sb.length; sb.append('\n'); span(Rel(.9f), s)
        var indent = false
        var opened = false
        var body = false
        val at = ArrayList<Int>(); val front = ArrayList<Boolean>()
        for (b in a.blocks) {
            if (b.kind == Block.PLATE) {
                // Tavole: a plate never sits in the text. Only where it stood is kept: it follows that page
                if (b.img in usablePlates) { at += sb.length; front += !body }
                continue
            }
            body = true
            when (b.kind) {
                Block.HEAD -> {
                    s = sb.length; sb.append('\n'); span(Rel(.6f), s)
                    secs += sb.length to b.text
                    s = sb.length; sb.append(b.text).append('\n'); lead(b, s)
                    span(TypefaceSpan(Kit.sans(context, 560)), s); span(Rel(1.1f), s)
                    indent = false
                }
                Block.SOURCE -> {
                    // Zibaldone: where a section's passages came from, as a byline is set
                    s = sb.length; sb.append(b.text.uppercase()).append('\n')
                    span(TypefaceSpan(Kit.sans(context, 500)), s); span(Rel(.6f), s); span(Spacing(.12f), s); span(ForegroundColorSpan(Stock.ACCENT), s)
                    indent = false
                }
                Block.ENTRY -> {
                    // Zibaldone: a passage, numbered in the margin as a commonplace book's entries are
                    s = sb.length; sb.append('\n'); span(Rel(.55f), s)
                    s = sb.length; sb.append(b.text)
                    ents += intArrayOf(s, sb.length)
                    sb.append('\n')
                    span(EntryNo(ents.size), s)
                    indent = false
                }
                Block.QUOTE -> {
                    s = sb.length; sb.append(b.text).append('\n'); lead(b, s)
                    span(Margin(1.4f, 1.4f), s); span(ForegroundColorSpan(Stock.MUTED), s)
                    indent = false
                }
                else -> if (isCaption(b.text)) {
                    // A photograph's caption, its picture left behind: set small, slanted and quiet
                    s = sb.length; sb.append(b.text).append('\n'); lead(b, s)
                    span(Rel(.8f), s); span(Slant(), s); span(ForegroundColorSpan(Stock.MUTED), s)
                    indent = false
                } else if (!opened && b.text.firstOrNull()?.isLetterOrDigit() == true && b.text.length > 120) {
                    // The opening: a drop cap three lines deep, the rest of its line in small capitals
                    opened = true
                    s = sb.length
                    val rest = b.text.substring(1)
                    val first = Regex("""^\S*(\s+\S+){0,3}""").find(rest)?.value.orEmpty()
                    capAt = s; capLetter = b.text.substring(0, 1)
                    capLead = if (first.uppercase().length == first.length) first else first.uppercase()
                    sb.append(first.uppercase())
                    span(Rel(.84f), s); span(Spacing(.07f), s)
                    sb.append(rest.substring(first.length)).append('\n'); lead(b, s, cut = 1)
                    span(DropCap(b.text.substring(0, 1)), s)
                    indent = true
                } else {
                    s = sb.length; sb.append(b.text).append('\n'); lead(b, s)
                    if (indent) span(Margin(1.4f, 0f), s)
                    indent = true
                }
            }
        }
        plateAt = at.toIntArray(); plateFront = front.toBooleanArray()
        entries = ents; sections = secs; refs = led
        return sb
    }

    /** A caption left behind by its photograph: short, ending in a credit in brackets. */
    private fun isCaption(t: String) = t.length < 260 &&
        Regex("""\([^()]*\b(Getty|Images?|Photo(graph)?s?|Reuters|AFP|AP|Illustration|Credit|Shutterstock|PA)\b[^()]*\)\s*$""").containsMatchIn(t)

    /** Slanted type for captions (Jost has no italic): the face sheared, as a sign painter would. */
    private class Slant : android.text.style.MetricAffectingSpan() {
        override fun updateDrawState(tp: TextPaint) { tp.textSkewX = -.18f }
        override fun updateMeasureState(tp: TextPaint) { tp.textSkewX = -.18f }
    }

    /** Letter-spacing, for the small capitals of the opening line. */
    private class Spacing(val em: Float) : android.text.style.MetricAffectingSpan() {
        override fun updateDrawState(tp: TextPaint) { tp.letterSpacing = em }
        override fun updateMeasureState(tp: TextPaint) { tp.letterSpacing = em }
    }

    /** The opening's drop cap, resolved when the type size is known. */
    private class DropCap(val letter: String)

    /**
     * A drop cap three lines deep: the letter in the display face, its cap height reaching from the
     * first line's cap height to the third line's baseline, the lines beside it indented clear of it.
     */
    private inner class DropCapSpan(val letter: String, body: Float) : LeadingMarginSpan.LeadingMarginSpan2 {
        private val lines = 3
        private val lh = body * 1.42f
        private val cp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Kit.display(context); color = Stock.INK
            // Italiana's capitals stand about 0.7 of the size: span two line-heights and a cap
            textSize = (2 * lh + .7f * body) / .7f
        }
        private val gap = body * .35f
        private val w = (cp.measureText(letter) + gap).toInt()
        override fun getLeadingMarginLineCount() = lines
        override fun getLeadingMargin(first: Boolean) = if (first) w else 0
        override fun drawLeadingMargin(c: Canvas, p: Paint, x: Int, dir: Int, top: Int, baseline: Int, bottom: Int,
                                       text: CharSequence, start: Int, end: Int, first: Boolean, layout: Layout?) {
            val sp = text as? Spanned ?: return
            if (sp.getSpanStart(this) != start) return       // only on the paragraph's first line
            cp.color = Stock.INK
            c.drawText(letter, x.toFloat(), baseline + 2 * lh, cp)
        }
    }

    /** Zibaldone: an entry's number in the margin, resolved when the type size is known. */
    private class EntryNo(val n: Int)

    /**
     * An entry set in from the margin, its number hung in the margin beside its first line, set as
     * the family sets counts: tracked figures in the sans, champagne, on the line's baseline.
     */
    private inner class EntrySpan(val n: Int, body: Float) : LeadingMarginSpan {
        private val np = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Kit.sans(context, 600); textSize = body * .74f; letterSpacing = .08f; textAlign = Paint.Align.RIGHT
            fontFeatureSettings = "lnum, tnum"
        }
        private val w = (body * 2.1f).toInt()
        override fun getLeadingMargin(first: Boolean) = w
        override fun drawLeadingMargin(c: Canvas, p: Paint, x: Int, dir: Int, top: Int, baseline: Int, bottom: Int,
                                       text: CharSequence, start: Int, end: Int, first: Boolean, layout: Layout?) {
            val sp = text as? Spanned ?: return
            if (sp.getSpanStart(this) != start) return       // the number stands by the entry's first line only
            np.color = Stock.ACCENT
            c.drawText("$n", x + w - np.textSize * .9f, baseline.toFloat(), np)
        }
    }

    /** A size relative to the body, resolved when the type size is known. */
    private class Rel(val k: Float)
    /** A first-line and following-line indent in ems, resolved when the type size is known. */
    private class Margin(val first: Float, val rest: Float)

    /** The text with sizes and margins resolved for [px]. */
    private fun resolved(px: Float): CharSequence {
        val src = text as? Spanned ?: return text
        val out = SpannableStringBuilder(src.toString())
        for (o in src.getSpans(0, src.length, Any::class.java)) {
            val st = src.getSpanStart(o); val en = src.getSpanEnd(o)
            val real: Any = when (o) {
                is Rel -> AbsoluteSizeSpan((px * o.k).toInt())
                is Margin -> LeadingMarginSpan.Standard((px * o.first).toInt(), (px * o.rest).toInt())
                is DropCap -> DropCapSpan(o.letter, px)
                is EntryNo -> EntrySpan(o.n, px)
                else -> o
            }
            out.setSpan(real, st, en, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return out
    }

    // ---- Shapes

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = relayout()

    private fun relayout() {
        if (article == null || width == 0 || height == 0) return
        val w = width.toFloat(); val h = height.toFloat()
        val wDp = w / dp
        val sizePx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, SIZES[typeStep], resources.displayMetrics)
        paint.textSize = sizePx
        paint.typeface = Kit.sans(context, 400)
        paint.color = Stock.INK

        // A crease running down the middle is the spine. One running across (the main screen turned)
        // is not: the book still lies open left and right, and pages turn left and right, as any
        // book held in front of you does (Mechack, 20 Nov 2026). Mode.STACK is no longer chosen.
        val f = fold?.takeIf { it.right <= width + 1 && it.bottom <= height + 1 && foldVertical && it.exactCenterX() in w * .3f..w * .7f }
        mode = when {
            f != null -> Mode.SIDE
            wDp >= 600f -> Mode.SIDE
            else -> Mode.SINGLE
        }
        val outer = (if (wDp < 520) 24f else 40f) * dp
        val inner = 30f * dp
        val head = 48f * dp
        val foot = 42f * dp
        val maxCol = sizePx * 33f
        when (mode) {
            Mode.SINGLE -> {
                split = 0f; gutterW = 0f
                val cw = min(w - 2 * outer, maxCol)
                textRects[0].set((w - cw) / 2, head, (w + cw) / 2, h - foot)
            }
            Mode.SIDE -> {
                split = f?.exactCenterX() ?: (w / 2)
                gutterW = (f?.width() ?: 0).toFloat()
                val leftAvail = split - gutterW / 2 - inner - outer
                val rightAvail = w - (split + gutterW / 2) - inner - outer
                val cw = min(min(leftAvail, rightAvail), maxCol)
                // Each page's column sits towards the spine, as a book's inner margin is the narrower
                val lRight = split - gutterW / 2 - inner
                val rLeft = split + gutterW / 2 + inner
                val lPad = (leftAvail - cw) / 2; val rPad = (rightAvail - cw) / 2
                textRects[0].set(lRight - cw - lPad, head, lRight - lPad, h - foot)
                textRects[1].set(rLeft + rPad, head, rLeft + rPad + cw, h - foot)
            }
            Mode.STACK -> {
                split = f?.exactCenterY() ?: (h / 2)
                gutterW = (f?.height() ?: 0).toFloat()
                val cw = min(w - 2 * outer, maxCol)
                val l = (w - cw) / 2
                val topBottom = split - gutterW / 2 - inner
                val botTop = split + gutterW / 2 + inner + head * .5f
                val ph = min(topBottom - head, h - foot - botTop)
                textRects[0].set(l, topBottom - ph, l + cw, topBottom)
                textRects[1].set(l, botTop, l + cw, botTop + ph)
            }
        }
        // The camera hole: a page it touches starts below it (both pages, so they stay the same height)
        val pad = 10f * dp
        for (cut in cutouts) {
            val r = RectF(cut).apply { inset(-pad, -pad) }
            for (i in 0..1) {
                if (mode == Mode.SINGLE && i == 1) continue
                val t = textRects[i]
                if (!RectF.intersects(t, r)) continue
                if (r.centerY() < t.centerY()) {
                    val drop = r.bottom - t.top
                    if (mode == Mode.STACK) t.top += drop else for (k in 0..1) textRects[k].top += drop
                } else {
                    val lift = t.bottom - r.top
                    if (mode == Mode.STACK) t.bottom -= lift else for (k in 0..1) textRects[k].bottom -= lift
                }
            }
        }
        if (mode == Mode.STACK) {
            val ph = min(textRects[0].height(), textRects[1].height())
            textRects[0].top = textRects[0].bottom - ph; textRects[1].bottom = textRects[1].top + ph
        }

        val colW = textRects[0].width().toInt().coerceAtLeast(40)
        val body = resolved(sizePx)
        val lay = StaticLayout.Builder.obtain(body, 0, body.length, paint, colW)
            .setLineSpacing(0f, 1.42f)
            .setIncludePad(false)
            .setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY)
            .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NORMAL)
            .setJustificationMode(Layout.JUSTIFICATION_MODE_INTER_WORD)
            .build()
        layout = lay
        plain = body.toString()
        spaceAdd.clear()
        // A new cut of the pages moves every word: let any selection go
        if (hasSelection) { selStart = -1; selEnd = -1; grip = 0; level = 0; unloupe(); onSelection?.invoke(null) }
        val n = lay.lineCount
        val tops = FloatArray(n) { lay.getLineTop(it).toFloat() }
        val bottoms = FloatArray(n) { lay.getLineBottom(it).toFloat() }
        val anchorLine = lay.getLineForOffset(offset.coerceIn(0, body.length))
        starts = Pager.pages(tops, bottoms, textRects[0].height(), anchorLine)
        val anchorPage = Pager.pageOf(starts, anchorLine)
        val per = if (mode == Mode.SINGLE) 1 else 2
        // Tavole: each plate follows the page where it stood (the text before it), on leaves of its own
        val after = IntArray(plateAt.size) { j ->
            if (plateFront[j]) -1 else Pager.pageOf(starts, lay.getLineForOffset((plateAt[j] - 1).coerceIn(0, body.length)))
        }
        spreads = Pager.withPlates(Pager.spreads(starts.size, anchorPage, per), after, per)
        reachedAt = Pager.reached(spreads)
        spread = held?.let { Pager.spreadWith(spreads, it) }?.takeIf { it >= 0 } ?: Pager.spreadOf(spreads, anchorPage)
        offset = lay.getLineStart(starts[anchorPage])
        settleNow()
        plateSets.clear()
        warmPlates()
        // The book shuts when it opens on the cover screen, or when the phone folds shut under it;
        // unfolded (or the cover turned sideways) it lies open. Folded or open is read from the
        // whole screen, never from Dorso's window: a narrow window in split screen or a pop-up
        // window on the main screen is not the phone folding (adaptive quality, 20 Nov 2026)
        // On the cover screen the book is shut, always: the cover screen is the book's cover, and
        // reading is for the open phone (Mechack, 20 Nov 2026: one page on the cover never read well)
        val open = Hinge.unfolded(context)
        closed = !open
        wasOpen = open
        val jr = jacketRect()
        val jKey = "${article?.id}|${jr.width().toInt()}x${jr.height().toInt()}|${Kit.dark}|${((article?.progress ?: 0f) * 100).toInt()}"
        if (jKey != jacketCacheKey) {
            jacketCacheKey = jKey
            jacketGen++
            synchronized(jackets) { jackets.clear() }
            synchronized(jacketPending) { jacketPending.clear() }
        }
        if (closed) warmJackets()
        record(colW, sizePx)
        invalidate()
        onShape?.invoke()
        // A note left open through a fold, a turn or a new type size: its slip goes with its number
        if (openLink >= 0) post { if (openLink >= 0) { if (linkSide(openLink) >= 0) tellLink() else closeLink() } }
    }

    /** Called after every new cut of the pages: a fold, a turn, a new window or type size. */
    var onShape: (() -> Unit)? = null
    /** Where the ribbon hangs: the head of the spine, or the middle of a single page. */
    val spineX get() = if (mode == Mode.SIDE) split else width / 2f

    // ---- Drawing

    override fun onDraw(c: Canvas) {
        c.drawColor(Stock.GROUND)
        if (!closed) { c.drawPaint(grain()); drawEdges(c); drawSpine(c) }
        when {
            slipA >= 0 -> drawSlip(c)
            leafA >= 0 -> drawTurn(c)
            closed -> drawJacket(c, style())
            else -> { drawSpread(c, spread, 0f); drawHandles(c); drawLoupe(c) }
        }
        drawProgress(c)
    }

    override fun onDetachedFromWindow() {
        settleNow()
        plateWorker.shutdownNow()
        jacketWorker.shutdownNow()
        super.onDetachedFromWindow()
    }

    // ---- Paper

    private var grainPaint: Paint? = null
    private var grainFor = 0

    /**
     * The paper's grain: a tile of fine flecks, a shade darker by day and lighter by night, laid
     * over the page so it reads as a surface rather than a screen. Barely there by design.
     */
    private fun grain(): Paint {
        grainPaint?.takeIf { grainFor == Stock.INK }?.let { return it }
        val n = (160 * dp / 2.75f).toInt().coerceAtLeast(96)
        val px = IntArray(n * n)
        val r = kotlin.random.Random(7)
        val ink = Stock.INK and 0xFFFFFF
        for (i in px.indices) {
            val x = r.nextFloat()
            px[i] = when {
                x < .045f -> withAlpha(ink, if (Kit.dark) .05f else .06f)
                x < .055f -> withAlpha(if (Kit.dark) 0x000000 else 0xFFFFFF, .06f)
                else -> 0
            }
        }
        // A few fibres: short faint strokes, as in uncoated stock
        val bmp = Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888).copy(Bitmap.Config.ARGB_8888, true)
        val fc = Canvas(bmp); val fp = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = .7f; color = withAlpha(ink, .035f) }
        repeat(18) {
            val x = r.nextFloat() * n; val y = r.nextFloat() * n; val a = r.nextFloat() * 6.28f; val l = 3f + 6f * r.nextFloat()
            fc.drawLine(x, y, x + l * kotlin.math.cos(a), y + l * kotlin.math.sin(a), fp)
        }
        grainFor = Stock.INK
        return Paint().apply { shader = android.graphics.BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT) }.also { grainPaint = it }
    }

    /**
     * The book's thickness: at the outer edges of an open spread, the edges of the pages already read
     * (left) and still to come (right), a stack of hairlines that thins on one side as it grows on
     * the other. You can see how far in you are without a number.
     */
    private fun drawEdges(c: Canvas) {
        if (mode != Mode.SIDE || starts.isEmpty()) return
        val sp = spreads.getOrNull(spread) ?: return
        val shown = reachedAt.getOrElse(spread) { 1 }
        val total = starts.size.coerceAtLeast(1)
        val most = 7f * dp
        fun stack(x0: Float, dir: Float, pages: Int) {
            val t = (most * pages / max(total, 12)).coerceIn(if (pages > 0) 1.2f * dp else 0f, most)
            if (t <= 0f) return
            val n = (t / (1.15f * dp)).toInt().coerceAtLeast(1)
            for (i in 0 until n) {
                val x = x0 + dir * (i * 1.15f * dp + .5f * dp)
                line.strokeWidth = .8f * dp
                line.color = withAlpha(if (Kit.dark) 0xF3ECDD else 0x000000, (if (Kit.dark) .07f else .07f) * (1f - i / (n + 2f)))
                c.drawLine(x, 0f, x, height.toFloat(), line)
            }
        }
        stack(0f, 1f, shown - (if (sp[0] != Pager.BLANK) 2 else 1).coerceAtLeast(0))
        stack(width.toFloat(), -1f, total - shown)
    }

    private fun drawSpine(c: Canvas) {
        if (mode == Mode.SINGLE) return
        val reach = 26f * dp
        val dark = withAlpha(0x000000, if (Kit.dark) .45f else .12f)
        val clear = withAlpha(0x000000, 0f)
        if (mode == Mode.SIDE) {
            val l = split - gutterW / 2 - reach; val r = split + gutterW / 2 + reach
            shade.shader = LinearGradient(l, 0f, r, 0f, intArrayOf(clear, dark, dark, clear),
                floatArrayOf(0f, .5f - .001f, .5f + .001f, 1f), Shader.TileMode.CLAMP)
            c.drawRect(l, 0f, r, height.toFloat(), shade)
        } else {
            val t = split - gutterW / 2 - reach; val b = split + gutterW / 2 + reach
            shade.shader = LinearGradient(0f, t, 0f, b, intArrayOf(clear, dark, dark, clear),
                floatArrayOf(0f, .5f - .001f, .5f + .001f, 1f), Shader.TileMode.CLAMP)
            c.drawRect(0f, t, width.toFloat(), b, shade)
        }
    }

    private fun drawSpread(c: Canvas, s: Int, dx: Float) {
        val sp = spreads.getOrNull(s) ?: return
        c.save()
        if (mode == Mode.STACK) c.translate(dx, 0f) else c.translate(dx, 0f)
        for (side in 0..1) {
            val page = sp[side]
            if (page == Pager.BLANK || (mode == Mode.SINGLE && side == 1)) continue
            drawSlot(c, page, side)
        }
        c.restore()
    }

    private fun drawPage(c: Canvas, page: Int, r: RectF, side: Int) {
        val lay = layout ?: return
        val first = starts[page]
        val last = (if (page + 1 < starts.size) starts[page + 1] else lay.lineCount) - 1
        val top = lay.getLineTop(first).toFloat()
        val bottom = lay.getLineBottom(last).toFloat()
        c.save()
        c.clipRect(r.left - 2 * dp, r.top, r.right + 2 * dp, r.top + (bottom - top))
        c.translate(r.left, r.top - top)
        drawNotes(c, lay, first, last)
        lay.draw(c)
        c.restore()
        drawLinks(c, page, side)
        drawEar(c, page, side)
        if (chromeAlpha <= 0.01f) return
        // Running head: the site on the left page, the title on the right (or the title alone)
        val a = article ?: return
        chrome.typeface = Kit.sans(context, 500)
        chrome.textSize = 10.5f * dp * resources.configuration.fontScale
        chrome.letterSpacing = .16f
        chrome.color = withAlpha(Stock.MUTED and 0xFFFFFF, chromeAlpha * .9f)
        val headText = (if (a.id == Zibaldone.ID) {
            // Zibaldone: the book's name on the left, the section's read on the right (or alone)
            if (mode != Mode.SINGLE && side == 0) a.title
            else sections.lastOrNull { it.first <= pageStart(page) }?.second ?: sections.firstOrNull()?.takeIf { it.first < pageEnd(page) }?.second ?: a.title
        } else if (mode != Mode.SINGLE && side == 0) a.site.ifBlank { a.title } else a.title).uppercase()
        val fitted = TextUtils.ellipsize(headText, chrome, r.width(), TextUtils.TruncateAt.END).toString()
        chrome.textAlign = Paint.Align.CENTER
        c.drawText(fitted, r.centerX(), r.top - 20f * dp, chrome)
        // Folio
        chrome.letterSpacing = .04f
        chrome.textSize = 11.5f * dp * resources.configuration.fontScale
        c.drawText("${page + 1}", r.centerX(), r.bottom + 26f * dp, chrome)
    }

    // ---- Postille: the article's links, numbered in the outer margin (31 Dec 2026)
    //
    // The text carries no sign of a link: its number stands beside it, in the margin's own quiet ink,
    // on the baseline of the line the link starts on. Where one line holds several, the numbers step
    // down the margin and a hairline leads each back to its line. Touch a number and the words it
    // belongs to light up on the page. The numbers fall away with the running heads in a fast turn
    // (Concentrato), and are printed on the leaf, so they turn with it.

    /** A link as set: its number, the characters it lies over, where it goes, and its words as written. */
    class Ref(val n: Int, val start: Int, val end: Int, val url: String, val words: String)
    var refs: List<Ref> = emptyList(); private set

    /** The note open: the link, the lines its words stand on (in this view), and whether it's in the left margin. */
    class OpenLink(val ref: Ref, val box: RectF, val left: Boolean)
    /** Called when a note is opened (or moves, in a new shape), and with null when it goes. */
    var onLink: ((OpenLink?) -> Unit)? = null
    private var openLink = -1
    private var litK = 0f
    private var litAnim: ValueAnimator? = null

    private class Num(val i: Int, val x: Float, val y: Float, val lineY: Float, val size: Float, val w: Float)
    private val num = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { isSubpixelText = true; fontFeatureSettings = "lnum, tnum" }

    /** The numbers beside [page], lying on [side]: x is their edge nearest the text, y their baseline. */
    private fun numbers(page: Int, side: Int): List<Num> {
        val lay = layout ?: return emptyList()
        if (refs.isEmpty()) return emptyList()
        val from = pageStart(page); val to = pageEnd(page)
        val on = refs.indices.filter { refs[it].start in from until to }
        if (on.isEmpty()) return emptyList()
        val r = textRects[side]; val area = pageArea(side)
        val left = mode == Mode.SIDE && side == 0
        val margin = if (left) r.left - area.left else area.right - r.right
        val gap = min(13f * dp, margin * .3f)
        val size = (paint.textSize * .62f).coerceIn(10.5f * dp, 16f * dp)
        val top = lay.getLineTop(starts[page])
        val want = FloatArray(on.size) { k -> r.top + lay.getLineBaseline(lay.getLineForOffset(refs[on[k]].start)) - top }
        val ys = Postille.place(want, max(size * 1.55f, 17f * dp), r.top + size, r.bottom)
        num.typeface = Kit.sans(context, 500); num.letterSpacing = .04f
        return on.mapIndexed { k, i ->
            // Three figures in a narrow margin are set smaller rather than run off the page
            num.textSize = size
            val room = margin - gap - 3f * dp; val w0 = num.measureText("${refs[i].n}")
            val fit = if (w0 > room) size * room / w0 else size
            Num(i, if (left) r.left - gap else r.right + gap, ys[k], want[k], fit, min(w0, room))
        }
    }

    private fun drawLinks(c: Canvas, page: Int, side: Int) {
        if (chromeAlpha <= .01f) return
        val r = textRects[side]; val left = mode == Mode.SIDE && side == 0
        for (m in numbers(page, side)) {
            val lit = m.i == openLink
            num.typeface = Kit.sans(context, if (lit) 650 else 500); num.letterSpacing = .04f; num.textSize = m.size
            num.textAlign = if (left) Paint.Align.RIGHT else Paint.Align.LEFT
            num.color = withAlpha((if (lit) Stock.ACCENT else Stock.MUTED) and 0xFFFFFF, chromeAlpha)
            c.drawText("${refs[m.i].n}", m.x, m.y, num)
            if (abs(m.y - m.lineY) > 2f * dp) {
                // Moved off its own line by its neighbours: a hairline leads it back
                line.strokeWidth = max(1f, .7f * dp)
                line.color = withAlpha((if (lit) Stock.ACCENT else Stock.MUTED) and 0xFFFFFF, .6f * chromeAlpha)
                val k = if (left) -1f else 1f; val edge = if (left) r.left else r.right
                c.drawLine(edge + 2f * dp * k, m.lineY - m.size * .1f, m.x - 2f * dp * k, m.y - m.size * .36f, line)
            }
        }
    }

    /** The side whose page holds link [i] on this spread, or -1. */
    private fun linkSide(i: Int): Int {
        if (closed) return -1
        val ref = refs.getOrNull(i) ?: return -1
        return (0..1).firstOrNull { s -> pageOnSide(s)?.let { ref.start >= pageStart(it) && ref.start < pageEnd(it) } == true } ?: -1
    }

    /**
     * The note under a fingertip at (x, y): the nearest number within 24 dp up or down, anywhere
     * across a band at least 48 dp wide from the page's margin. [margin]: only off the text itself.
     */
    private fun linkAt(x: Float, y: Float, margin: Boolean): Int {
        if (closed || leafA >= 0 || slipA >= 0) return -1
        var best = -1; var bestD = 24f * dp
        for (side in 0..1) {
            val page = pageOnSide(side) ?: continue
            val r = textRects[side]; val area = pageArea(side)
            val left = mode == Mode.SIDE && side == 0
            val edge = if (left) r.left else r.right
            val out = if (left) max(area.left, edge - 72f * dp) else min(area.right, edge + 72f * dp)
            val inner = if (margin) edge else if (left) max(edge, out + 48f * dp) else min(edge, out - 48f * dp)
            if (x < min(out, inner) || x > max(out, inner)) continue
            for (m in numbers(page, side)) {
                val d = abs(y - (m.y - m.size * .35f))
                if (d < bestD) { bestD = d; best = m.i }
            }
        }
        return best
    }

    private fun touchLink(i: Int) {
        openLink = i
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        litAnim?.cancel()
        litAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = Kit.QUICK; interpolator = Kit.ease
            addUpdateListener { litK = it.animatedValue as Float; invalidate() }
            start()
        }
        tellLink()
    }

    private fun tellLink() {
        val lay = layout ?: return
        val ref = refs.getOrNull(openLink) ?: return
        val side = linkSide(openLink); if (side < 0) return
        val page = pageOnSide(side) ?: return
        val r = textRects[side]; val top = lay.getLineTop(starts[page])
        val l0 = lay.getLineForOffset(ref.start); val l1 = lay.getLineForOffset(max(ref.start, ref.end - 1)).coerceAtMost(lastLine(page))
        record()
        onLink?.invoke(OpenLink(ref, RectF(r.left, r.top + lay.getLineTop(l0) - top, r.right, r.top + lay.getLineBottom(l1) - top), mode == Mode.SIDE && side == 0))
    }

    /** Puts the open note away, if one is. */
    fun closeLink() {
        if (openLink < 0) return
        openLink = -1; litAnim?.cancel(); litK = 0f
        record(); invalidate()
        onLink?.invoke(null)
    }

    /** Turns to link [i] (from the list under Marks) and opens its note. */
    fun goToLink(i: Int) {
        val ref = refs.getOrNull(i) ?: return
        closeLink()
        goTo(ref.start)
        post { if (linkSide(i) >= 0) touchLink(i) }
    }

    // ---- Tavole: plates on leaves of their own (12 Dec 2026)
    //
    // An article's pictures come back as plates, each printed alone on a leaf of heavier, smoother
    // stock, unnumbered as plates in a book are, under a tissue guard you turn first. The text is set
    // exactly as it would be without them: a plate only follows the page where its picture stood.
    // The tissue is glassine: the plate reads softly through it while it lies on the plate; turned,
    // it lies on the facing page carrying the plate's faint offset, mirrored, as real tissues do.

    /** Where each plate stood in the text, and whether it came before any text (the frontispiece). */
    private var plateAt = IntArray(0)
    private var plateFront = BooleanArray(0)
    private var plateFiles: List<File> = emptyList()
    private var plateCaps: List<String> = emptyList()
    private var plateAspect = FloatArray(0)
    private var usablePlates: Set<String> = emptySet()
    /** For each spread, the text pages reached by it. */
    private var reachedAt = IntArray(1) { 1 }
    /** The plate face on screen, if a plate's leaves are open (kept through a fold or a turn of the phone). */
    private var held: Int? = null
    /** The leaf turning now is a tissue. */
    private var leafTissue = false

    private val plateCache = object : LinkedHashMap<Int, Bitmap>(8, .75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<Int, Bitmap>?) = size > 5
    }
    private val platePending = HashSet<Int>()
    private val plateWorker = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val plateSets = HashMap<Long, PlateSet>()

    private fun loadPlates(a: Article) {
        val ok = a.blocks.filter { it.kind == Block.PLATE && it.img.isNotEmpty() && Plates.file(context, a.id, it.img).exists() }
        usablePlates = ok.map { it.img }.toSet()
        plateFiles = ok.map { Plates.file(context, a.id, it.img) }
        plateCaps = ok.map { it.text }
        plateAspect = FloatArray(ok.size) { j ->
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(plateFiles[j].path, o)
            if (o.outWidth > 0 && o.outHeight > 0) o.outWidth.toFloat() / o.outHeight else 1.5f
        }
        synchronized(plateCache) { plateCache.clear() }
        platePending.clear()
    }

    /** A side of the spread, as it lies on the screen: text page, blank (null) or a plate's face. */
    private fun slotAt(s: Int, side: Int): Int? = spreads.getOrNull(s)?.get(side)?.takeIf { it != Pager.BLANK }

    private fun drawSlot(c: Canvas, code: Int, side: Int) {
        if (code >= 0) { drawPage(c, code, textRects[side], side); return }
        val j = Pager.plateOf(code)
        if (j !in plateFiles.indices) return
        when (Pager.faceOf(code)) {
            Pager.PLATE -> drawPlate(c, j, side)
            Pager.TISSUE -> { drawPlate(c, j, side); drawTissue(c, j, side, back = false, flat = true) }
            Pager.LYING -> drawTissue(c, j, side, back = true, flat = true)
        }
    }

    private fun turnSound(quick: Boolean) { if (leafTissue) paper?.tissue() else paper?.turn(quick) }

    /** The page itself on [side], edge to edge (the leaf a plate is printed on). */
    private fun pageArea(side: Int): RectF = when (mode) {
        Mode.SIDE -> if (side == 0) RectF(0f, 0f, split - gutterW / 2, height.toFloat()) else RectF(split + gutterW / 2, 0f, width.toFloat(), height.toFloat())
        Mode.STACK -> if (side == 0) RectF(0f, 0f, width.toFloat(), split - gutterW / 2) else RectF(0f, split + gutterW / 2, width.toFloat(), height.toFloat())
        Mode.SINGLE -> RectF(0f, 0f, width.toFloat(), height.toFloat())
    }

    /** A plate laid out on its page: the picture, the platemark round it, and the words beneath. */
    private class PlateSet(val img: RectF, val mark: RectF, val labelY: Float, val cap: StaticLayout?, val capY: Float, val credit: String, val creditY: Float)

    private val capPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val creditPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)

    private fun plateSet(j: Int, side: Int): PlateSet {
        val area = pageArea(side)
        val key = (j.toLong() shl 40) or (side.toLong() shl 36) or (area.width().toLong() shl 18) or area.height().toLong()
        plateSets[key]?.let { return it }
        val body = paint.textSize
        val outer = max(26f * dp, area.width() * .08f)
        val inner = 30f * dp
        val single = mode != Mode.SIDE
        val l = area.left + if (single || side == 0) outer else inner
        val r = area.right - if (single || side == 1) outer else inner
        val top = textRects[0].top; val bottom = textRects[0].bottom
        val pad = 9f * dp
        // The words beneath: the caption, its credit split off and set apart as an engraver's imprint
        val raw = plateCaps.getOrElse(j) { "" }
        val m = Regex("""\s*\(([^()]{2,80})\)\s*$""").find(raw)
        val credit = (m?.groupValues?.get(1) ?: "").uppercase()
        val capText = (if (m != null) raw.substring(0, m.range.first) else raw).trim()
        capPaint.apply { typeface = Kit.sans(context, 400); textSize = body * .8f; textSkewX = -.18f; color = Stock.MUTED }
        creditPaint.apply { typeface = Kit.sans(context, 500); textSize = 8.5f * dp * resources.configuration.fontScale; letterSpacing = .2f; color = Stock.MUTED }
        labelPaint.apply { typeface = Kit.sans(context, 500); textSize = 10.5f * dp * resources.configuration.fontScale; letterSpacing = .26f; color = Stock.ACCENT }
        val capW = min(r - l, body * .8f * 34f).toInt().coerceAtLeast(40)
        val cap = capText.takeIf { it.isNotEmpty() }?.let {
            StaticLayout.Builder.obtain(it, 0, it.length, capPaint, capW)
                .setAlignment(Layout.Alignment.ALIGN_CENTER).setLineSpacing(0f, 1.3f).setIncludePad(false)
                .setMaxLines(6).setEllipsize(TextUtils.TruncateAt.END).setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NORMAL).build()
        }
        val labelH = labelPaint.textSize * 1.2f
        val below = pad + 18f * dp + labelH + (cap?.let { 9f * dp + it.height } ?: 0f) + (if (credit.isNotEmpty()) 10f * dp + creditPaint.textSize else 0f)
        val maxW = (r - l) - 2 * pad
        val maxH = (bottom - top) - pad - below
        val a = plateAspect.getOrElse(j) { 1.5f }
        var iw = min(maxW, maxH * a); var ih = iw / a
        if (ih < 40f * dp) { ih = 40f * dp; iw = ih * a }
        val group = pad + ih + below
        // Hung a little above the middle, as a printer hangs a plate (the optical centre)
        val gTop = top + ((bottom - top) - group).coerceAtLeast(0f) * .42f
        val img = RectF((l + r) / 2 - iw / 2, gTop + pad, (l + r) / 2 + iw / 2, gTop + pad + ih)
        val mark = RectF(img).apply { inset(-pad, -pad) }
        val labelY = mark.bottom + 18f * dp + labelPaint.textSize * .8f
        val capY = labelY + labelPaint.textSize * .4f + 9f * dp
        val creditY = capY + (cap?.height ?: 0) + 10f * dp + creditPaint.textSize * .8f
        return PlateSet(img, mark, labelY, cap, capY, credit, creditY).also { plateSets[key] = it }
    }

    private fun roman(n: Int): String {
        val v = intArrayOf(1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1)
        val s = arrayOf("M", "CM", "D", "CD", "C", "XC", "L", "XL", "X", "IX", "V", "IV", "I")
        var k = n; val sb = StringBuilder()
        for (i in v.indices) while (k >= v[i]) { sb.append(s[i]); k -= v[i] }
        return sb.toString()
    }

    private val platePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val markPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    /**
     * A plate, printed alone on its leaf: heavier, smoother stock than the text pages (the grain
     * calmed), the picture pressed into the paper inside a platemark, as an intaglio plate leaves
     * its bevelled edge; beneath it "PLATE III" in champagne capitals, the caption slanted, and the
     * credit set apart. Plates carry no running head and no folio.
     */
    private fun drawPlate(c: Canvas, j: Int, side: Int) {
        val area = pageArea(side)
        val ps = plateSet(j, side)
        // Coated stock: smoother and a touch brighter than the text paper
        markPaint.style = Paint.Style.FILL; markPaint.shader = null
        markPaint.color = if (Kit.dark) withAlpha(Stock.INK and 0xFFFFFF, .025f) else withAlpha(0xFFFFFF, .22f)
        c.drawRect(area, markPaint)
        val rad = 2.2f * dp
        // The platemark: the paper pressed down where the plate met it, a little smoother still
        markPaint.color = if (Kit.dark) ColorUtils.blendARGB(Stock.GROUND, Stock.INK, .045f) else ColorUtils.blendARGB(Stock.GROUND, 0xFFFFFFFF.toInt(), .42f)
        c.drawRoundRect(ps.mark, rad, rad, markPaint)
        // Its walls: light from the top left, so the upper and left walls of the recess are in shade,
        // the lower and right ones lit; outside it, the lip catches the light the other way
        markPaint.style = Paint.Style.STROKE; markPaint.strokeWidth = max(1f, .9f * dp)
        val shade = withAlpha(0x000000, if (Kit.dark) .45f else .2f)
        val lit = if (Kit.dark) withAlpha(0xF3ECDD, .10f) else withAlpha(0xFFFFFF, .85f)
        val m = RectF(ps.mark).apply { inset(.5f * dp, .5f * dp) }
        val o = RectF(ps.mark).apply { inset(-.9f * dp, -.9f * dp) }
        fun walls(rr: RectF, tl: Int, br: Int) {
            markPaint.color = tl
            c.drawLine(rr.left + rad, rr.top, rr.right - rad, rr.top, markPaint); c.drawLine(rr.left, rr.top + rad, rr.left, rr.bottom - rad, markPaint)
            markPaint.color = br
            c.drawLine(rr.left + rad, rr.bottom, rr.right - rad, rr.bottom, markPaint); c.drawLine(rr.right, rr.top + rad, rr.right, rr.bottom - rad, markPaint)
        }
        walls(m, shade, lit)
        walls(o, withAlpha(lit and 0xFFFFFF, (lit ushr 24) / 255f * .7f), withAlpha(0x000000, if (Kit.dark) .25f else .06f))
        markPaint.style = Paint.Style.FILL
        // The picture (until it is decoded, the plate stands empty: the pressed recess alone)
        plateBitmap(j)?.let { b ->
            platePaint.colorFilter = if (Kit.dark) android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply { setScale(.76f, .74f, .70f, 1f) }) else null
            c.drawBitmap(b, null, ps.img, platePaint)
        }
        // The words beneath
        labelPaint.color = Stock.ACCENT; labelPaint.textAlign = Paint.Align.CENTER
        c.drawText("PLATE ${roman(j + 1)}", ps.img.centerX(), ps.labelY, labelPaint)
        ps.cap?.let { cap ->
            capPaint.color = Stock.MUTED
            c.save(); c.translate(ps.img.centerX() - cap.width / 2f, ps.capY); cap.draw(c); c.restore()
        }
        if (ps.credit.isNotEmpty()) {
            creditPaint.color = withAlpha(Stock.MUTED and 0xFFFFFF, .8f); creditPaint.textAlign = Paint.Align.CENTER
            val fitted = TextUtils.ellipsize(ps.credit, creditPaint, ps.mark.width(), TextUtils.TruncateAt.END).toString()
            c.drawText(fitted, ps.img.centerX(), ps.creditY, creditPaint)
        }
    }

    private var fibres: Paint? = null
    private var fibresFor = 0

    /** The tissue's fibres: a tile of fine, pale, curling strands and soft clouding, as glassine has held to the light. */
    private fun fibres(): Paint {
        val key = (if (Kit.dark) 1 else 0) + (dp * 100).toInt() * 2
        fibres?.takeIf { fibresFor == key }?.let { return it }
        val n = 380
        val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        val cv = Canvas(b)
        val rnd = java.util.Random(1213)
        val fp = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        val path = android.graphics.Path()
        val tone = if (Kit.dark) 0xF3ECDD else 0xFFFFFF
        // Clouding first: the uneven formation of thin paper
        val k = if (Kit.dark) .45f else 1f
        repeat(18) {
            val x = rnd.nextFloat() * n; val y = rnd.nextFloat() * n; val rr = 30f + rnd.nextFloat() * 70f
            val g = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = android.graphics.RadialGradient(x, y, rr, withAlpha(tone, k * (.012f + rnd.nextFloat() * .02f)), 0, Shader.TileMode.CLAMP) }
            for (dx in -1..1) for (dy in -1..1) { cv.save(); cv.translate(dx * n.toFloat(), dy * n.toFloat()); cv.drawCircle(x, y, rr, g); cv.restore() }
        }
        repeat(420) {
            val x = rnd.nextFloat() * n; val y = rnd.nextFloat() * n
            val len = 5f + rnd.nextFloat() * 22f; val ang = rnd.nextFloat() * 6.283f
            val bend = (rnd.nextFloat() - .5f) * len * .8f
            path.reset(); path.moveTo(x, y)
            val ex = x + len * kotlin.math.cos(ang); val ey = y + len * kotlin.math.sin(ang)
            path.quadTo((x + ex) / 2 - bend * kotlin.math.sin(ang), (y + ey) / 2 + bend * kotlin.math.cos(ang), ex, ey)
            fp.strokeWidth = .5f + rnd.nextFloat() * .8f
            fp.color = if (rnd.nextFloat() < .8f) withAlpha(tone, k * (.05f + rnd.nextFloat() * .09f)) else withAlpha(0x000000, if (Kit.dark) .06f else .02f)
            for (dx in -1..1) for (dy in -1..1) { cv.save(); cv.translate(dx * n.toFloat(), dy * n.toFloat()); cv.drawPath(path, fp); cv.restore() }
        }
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            shader = android.graphics.BitmapShader(b, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply {
                setLocalMatrix(Matrix().apply { setScale(dp / 2.2f, dp / 2.2f) })
            }
        }
        fibres = p; fibresFor = key
        return p
    }

    private val tissuePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    /**
     * The tissue over plate [j], lying on [side]: glassine, a little short of the fore-edge as a guard
     * is trimmed (that sliver of plate paper is where you take it). Lying on the plate it lets the
     * picture read softly through. [back]: turned, lying on the facing page, its underside up, carrying
     * the plate's offset, faint and mirrored across the spine. [flat]: lying still, so its fore-edge
     * casts a hairline shadow on the paper beneath.
     */
    private fun drawTissue(c: Canvas, j: Int, side: Int, back: Boolean, flat: Boolean = false) {
        val area = pageArea(side)
        val short = 7f * dp
        val t = RectF(area)
        val foreLeft = mode == Mode.SIDE && side == 0
        if (foreLeft) t.left += short else t.right -= short
        // The offset on its underside: the plate, mirrored across the spine, as ink left on the tissue
        if (back && mode == Mode.SIDE) plateBitmap(j)?.let { b ->
            val ps = plateSet(j, 1)
            c.save()
            c.clipRect(t)
            c.scale(-1f, 1f, split, 0f)
            platePaint.colorFilter = android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply { setSaturation(0f) })
            platePaint.alpha = if (Kit.dark) 16 else 20
            c.drawBitmap(b, null, ps.img, platePaint)
            platePaint.alpha = 255
            c.restore()
        }
        // The sheet: pale, mostly clear
        val base = if (Kit.dark) ColorUtils.blendARGB(Stock.GROUND, Stock.INK, .17f) else ColorUtils.blendARGB(Stock.GROUND, 0xFFFFFFFF.toInt(), .5f)
        tissuePaint.shader = null
        tissuePaint.color = withAlpha(base and 0xFFFFFF, if (Kit.dark) .66f else .60f)
        c.drawRect(t, tissuePaint)
        c.drawRect(t, fibres())
        // Glassine's sheen: a broad, soft band of light across it
        tissuePaint.shader = LinearGradient(t.left, t.top, t.right, t.bottom,
            intArrayOf(0, withAlpha(0xFFFFFF, if (Kit.dark) .045f else .16f), 0, withAlpha(0xFFFFFF, if (Kit.dark) .025f else .07f), 0),
            floatArrayOf(.12f, .34f, .52f, .7f, .86f), Shader.TileMode.CLAMP)
        c.drawRect(t, tissuePaint)
        tissuePaint.shader = null
        // Its fore-edge, and the hairline of shadow it lays on the paper beneath
        val fx = if (foreLeft) t.left else t.right
        val dir = if (foreLeft) -1f else 1f
        if (flat) {
            tissuePaint.shader = LinearGradient(fx, 0f, fx + dir * 3.5f * dp, 0f, withAlpha(0x000000, if (Kit.dark) .30f else .07f), 0, Shader.TileMode.CLAMP)
            c.drawRect(min(fx, fx + dir * 3.5f * dp), t.top, max(fx, fx + dir * 3.5f * dp), t.bottom, tissuePaint)
            tissuePaint.shader = null
        }
        line.strokeWidth = .8f * dp
        line.color = if (Kit.dark) withAlpha(0xF3ECDD, .16f) else withAlpha(0x000000, .08f)
        c.drawLine(fx, t.top, fx, t.bottom, line)
    }

    /** Plate [j]'s picture if decoded; otherwise asks for it and returns null (the leaf shows an empty plate meanwhile). */
    private fun plateBitmap(j: Int): Bitmap? {
        synchronized(plateCache) { plateCache[j]?.let { return it } }
        warm(j)
        return null
    }

    private fun warm(j: Int) {
        if (j !in plateFiles.indices) return
        synchronized(plateCache) { if (plateCache.containsKey(j)) return }
        if (!platePending.add(j)) return
        val f = plateFiles[j]
        // Decoded at about the page's size, no larger: sharp on the main screen, light on memory
        val w = (if (mode == Mode.SIDE) width / 2 else width).coerceAtLeast(400); val h = height.coerceAtLeast(400)
        plateWorker.execute {
            val b = runCatching { Plates.decode(f, w, h) }.getOrNull()
            post {
                platePending.remove(j)
                if (b != null && plateFiles.getOrNull(j) == f) { synchronized(plateCache) { plateCache[j] = b }; invalidate() }
            }
        }
    }

    /** The plates on the spreads either side of this one, decoded before they're turned to. */
    private fun warmPlates() {
        for (s in (spread - 2)..(spread + 3)) spreads.getOrNull(s)?.forEach { if (Pager.isPlate(it)) warm(Pager.plateOf(it)) }
    }

    // ---- Dog-ears

    /** The top outer corner of the page on [side]: x, y, and which way is inward along the top. */
    private fun corner(side: Int): FloatArray = when (mode) {
        Mode.SINGLE -> floatArrayOf(width.toFloat(), 0f, -1f)
        Mode.SIDE -> if (side == 0) floatArrayOf(0f, 0f, 1f) else floatArrayOf(width.toFloat(), 0f, -1f)
        Mode.STACK -> if (side == 0) floatArrayOf(width.toFloat(), 0f, -1f) else floatArrayOf(width.toFloat(), split + gutterW / 2, -1f)
    }

    private fun pageW(side: Int) = when (mode) {
        Mode.SIDE -> if (side == 0) split - gutterW / 2 else width - split - gutterW / 2
        else -> width.toFloat()
    }
    private fun pageH(side: Int) = when (mode) {
        Mode.STACK -> if (side == 0) split - gutterW / 2 else height - split - gutterW / 2
        else -> height.toFloat()
    }
    /** As far as a fold may go: a quarter of the page down, nearly half across. */
    private fun maxAlong(side: Int) = pageW(side) * .45f
    private fun maxDown(side: Int) = pageH(side) * .25f

    private fun pageStart(page: Int) = layout?.getLineStart(starts[page]) ?: 0
    private fun pageEnd(page: Int) = if (page + 1 < starts.size) pageStart(page + 1) else Int.MAX_VALUE
    private fun markOn(page: Int): Mark? = article?.marks?.firstOrNull { it.offset >= pageStart(page) && it.offset < pageEnd(page) }

    private fun pageOnSide(side: Int): Int? = if (mode == Mode.SINGLE && side == 1) null else pageAt(spread, side)

    private fun drawEar(c: Canvas, page: Int, side: Int) {
        val k = corner(side)
        val live = folding && cornerSide == side && pageOnSide(side) == page && leafA < 0 && slipA < 0
        if (live) {
            DogEar.crease(foldU, foldW, maxAlong(side), maxDown(side))?.let { DogEar.draw(c, k[0], k[1], k[2], it[0], it[1], dp) }
            return
        }
        markOn(page)?.let { DogEar.draw(c, k[0], k[1], k[2], it.along * dp, it.down * dp, dp); return }
        if (fadePage == page) fadeMark?.let { DogEar.draw(c, k[0], k[1], k[2], it.along * dp * fadeK, it.down * dp * fadeK, dp) }
    }

    /** The side whose top outer corner is under (x, y), within a finger's reach. */
    private fun cornerAt(x: Float, y: Float): Int {
        if (!canFold || closed || leafA >= 0 || slipA >= 0) return -1
        val reach = 56f * dp
        for (side in 0..1) {
            val page = pageOnSide(side) ?: continue
            val k = corner(side)
            val u = (x - k[0]) * k[2]; val w = y - k[1]
            val m = markOn(page)
            if (m != null) continue        // a folded corner is unfolded by a tap on it
            if (u in -8f * dp..reach && w in -8f * dp..reach) return side
        }
        return -1
    }

    /** A tap on a folded corner unfolds it. */
    private fun tapOnEar(x: Float, y: Float): Boolean {
        if (closed || leafA >= 0 || slipA >= 0) return false
        for (side in 0..1) {
            val page = pageOnSide(side) ?: continue
            val m = markOn(page) ?: continue
            val k = corner(side)
            if (DogEar.hit(x, y, k[0], k[1], k[2], m.along * dp, m.down * dp, 14f * dp)) { unmark(page, m); return true }
        }
        return false
    }

    private fun mark(side: Int) {
        val page = pageOnSide(side) ?: return
        val cr = DogEar.crease(foldU, foldW, maxAlong(side), maxDown(side)) ?: return
        if (kotlin.math.hypot(foldU, foldW) < 26f * dp) return
        val a = article ?: return
        markOn(page)?.let { a.marks.remove(it) }
        a.marks += Mark(pageStart(page), cr[0] / dp, cr[1] / dp)
        a.marks.sortBy { it.offset }
        paper?.fold()
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        onMarks?.invoke(); record()
    }

    private fun unmark(page: Int, m: Mark) {
        article?.marks?.remove(m)
        fadeMark = m; fadePage = page
        ValueAnimator.ofFloat(1f, 0f).apply {
            duration = 260; interpolator = Kit.ease
            addUpdateListener { fadeK = it.animatedValue as Float; invalidate() }
            addListener(object : AnimatorListenerAdapter() { override fun onAnimationEnd(an: Animator) { fadeMark = null; fadePage = -1; invalidate() } })
            start()
        }
        paper?.fold()
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        onMarks?.invoke(); record()
    }

    /** The opening words of the page starting at [off], for the list of marks. */
    fun wordsAt(off: Int): String {
        val t = layout?.text ?: return ""
        val at = off.coerceIn(0, t.length)
        val s = t.subSequence(at, (at + 90).coerceAtMost(t.length)).toString().replace('\n', ' ').trim()
        return if (at + 90 < t.length) s.substringBeforeLast(' ') + "…" else s
    }

    /** The words of a marked passage, cut to [max] characters at a word. */
    fun passage(start: Int, end: Int, max: Int): String {
        val t = plain
        val s = t.substring(start.coerceIn(0, t.length), end.coerceIn(0, t.length)).replace('\n', ' ').trim()
        return if (s.length <= max) s else s.take(max).substringBeforeLast(' ') + "…"
    }

    fun fractionAt(off: Int): Float = layout?.text?.length?.takeIf { it > 0 }?.let { off.toFloat() / it } ?: 0f

    private var beckonS = 0; private var beckonE = 0; private var beckonK = 0f
    private var beckonAnim: ValueAnimator? = null

    /** Draws the eye to a passage (opened from Zibaldone): a wash that breathes in and out twice. */
    fun beckon(s: Int, e: Int) {
        beckonAnim?.cancel()
        beckonS = s; beckonE = e
        record()
        beckonAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2200; startDelay = 420
            addUpdateListener { v ->
                val t = v.animatedFraction
                // two breaths, the second softer
                beckonK = if (t < .5f) sin(t * 2 * PI.toFloat()).let { it * it } else .65f * sin((t - .5f) * 2 * PI.toFloat()).let { it * it }
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationStart(an: Animator) { performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
                override fun onAnimationEnd(an: Animator) { beckonK = 0f; invalidate() }
            })
            start()
        }
    }

    /** Opens the book at [off] (a mark), as if you'd turned to it. */
    fun goTo(off: Int) {
        settleNow()
        closeLink()
        offset = off
        held = null
        relayout()
        moved()
    }

    private fun drawProgress(c: Canvas) {
        if (spreads.getOrNull(spread) == null) return
        val p = reachedAt.getOrElse(spread) { 1 }.toFloat() / starts.size.coerceAtLeast(1)
        line.color = withAlpha(Stock.ACCENT and 0xFFFFFF, .55f * chromeAlpha + .15f)
        line.strokeWidth = max(1f, dp)
        val y = height - line.strokeWidth
        c.drawLine(0f, y, width * p, y, line)
    }

    // ---- Turning and touch

    /** A tap or a key: the leaf turns over by itself, lifted from its lower corner. */
    fun turn(dir: Int): Boolean {
        if (closed) { changeCover(dir); return true }
        if (hasSelection) clearSelection()
        closeLink()
        settleNow()
        val target = spread + dir
        if (target < 0 || target >= spreads.size) return false
        val quick = concentrato()
        val ms = if (quick) 300L else 720L
        if (mode == Mode.SINGLE && dir < 0) {
            // One page is a magazine folded back on itself: the page before is behind it, and comes
            // round the fold (the left edge) and out over this one, its print towards you
            beginSlip(target)
            spread = target
            moved()
            turnSound(quick)
            slide(width.toFloat(), ms, landed = true)
            return true
        }
        beginLeaf(min(spread, target), if (dir > 0) 1 else -1)
        leaf.take(leaf.len, leaf.breadth * .8f)
        spread = target
        moved()
        turnSound(quick)
        sweep(-leaf.grabU, leaf.grabV, arc = leaf.breadth * .09f, ms = ms, landed = true)
        return true
    }

    /** Concentrato: turning fast, only the text stays. True when this turn follows the last closely. */
    private fun concentrato(): Boolean {
        val now = System.currentTimeMillis()
        val quick = now - lastTurnAt < 450
        lastTurnAt = now
        if (quick) fadeChrome(0f, Kit.QUICK)
        removeCallbacks(restoreChrome)
        postDelayed(restoreChrome, 900)
        return quick
    }

    /** The place is now the spread on screen: tell the activity, and the walk. */
    private fun moved() {
        val sp = spreads[spread]
        val left = if (sp[0] >= 0) sp[0] else sp[1]
        if (left >= 0) {
            layout?.let { offset = it.getLineStart(starts[left]) }
            held = null
        } else {
            // On a plate's leaves the place in the text stays where it was; the plate is remembered
            // so a fold or a turn of the phone keeps it open
            held = if (Pager.isPlate(sp[1])) sp[1] else sp[0]
        }
        onMoved?.invoke(offset, reachedAt.getOrElse(spread) { 1 }.toFloat() / starts.size)
        warmPlates()
        record()
    }

    // ---- The leaf

    private val across get() = mode != Mode.STACK
    private val turnAcross get() = closed || across
    private val turnSplit get() = if (closed) jacketRect().left else split

    /** Places a leaf point (distance from the spine on the side it started, position along the spine) on the screen. */
    private val toScreen: (Float, Float, FloatArray) -> Unit = { u, v, out ->
        val d = sigma * u
        if (turnAcross) { out[0] = turnSplit + d; out[1] = v } else { out[0] = v; out[1] = turnSplit + d }
    }
    private fun frameU(x: Float, y: Float) = sigma * ((if (turnAcross) x else y) - turnSplit)
    private fun frameV(x: Float, y: Float) = if (turnAcross) y else x

    /**
     * Prints both sides of the sheet between spread [a] and the next: its recto is [a]'s right page,
     * its verso the next one's left (on one page, plain paper), each with the other's print faintly
     * through it. [side] is the side it starts on.
     */
    private fun beginLeaf(a: Int, side: Int) {
        leafA = a; sigma = side
        val len = if (across) max(split, width - split) else max(split, height - split)
        val breadth = if (across) height.toFloat() else width.toFloat()
        leaf.size(len, breadth)
        val w = ceil(len).toInt().coerceAtLeast(1); val h = breadth.toInt().coerceAtLeast(1)
        fun bmp(old: Bitmap?) = old?.takeIf { it.width == w && it.height == h } ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        // A lifted sheet catches more light than the page it leaves: at night that is what shows it
        val paperColour = if (Kit.dark) ColorUtils.blendARGB(Stock.GROUND, Stock.INK, .085f) else Stock.GROUND
        // From the screen into a leaf frame: u from the spine outwards on the recto (k = 1) or verso (k = -1) side
        fun frame(k: Float) = Matrix().apply {
            setValues(if (across) floatArrayOf(k, 0f, -k * split, 0f, 1f, 0f, 0f, 0f, 1f)
                      else floatArrayOf(0f, k, -k * split, 1f, 0f, 0f, 0f, 0f, 1f))
        }
        val single = mode == Mode.SINGLE
        val r = bmp(rectoBmp).also { rectoBmp = it }
        // Tavole: the tissue is a leaf too, but thin and translucent: the plate shows through it as it goes
        val sd0 = if (single) 0 else 1
        val face = slotAt(a, sd0)
        leafTissue = face != null && Pager.isPlate(face) && Pager.faceOf(face) == Pager.TISSUE
        if (leafTissue) {
            val j = Pager.plateOf(face!!)
            r.eraseColor(0)
            Canvas(r).apply { concat(frame(1f)); drawTissue(this, j, sd0, back = false) }
            val vs = bmp(versoBmp).also { versoBmp = it }
            vs.eraseColor(0)
            if (single) Canvas(vs).drawBitmap(r, 0f, 0f, null)
            else Canvas(vs).apply { concat(frame(-1f)); drawTissue(this, j, 0, back = true) }
            leaf.front = if (side > 0) r else vs
            leaf.back = if (side > 0) vs else r
            leaf.shaders()
            return
        }
        Canvas(r).apply {
            drawColor(paperColour); drawPaint(grain()); concat(frame(1f))
            val sd = if (single) 0 else 1
            slotAt(a, sd)?.let { drawSlot(this, it, sd) }
        }
        val vs = bmp(versoBmp).also { versoBmp = it }
        Canvas(vs).apply {
            drawColor(paperColour); drawPaint(grain())
            if (!single) { save(); concat(frame(-1f)); slotAt(a + 1, 0)?.let { drawSlot(this, it, 0) }; restore() }
            // On one page the sheet's back is all you see as it goes: let its print show through
            // more, as thin paper does held to the light, so the page never turns blank
            drawBitmap(r, 0f, 0f, Paint().apply { alpha = if (single) (if (Kit.dark) 60 else 72) else if (Kit.dark) 8 else 11 })
        }
        // Show-through the other way too, now the verso is printed
        if (!single) Canvas(r).drawBitmap(vs, 0f, 0f, Paint().apply { alpha = if (Kit.dark) 6 else 8 })
        leaf.front = if (side > 0) r else vs
        leaf.back = if (side > 0) vs else r
        leaf.shaders()
    }

    // ---- One page, going back: the page before, from behind the fold

    /** Prints page [a] as it lies on the screen, to be drawn out from behind the left edge. */
    private fun beginSlip(a: Int, holdV: Float = height * .72f) {
        slipA = a; slipX = 0f
        val w = width.coerceAtLeast(1); val h = height.coerceAtLeast(1)
        val b = slipBmp?.takeIf { it.width == w && it.height == h } ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val face = slotAt(a, 0)
        leafTissue = face != null && Pager.isPlate(face) && Pager.faceOf(face) == Pager.TISSUE
        if (leafTissue) {
            // The tissue swung back over the plate: only the tissue moves
            b.eraseColor(0); drawTissue(Canvas(b), Pager.plateOf(face!!), 0, back = false)
        } else Canvas(b).apply { drawColor(Stock.GROUND); drawPaint(grain()); face?.let { drawSlot(this, it, 0) } }
        slipBmp = b
        swing.set(b, holdV)
    }

    /**
     * The page before (or previous cover), swung back over the spine and laid on what's beneath
     * (see [Swing]): its fore-edge has come [slipX] onto the page.
     */
    private fun drawSlip(c: Canvas) {
        if (slipJacket) {
            drawJacket(c, jacketUnder)
            val r = jacketRect()
            val p = swing.progressFor(slipX.coerceIn(0f, r.width()))
            if (p <= 0f) return
            c.save()
            c.translate(r.left, r.top)
            swing.gloss = if (Kit.dark) .28f else .18f
            swing.drawShadow(c, p, Kit.dark)
            swing.shape(p, Kit.dark)
            swing.draw(c, if (Kit.dark) withAlpha(0xF3ECDD, .28f) else withAlpha(0x000000, .14f))
            c.restore()
            return
        }
        val w = width.toFloat()
        slotAt(slipA + 1, 0)?.let { drawSlot(c, it, 0) }
        val p = swing.progressFor(slipX.coerceIn(0f, w))
        if (p <= 0f) return
        swing.gloss = if (Kit.dark) .30f else .16f
        swing.drawShadow(c, p, Kit.dark)
        swing.shape(p, Kit.dark)
        swing.draw(c, if (Kit.dark) withAlpha(0xF3ECDD, .30f) else withAlpha(0x000000, .12f))
    }

    /**
     * For the emulator walk: the back swing photographed at several moments, on one page, into
     * [dir]/swing-<percent>.png (the fore-edge that far across).
     */
    fun swingFrames(dir: java.io.File) {
        if (mode != Mode.SINGLE || spread <= 0 || width < 1) return
        settleNow()
        beginSlip(spread - 1)
        for (f in intArrayOf(8, 20, 35, 50, 65, 80, 92)) {
            slipX = width * f / 100f
            val b = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            draw(Canvas(b))
            java.io.File(dir, "swing-$f.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        slipA = -1; invalidate()
    }

    /** Carries the fore-edge to [to] (the right edge: laid down; 0: back behind the fold). */
    private fun slide(to: Float, ms: Long, landed: Boolean) {
        slipAnim?.run { removeAllListeners(); cancel() }
        val from = slipX
        slipAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ms
            interpolator = if (from == 0f) Kit.ease else android.view.animation.DecelerateInterpolator(1.6f)
            addUpdateListener { slipX = from + (to - from) * (it.animatedValue as Float); invalidate() }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(an: Animator) {
                    slipA = -1; slipJacket = false; slipAnim = null
                    invalidate()
                    if (landed) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
            })
            start()
        }
    }

    private fun pageAt(s: Int, side: Int): Int? = spreads.getOrNull(s)?.get(side)?.takeIf { it >= 0 }

    private fun drawTurn(c: Canvas) {
        val a = leafA
        // Beneath: this spread's left page, and the next one's right page (on one page, the page
        // beneath; under the jacket, the design waiting below)
        if (fromJacket) drawJacket(c, jacketUnder)
        else if (mode == Mode.SINGLE) slotAt(a + 1, 0)?.let { drawSlot(c, it, 0) }
        else {
            slotAt(a, 0)?.let { drawSlot(c, it, 0) }
            slotAt(a + 1, 1)?.let { drawSlot(c, it, 1) }
        }
        leaf.shape(toScreen)
        // The phone turned: the book stands small with room beside it, so a cover going over is seen
        // past the spine. It fades as it goes behind the stack, rather than lying there and vanishing
        val beside = fromJacket && jacketRect().left > 0f
        val gone = if (beside) ((leaf.progress - .5f) / .45f).coerceIn(0f, 1f) else 0f
        if (beside) c.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(), (255 * (1f - gone * gone * (3 - 2 * gone))).toInt())
        // A tissue is glassine: it catches more light and casts far less shadow than a page
        val t = leafTissue && !fromJacket
        leaf.gloss = if (t) (if (Kit.dark) .42f else .38f) else if (Kit.dark) .30f else .22f
        leaf.drawShadow(c, toScreen, (if (Kit.dark) .55f else .2f) * (if (t) .3f else 1f), width, height)
        leaf.draw(c)
        // The sheet's edge: lit at night, a hair darker by day, so it reads as paper over paper
        leaf.drawEdge(c, if (Kit.dark) withAlpha(0xF3ECDD, if (t) .16f else .28f) else withAlpha(0x000000, if (t) .06f else .10f), .9f * dp)
        if (beside) c.restore()
    }

    /** Carries the hand to (u, v) in the leaf's frame, the corner rising by [arc] on the way. */
    private fun sweep(u: Float, v: Float, arc: Float, ms: Long, landed: Boolean, done: (() -> Unit)? = null) {
        leafAnim?.run { removeAllListeners(); cancel() }
        val u0 = leaf.handU; val v0 = leaf.handV
        leafAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ms
            interpolator = if (arc > 0f) Kit.ease else android.view.animation.DecelerateInterpolator(1.6f)
            addUpdateListener {
                val t = it.animatedValue as Float
                leaf.hold(u0 + (u - u0) * t, v0 + (v - v0) * t - arc * kotlin.math.sin(PI * t).toFloat())
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(an: Animator) {
                    leafA = -1
                    done?.invoke()
                    invalidate()
                    if (landed) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
            })
            start()
        }
    }

    /** Ends any turn at once, the leaf where it was going. */
    private fun settleNow() {
        leafAnim?.run { removeAllListeners(); cancel() }
        leafAnim = null; leafA = -1; fromJacket = false
        slipAnim?.run { removeAllListeners(); cancel() }
        slipAnim = null; slipA = -1; slipJacket = false
        spring.stop(); leaf.speed = 0f
    }

    // ---- The jacket

    private fun style(): Int = article?.let { if (it.cover >= 0) it.cover else Jacket.auto(it) } ?: 0

    /** Where the jacket sits: the whole cover screen upright; turned, a book standing in the middle. */
    private fun jacketRect(): RectF = if (width <= height) RectF(0f, 0f, width.toFloat(), height.toFloat())
        else (height * .66f).let { bw -> RectF((width - bw) / 2, 0f, (width + bw) / 2, height.toFloat()) }

    private fun jacket(style: Int): Bitmap {
        val idx = Math.floorMod(style, Jacket.names.size)
        val r = jacketRect(); val w = r.width().toInt().coerceAtLeast(1); val h = r.height().toInt().coerceAtLeast(1)
        synchronized(jackets) {
            jackets[idx]?.takeIf { it.width == w && it.height == h }?.let { return it }
        }
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val t0 = System.nanoTime()
        article?.let { Jacket.draw(Canvas(b), w, h, it, context, idx) }
        // Read by the emulator walk: only the first cover should ever be drawn while you wait
        if (BuildConfig.DEBUG) android.util.Log.i("DorsoCover", "drawn on the spot: ${Jacket.names[idx]} in ${(System.nanoTime() - t0) / 1_000_000} ms")
        synchronized(jackets) { jackets[idx] = b }
        return b
    }

    /**
     * Draws the cover on show and its neighbours (two each way) off the UI thread, so every swipe
     * starts at full speed; covers further off are let go, so leafing through all of them never
     * holds more than five at once.
     */
    private fun warmJackets() {
        val a = article?.copy() ?: return
        val r = jacketRect(); val w = r.width().toInt(); val h = r.height().toInt()
        if (w < 2 || h < 2) return
        val gen = jacketGen; val n = Jacket.names.size; val cur = style()
        val near = intArrayOf(0, 1, -1, 2, -2).map { Math.floorMod(cur + it, n) }
        synchronized(jackets) { jackets.keys.retainAll(near.toSet()) }
        for (idx in near) {
            val ready = synchronized(jackets) { jackets[idx]?.let { it.width == w && it.height == h } == true }
            if (ready || !synchronized(jacketPending) { jacketPending.add(idx) }) continue
            runCatching {
                jacketWorker.execute {
                    val b = if (gen != jacketGen) null else runCatching {
                        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { Jacket.draw(Canvas(it), w, h, a, context, idx) }
                    }.getOrNull()
                    if (gen == jacketGen) {
                        synchronized(jacketPending) { jacketPending.remove(idx) }
                        if (b != null) synchronized(jackets) { if (idx !in jackets) jackets[idx] = b }
                    }
                }
            }
        }
    }

    /** Cached Visconti-green endpaper lattice for the inside of the turning cover. */
    private fun endpaper(w: Int, h: Int): Bitmap {
        endpaperBmp?.takeIf { it.width == w && it.height == h }?.let { return it }
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(b).apply {
            drawColor(Kit.Fixed.VISCONTI_GREEN)
            val l = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(Kit.Fixed.CHAMPAGNE and 0xFFFFFF, .12f); strokeWidth = dp * .8f }
            val step = 18f * dp
            var k = -h.toFloat()
            while (k < w + h) { drawLine(k, 0f, k + h, h.toFloat(), l); drawLine(k + h, 0f, k, h.toFloat(), l); k += step }
        }
        endpaperBmp = b
        return b
    }

    private fun drawJacket(c: Canvas, style: Int) {
        val r = jacketRect()
        if (r.width() < width) {
            // Turned: the book stands on its own, a soft shadow falling to its right and a breath on its left
            for ((x0, x1, a) in listOf(Triple(r.right, r.right + 26 * dp, if (Kit.dark) .55f else .26f), Triple(r.left, r.left - 10 * dp, if (Kit.dark) .35f else .12f))) {
                val deep = withAlpha(0x000000, a)
                shade.shader = android.graphics.LinearGradient(x0, 0f, x1, 0f, intArrayOf(deep, withAlpha(0x000000, a * .35f), 0), floatArrayOf(0f, .4f, 1f), android.graphics.Shader.TileMode.CLAMP)
                shade.color = -0x1000000
                c.drawRect(min(x0, x1), r.top, max(x0, x1), r.bottom, shade)
            }
            shade.shader = null
        }
        c.drawBitmap(jacket(style), r.left, r.top, null)
    }

    /**
     * The cover turning forward on [Leaf]: the current jacket on its front, the cached Visconti
     * endpaper inside, and the next design ([to]) waiting underneath.
     */
    private fun beginJacket(from: Int, to: Int) {
        fromJacket = true; slipJacket = false; sigma = 1; leafA = spread
        jacketUnder = to; jacketTo = to
        val r = jacketRect()
        val w = r.width().toInt().coerceAtLeast(1); val h = r.height().toInt().coerceAtLeast(1)
        leaf.size(r.width(), r.height())
        leaf.front = jacket(from)
        leaf.back = endpaper(w, h)
        leaf.shaders()
    }

    /**
     * The previous cover ([to]) swinging smoothly back over the left hinge edge onto [from],
     * matching the fluid single-page back-swing inside the book.
     */
    private fun beginJacketSlip(from: Int, to: Int, holdV: Float = height * .72f) {
        slipJacket = true; fromJacket = false; slipA = spread; slipX = 0f
        jacketUnder = from; jacketTo = to
        swing.set(jacket(to), holdV)
    }

    /** The next (or previous) design, turned to by a flick or key with the same cadence as book pages. */
    private fun changeCover(dir: Int) {
        val cur = style()
        val to = Math.floorMod(cur + dir, Jacket.names.size)
        settleNow()
        val quick = concentrato()
        val ms = if (quick) 260L else 520L
        setCover(to)
        paper?.cover()
        if (dir < 0) {
            beginJacketSlip(cur, to, height * .72f)
            slide(jacketRect().width(), ms, landed = true)
        } else {
            beginJacket(cur, to)
            leaf.take(leaf.len, leaf.breadth * .8f)
            sweep(-leaf.grabU, leaf.grabV, arc = leaf.breadth * .08f, ms = ms, landed = true) { fromJacket = false }
        }
    }

    /**
     * A tap on the shut book: its cover lifts a little at the corner, showing the next design
     * beneath, and settles back, while the activity says to unfold to read.
     */
    private fun peek() {
        if (leafA >= 0 || slipA >= 0) return
        settleNow()
        val cur = style()
        beginJacket(cur, Math.floorMod(cur + 1, Jacket.names.size))
        leaf.take(leaf.len, leaf.breadth * .82f)
        val u0 = leaf.grabU; val v0 = leaf.grabV
        paper?.fold()
        leafAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 820
            interpolator = android.view.animation.LinearInterpolator()
            addUpdateListener {
                val t = it.animatedValue as Float
                // Up quickly, a breath at the top, down softly
                val k = if (t < .35f) Kit.ease.getInterpolation(t / .35f) else 1f - Kit.ease.getInterpolation(((t - .45f) / .55f).coerceIn(0f, 1f))
                leaf.hold(u0 - leaf.len * .34f * k, v0 - leaf.breadth * .04f * k)
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() { override fun onAnimationEnd(an: Animator) { leafA = -1; fromJacket = false; invalidate() } })
            start()
        }
    }

    private fun setCover(to: Int) {
        article?.cover = Math.floorMod(to, Jacket.names.size)
        onCover?.invoke(); warmJackets(); record(); invalidate()
    }

    // ---- Selecting and marking

    private fun lastLine(page: Int) = (if (page + 1 < starts.size) starts[page + 1] else (layout?.lineCount ?: 1)) - 1

    /** The side of the spread under (x, y) (on one page, 0), or -1 if that side is blank. */
    private fun sideAt(x: Float, y: Float): Int {
        val sp = spreads.getOrNull(spread) ?: return -1
        val s = when (mode) { Mode.SINGLE -> 0; Mode.SIDE -> if (x < split) 0 else 1; Mode.STACK -> if (y < split) 0 else 1 }
        return if (sp[s] >= 0) s else -1
    }

    /** Whether (x, y) is on a page's printed text, give or take a finger. */
    private fun onText(x: Float, y: Float): Boolean {
        val side = sideAt(x, y); if (side < 0) return false
        val lay = layout ?: return false
        val page = spreads[spread][side]; val r = textRects[side]
        val h = lay.getLineBottom(lastLine(page)) - lay.getLineTop(starts[page])
        val slack = 6f * dp
        return x in r.left - slack..r.right + slack && y in r.top - slack..r.top + h + slack
    }

    /** The character under (x, y) on the page there; above its text, its first; below, its last. */
    private fun offsetAt(x: Float, y: Float): Int? {
        val lay = layout ?: return null
        val side = sideAt(x, y).takeIf { it >= 0 } ?: return null
        val page = spreads[spread][side]
        val r = textRects[side]
        val first = starts[page]; val last = lastLine(page)
        val top = lay.getLineTop(first)
        val ly = (y - r.top + top).toInt()
        if (ly < top) return lay.getLineStart(first)
        if (ly >= lay.getLineBottom(last)) return lay.getLineEnd(last)
        val line = lay.getLineForVertical(ly).coerceIn(first, last)
        return offsetOnLine(lay, line, x - r.left)
    }

    /** The characters on show in this spread. */
    private fun visible(): IntArray {
        val lay = layout ?: return intArrayOf(0, 0)
        val sp = spreads.getOrNull(spread) ?: return intArrayOf(0, 0)
        val pages = sp.filter { it >= 0 && !(mode == Mode.SINGLE && it == sp[1]) }
        if (pages.isEmpty()) return intArrayOf(0, 0)
        return intArrayOf(lay.getLineStart(starts[pages.minOf { it }]), lay.getLineEnd(lastLine(pages.maxOf { it })))
    }

    /**
     * Where character [off] sits on screen: x, its line's top, and just under its baseline. [trailing]
     * for a selection's end, which belongs with the character before it.
     */
    private fun caret(off: Int, trailing: Boolean): FloatArray? {
        val lay = layout ?: return null
        val sp = spreads.getOrNull(spread) ?: return null
        val line = lay.getLineForOffset(if (trailing) max(0, off - 1) else off)
        val page = Pager.pageOf(starts, line)
        val side = when (page) { sp[0] -> 0; sp[1] -> 1; else -> return null }
        if (mode == Mode.SINGLE && side == 1) return null
        val r = textRects[side]
        val top = lay.getLineTop(starts[page]).toFloat()
        val x = if (trailing && lay.getLineForOffset(off) != line) hx(lay, lay.getLineVisibleEnd(line), line) else hx(lay, off, line)
        return floatArrayOf(r.left + x, r.top + lay.getLineTop(line) - top, r.top + lay.getLineBaseline(line) - top + paint.descent())
    }

    private fun isWord(ch: Char) = ch.isLetterOrDigit() || ch == '\'' || ch == '’' || ch == '-'

    /** The word around [off], as a start and end; null if it falls on space or punctuation. */
    private fun wordAround(off: Int): IntArray? {
        val t = plain
        if (t.isEmpty()) return null
        var o = off.coerceIn(0, t.length - 1)
        if (!isWord(t[o]) && o > 0 && isWord(t[o - 1])) o--
        if (!isWord(t[o])) return null
        var s = o; while (s > 0 && isWord(t[s - 1])) s--
        var e = o + 1; while (e < t.length && isWord(t[e])) e++
        while (e > s + 1 && !t[e - 1].isLetterOrDigit()) e--
        while (s < e - 1 && !t[s].isLetterOrDigit()) s++
        return intArrayOf(s, e)
    }

    /** A long press on a word selects it, and while the finger stays down, drawing it on takes more, word by word. */
    private fun beginSelect(x: Float, y: Float): Boolean {
        if (closed || leafA >= 0 || slipA >= 0 || !onText(x, y)) return false
        val off = offsetAt(x, y) ?: return false
        closeLink()
        marked(off)?.let { r -> select(r[0], r[1]); level = 0; publish(); performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); return true }
        val w = wordAround(off) ?: return false
        probe(x, y, w)
        anchorS = w[0]; anchorE = w[1]
        select(w[0], w[1]); level = 0
        grip = 3
        heldLine = layout?.getLineForOffset(w[0]) ?: -1
        onSelection?.invoke(null)          // an earlier selection's bar goes with it, never left floating
        parent?.requestDisallowInterceptTouchEvent(true)
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        caret(w[0], false)?.let { loupe(x, it) }
        return true
    }

    /** For the emulator walk: the word taken, and the word the layout's own measure would have taken. */
    private fun probe(x: Float, y: Float, w: IntArray) {
        val lay = layout ?: return
        val side = sideAt(x, y).takeIf { it >= 0 } ?: return
        val r = textRects[side]; val page = spreads[spread][side]
        val line = lay.getLineForVertical((y - r.top + lay.getLineTop(starts[page])).toInt())
        val raw = wordAround(lay.getOffsetForHorizontal(line, x - r.left))
        android.util.Log.i("DorsoSelect", "took '" + plain.substring(w[0], w[1]) + "' (layout alone: '" +
            (raw?.let { plain.substring(it[0], it[1]) } ?: "") + "') space added " + added(lay, line) +
            " line height " + (lay.getLineBottom(line) - lay.getLineTop(line)))
    }

    private fun select(s: Int, e: Int) {
        val v = visible()
        selStart = s.coerceIn(v[0], v[1]); selEnd = e.coerceIn(v[0], v[1])
        invalidate()
    }

    /**
     * The finger moves an end of the selection. Ends always land between words, never inside one
     * (26 Nov 2026, Mechack: char-by-char handles were fiddly, catching half a word). A handle is
     * moved by where the finger is relative to where it took hold, so the finger needn't cover the
     * words it is choosing; a loupe above shows them.
     */
    private fun extend(x: Float, y: Float) {
        val before = selStart to selEnd
        when (grip) {
            3 -> {
                val off = offsetHeld(x, y) ?: return
                val w = wordAround(off)
                val back = off < anchorS
                if (back) select(w?.get(0) ?: off, anchorE) else select(anchorS, w?.get(1) ?: off)
                caret(if (back) selStart else selEnd, !back)?.let { loupe(x, it) }
            }
            1, 2 -> {
                val tx = x + grabDx; val ty = y + grabDy
                val off = offsetHeld(tx, ty) ?: return
                val w = wordAround(off)
                if (grip == 1) {
                    val st = (w?.get(0) ?: off).coerceAtMost(selEnd - 1)
                    // Dragged past the other end: the handles swap, as they do on paper with two fingers
                    if (off >= selEnd) { val e = w?.get(1) ?: off; select(selEnd, max(e, selEnd + 1)); grip = 2 } else select(st, selEnd)
                } else {
                    val en = (w?.get(1) ?: off).coerceAtLeast(selStart + 1)
                    if (off < selStart) { val st = w?.get(0) ?: off; select(min(st, selStart - 1), selStart); grip = 1 } else select(selStart, en)
                }
                caret(if (grip == 1) selStart else selEnd, grip == 2)?.let { loupe(tx, it) }
            }
        }
        if (before != (selStart to selEnd)) performHapticFeedback(HapticFeedbackConstants.TEXT_HANDLE_MOVE)
    }

    // ---- Holding the line (17 Dec 2026)
    //
    // Mechack's recording: dragging a handle along "constituted as a Swiss" dropped the selection
    // onto the line below, because a finger never moves dead level and the line under it changed
    // the moment it strayed past a line's edge. As Chrome does, the end now keeps to its line until
    // the finger has clearly gone to another: almost half a line beyond its band either way.

    /** The line the moving end keeps to, or -1. */
    private var heldLine = -1

    /** As [offsetAt], but staying on [heldLine] until the finger is well clear of it. */
    private fun offsetHeld(x: Float, y: Float): Int? {
        val lay = layout ?: return null
        val side = sideAt(x, y).takeIf { it >= 0 } ?: return null
        val page = spreads[spread][side]
        val r = textRects[side]
        val first = starts[page]; val last = lastLine(page)
        val ly = y - r.top + lay.getLineTop(first)
        val h = heldLine
        if (h in first..last) {
            val t = lay.getLineTop(h).toFloat(); val b = lay.getLineBottom(h).toFloat()
            val give = (b - t) * HOLD
            if (ly >= t - give && ly < b + give) return offsetOnLine(lay, h, x - r.left)
        }
        val off = offsetAt(x, y) ?: return null
        heldLine = lay.getLineForOffset(off).coerceIn(first, last)
        return off
    }

    // ---- The loupe: the words being chosen, enlarged above their line (17 Dec 2026)
    //
    // The platform magnifier copied the window without the paper under the print on the Fold, so its
    // enlarged words floated over the page's own and the two read as one smear. The loupe is now
    // drawn here: a lens of the same paper and grain, set in a champagne bezel with a fine inner
    // light, floating a little above the line on a soft shadow. It keeps to the line being chosen
    // and slides along it with the finger, as Chrome's does, so the words are never under the hand.

    private var loupeOn = false
    private var loupeX = 0f
    private var loupeTop = 0f
    private var loupeBottom = 0f
    private val loupePath = Path()
    private val bezel = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    /** Shows the loupe at [x] along the line whose caret is [car] (x, line top, under its baseline). */
    private fun loupe(x: Float, car: FloatArray) {
        loupeOn = true; loupeX = x; loupeTop = car[1]; loupeBottom = car[2]
        invalidate()
    }
    private fun unloupe() { if (loupeOn) { loupeOn = false; invalidate() } }

    private fun drawLoupe(c: Canvas) {
        if (!loupeOn || !hasSelection) return
        val w = 164f * dp; val h = 54f * dp; val zoom = 1.32f; val edge = 8f * dp
        val focusY = (loupeTop + loupeBottom) / 2f
        val cx = loupeX.coerceIn(w / 2 + edge, (width - w / 2 - edge).coerceAtLeast(w / 2 + edge))
        // Above the line, clear of it; below only where the top of the window leaves no room
        var cy = loupeTop - 14f * dp - h / 2
        if (cy - h / 2 < edge) cy = loupeBottom + 40f * dp + h / 2
        val rr = RectF(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
        val rad = h / 2
        ink.style = Paint.Style.FILL; ink.color = Stock.GROUND
        ink.setShadowLayer(12f * dp, 0f, 4f * dp, withAlpha(0x000000, if (Kit.dark) .6f else .24f))
        c.drawRoundRect(rr, rad, rad, ink)
        ink.clearShadowLayer()
        c.save()
        loupePath.reset(); loupePath.addRoundRect(rr, rad, rad, Path.Direction.CW)
        c.clipPath(loupePath)
        c.drawPaint(grain())
        // The page itself, enlarged about the point being chosen: print, marks and selection alike
        c.translate(cx, cy); c.scale(zoom, zoom); c.translate(-loupeX, -focusY)
        drawSpread(c, spread, 0f)
        c.restore()
        // The bezel: a champagne rim, and inside it a hair of light, as on polished metal
        bezel.strokeWidth = 1.2f * dp; bezel.color = withAlpha(Stock.ACCENT and 0xFFFFFF, .85f)
        c.drawRoundRect(rr, rad, rad, bezel)
        val inner = RectF(rr).apply { inset(1.8f * dp, 1.8f * dp) }
        bezel.strokeWidth = .7f * dp; bezel.color = withAlpha(if (Kit.dark) 0xF3ECDD else 0xFFFFFF, if (Kit.dark) .12f else .55f)
        c.drawRoundRect(inner, rad - 1.8f * dp, rad - 1.8f * dp, bezel)
    }

    /** How far the last tap inside the selection has widened it: 0 as chosen, 1 the sentence, 2 the paragraph. */
    private var level = 0

    /** The sentence around a range: from after the last full stop before it to the next one after. */
    private fun sentence(s: Int, e: Int): IntArray {
        val t = plain
        var a = s
        while (a > 0 && t[a - 1] != '\n' && !(t[a - 1] == ' ' && a >= 2 && t[a - 2] in ".!?…”’\"\'")) a--
        var b = max(e, s + 1).coerceAtMost(t.length)
        while (b < t.length && t[b] != '\n' && !(t[b - 1] in ".!?…" && t[b] == ' ') && !(t[b - 1] in "”’\"\'" && b >= 2 && t[b - 2] in ".!?" && t[b] == ' ')) b++
        return intArrayOf(a, b)
    }

    private fun paragraph(s: Int, e: Int): IntArray {
        val t = plain
        var a = s; while (a > 0 && t[a - 1] != '\n') a--
        var b = e; while (b < t.length && t[b] != '\n') b++
        return intArrayOf(a, b)
    }

    /** A tap inside the selection widens it: the word to its sentence, the sentence to its paragraph. */
    private fun widen() {
        val r = if (level == 0) sentence(selStart, selEnd) else paragraph(selStart, selEnd)
        level = (level + 1).coerceAtMost(2)
        select(r[0], r[1])
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        publish()
    }

    /** Tells the activity what is selected and where, so its bar can sit above it. */
    private fun publish() {
        if (!hasSelection) { onSelection?.invoke(null); return }
        val a = caret(selStart, false); val b = caret(selEnd, true)
        val top = a?.get(1) ?: b?.get(1) ?: 0f
        val bottom = b?.get(2) ?: a?.get(2) ?: height.toFloat()
        val l = min(a?.get(0) ?: 0f, b?.get(0) ?: width.toFloat()); val r = max(a?.get(0) ?: 0f, b?.get(0) ?: width.toFloat())
        layout?.let { lay -> android.util.Log.i("DorsoSelect", "settled lines " + lay.getLineForOffset(selStart) + "-" + lay.getLineForOffset(max(selStart, selEnd - 1)) + " '" + plain.substring(selStart, selEnd) + "'") }
        onSelection?.invoke(Selection(selStart, selEnd, plain.substring(selStart, selEnd).trim(), RectF(l, top, r, bottom), kindsOver(selStart, selEnd)))
    }

    fun clearSelection() {
        val had = hasSelection
        selStart = -1; selEnd = -1; grip = 0; level = 0
        unloupe()
        invalidate()
        if (had) onSelection?.invoke(null)
    }

    fun noteAt(off: Int): Note? = article?.notes?.lastOrNull { off >= it.start && off < it.end }

    /** All the marks over [off], as one range (a highlight and a pencil line over it read as one passage). */
    private fun marked(off: Int): IntArray? {
        val over = article?.notes?.filter { off >= it.start && off < it.end }.orEmpty()
        if (over.isEmpty()) return null
        return intArrayOf(over.minOf { it.start }, over.maxOf { it.end })
    }

    /** The kinds of mark anywhere over a range. */
    private fun kindsOver(s: Int, e: Int): Set<Int> =
        article?.notes?.filter { it.start < e && it.end > s }?.map { it.kind }?.toSet().orEmpty()

    /**
     * Marks the selection: a highlight or a pencil line. Marks of the same kind it overlaps or
     * touches join it, as a second stroke of the pen would.
     */
    fun markSelection(kind: Int) {
        val a = article ?: return
        if (!hasSelection) return
        var s = selStart; var e = selEnd
        while (s < e && plain[s].isWhitespace()) s++
        while (e > s && plain[e - 1].isWhitespace()) e--
        if (e <= s) return
        val joined = a.notes.filter { it.kind == kind && it.start <= e && it.end >= s }
        joined.forEach { s = min(s, it.start); e = max(e, it.end) }
        a.notes.removeAll(joined)
        a.notes += Note(s, e, kind)
        a.notes.sortBy { it.start }
        clearSelection()
        performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        onNotes?.invoke()
    }

    /**
     * Rubs out marks within the selection, as an eraser would: of one [kind], or every kind (null).
     * A mark running past the selection keeps the parts outside it.
     */
    fun erase(kind: Int?) {
        val a = article ?: return
        if (!hasSelection) return
        val s = selStart; val e = selEnd
        val hit = a.notes.filter { (kind == null || it.kind == kind) && it.start < e && it.end > s }
        if (hit.isEmpty()) return
        a.notes.removeAll(hit)
        for (n in hit) {
            if (n.start < s && plain.substring(n.start, s).isNotBlank()) a.notes += Note(n.start, s, n.kind)
            if (n.end > e && plain.substring(e, n.end).isNotBlank()) a.notes += Note(e, n.end, n.kind)
        }
        a.notes.sortBy { it.start }
        clearSelection()
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        onNotes?.invoke()
    }

    /** Highlight or underline the selection, or, if it already is, rub that mark out. */
    fun toggle(kind: Int) { if (kind in kindsOver(selStart, selEnd)) erase(kind) else markSelection(kind) }

    // ---- Where the words really are on a justified line
    //
    // 27 Nov 2026, from Mechack's recording: on justified lines the layout's own measures
    // (getPrimaryHorizontal, getOffsetForHorizontal) left out the space the justifier adds between
    // words, so a selection drifted left of its word by more the further right it was ("a Mas" for
    // "Massive"), and a press on a word near the right margin took the word before it. Here each
    // line's added space is found from how far short of the margin its last word falls, shared
    // equally among its spaces, as the justifier shares it. Where the layout already counts it, the
    // shortfall is nil and nothing changes.

    private val spaceAdd = HashMap<Int, Float>()

    /** The width added to each space of [line] by justification, if the layout's measures leave it out. */
    private fun added(lay: Layout, line: Int): Float = spaceAdd.getOrPut(line) {
        val t = plain
        val ls = lay.getLineStart(line); val ve = lay.getLineVisibleEnd(line); val le = lay.getLineEnd(line)
        // The last line of a paragraph is set ragged, never stretched
        if (ve <= ls || le >= t.length || t[le - 1] == '\n') return@getOrPut 0f
        var spaces = 0
        for (i in ls until ve) if (t[i] == ' ') spaces++
        if (spaces == 0) return@getOrPut 0f
        var end = lay.getPrimaryHorizontal(ve)
        if (ve == le && t[le - 1].isLetter() && t[le].isLetter()) end += lay.paint.measureText("-")
        val gap = lay.width - end
        // Squeezed as well as stretched (31 Dec 2026): to fit one more word the breaker may set a line
        // a little tight, and the layout's measure then runs past the margin the print stops at
        if (abs(gap) < .5f * dp || gap > lay.width * .5f || gap < -lay.width * .15f) 0f else gap / spaces
    }

    /** Where offset [off] sits along its line, justification included. */
    private fun hx(lay: Layout, off: Int, line: Int = lay.getLineForOffset(off)): Float {
        val raw = lay.getPrimaryHorizontal(off)
        val add = added(lay, line)
        if (add == 0f) return raw
        val ls = lay.getLineStart(line); val stop = min(off, lay.getLineVisibleEnd(line))
        var n = 0
        for (i in ls until stop) if (plain[i] == ' ') n++
        return raw + n * add
    }

    /** The offset on [line] nearest [x], justification included. */
    private fun offsetOnLine(lay: Layout, line: Int, x: Float): Int {
        val add = added(lay, line)
        if (add == 0f) return lay.getOffsetForHorizontal(line, x)
        val ls = lay.getLineStart(line); val ve = lay.getLineVisibleEnd(line)
        var best = ls; var bestD = Float.MAX_VALUE; var n = 0
        for (o in ls..ve) {
            if (o > ls && plain[o - 1] == ' ') n++
            val d = abs(lay.getPrimaryHorizontal(o) + n * add - x)
            if (d < bestD) { bestD = d; best = o }
        }
        return best
    }

    /** The line segments a range covers, in the layout's frame: each line's left and right. */
    private inline fun segments(lay: Layout, s: Int, e: Int, each: (line: Int, x0: Float, x1: Float) -> Unit) {
        if (e <= s) return
        val l0 = lay.getLineForOffset(s); val l1 = lay.getLineForOffset(e - 1)
        for (ln in l0..l1) {
            val a = max(s, lay.getLineStart(ln)); val b = min(e, lay.getLineVisibleEnd(ln))
            if (b <= a) continue
            val x0 = hx(lay, a, ln); val x1 = hx(lay, b, ln)
            if (abs(x1 - x0) > .5f) each(ln, min(x0, x1), max(x0, x1))
        }
    }

    /** Highlights, pencil lines and the selection on the page whose lines run [first]..[last], under its print. */
    private fun drawNotes(c: Canvas, lay: Layout, first: Int, last: Int) {
        val from = lay.getLineStart(first); val to = lay.getLineEnd(last)
        val fm = paint.fontMetrics
        article?.notes?.forEach { n ->
            if (n.end <= from || n.start >= to) return@forEach
            val s = max(n.start, from); val e = min(n.end, to)
            if (n.kind == Note.HIGHLIGHT) highlight(c, lay, s, e, fm, n.start) else underline(c, lay, s, e, n.start)
        }
        if (beckonK > 0f && beckonE > from && beckonS < to) {
            // A passage just opened from Zibaldone: a soft wash breathes over it, twice, then goes
            ink.style = Paint.Style.FILL
            ink.color = withAlpha(Stock.ACCENT and 0xFFFFFF, beckonK * (if (Kit.dark) .38f else .30f))
            segments(lay, max(beckonS, from), min(beckonE, to)) { ln, x0, x1 ->
                val base = lay.getLineBaseline(ln).toFloat()
                c.drawRoundRect(x0 - 3f * dp, base + fm.ascent * 1.0f, x1 + 3f * dp, base + fm.descent * 1.35f, 3f * dp, 3f * dp, ink)
            }
        }
        refs.getOrNull(openLink)?.takeIf { litK > 0f && it.end > from && it.start < to }?.let { ref ->
            // Postille: the words whose note is open, lit, with a fine rule beneath
            segments(lay, max(ref.start, from), min(ref.end, to)) { ln, x0, x1 ->
                val base = lay.getLineBaseline(ln).toFloat()
                ink.style = Paint.Style.FILL
                ink.color = withAlpha(Stock.ACCENT and 0xFFFFFF, litK * (if (Kit.dark) .26f else .20f))
                c.drawRoundRect(x0 - 2f * dp, base + fm.ascent * .92f, x1 + 2f * dp, base + fm.descent * 1.2f, 2.5f * dp, 2.5f * dp, ink)
                ink.color = withAlpha(Stock.ACCENT and 0xFFFFFF, litK)
                c.drawRect(x0, base + fm.descent * .62f, x0 + (x1 - x0) * litK, base + fm.descent * .62f + max(1f, 1f * dp), ink)
            }
        }
        if (hasSelection && selEnd > from && selStart < to) {
            ink.style = Paint.Style.FILL
            ink.color = withAlpha(Stock.ACCENT and 0xFFFFFF, if (Kit.dark) .34f else .28f)
            segments(lay, max(selStart, from), min(selEnd, to)) { ln, x0, x1 ->
                val base = lay.getLineBaseline(ln).toFloat()
                c.drawRect(x0, base + fm.ascent * .92f, x1, base + fm.descent * 1.2f, ink)
            }
        }
    }

    /**
     * A highlighter's stroke: a band through the x-height and capitals, its ends cut on the slant
     * of a chisel tip, its edges a hair uneven, as a hand draws it.
     */
    private fun highlight(c: Canvas, lay: Layout, s: Int, e: Int, fm: Paint.FontMetrics, seed: Int) {
        ink.style = Paint.Style.FILL; ink.color = Stock.HIGHLIGHT
        val slant = 2.4f * dp
        segments(lay, s, e) { ln, x0, x1 ->
            val r = kotlin.random.Random(seed * 31 + ln)
            val base = lay.getLineBaseline(ln).toFloat()
            val t = base + fm.ascent * .80f + (r.nextFloat() - .5f) * .8f * dp
            val b = base + fm.descent * 1.05f + (r.nextFloat() - .5f) * .8f * dp
            markPath.reset()
            markPath.moveTo(x0 - 1.5f * dp + slant, t)
            markPath.lineTo(x1 + 1.5f * dp + slant, t + (r.nextFloat() - .5f) * .6f * dp)
            markPath.lineTo(x1 + 1.5f * dp, b)
            markPath.lineTo(x0 - 1.5f * dp, b + (r.nextFloat() - .5f) * .6f * dp)
            markPath.close()
            c.drawPath(markPath, ink)
        }
    }

    /** A pencil line under the words: soft graphite, not quite straight, as a ruled line never is by hand. */
    private fun underline(c: Canvas, lay: Layout, s: Int, e: Int, seed: Int) {
        ink.style = Paint.Style.STROKE; ink.strokeWidth = 1.2f * dp; ink.strokeCap = Paint.Cap.ROUND
        ink.strokeJoin = Paint.Join.ROUND; ink.color = Stock.PENCIL
        segments(lay, s, e) { ln, x0, x1 ->
            val r = kotlin.random.Random(seed * 17 + ln)
            val y = lay.getLineBaseline(ln) + paint.textSize * .2f
            val tilt = (r.nextFloat() - .5f) * 1.4f * dp
            markPath.reset(); markPath.moveTo(x0, y)
            var x = x0
            while (x < x1) {
                x = min(x1, x + 9f * dp)
                markPath.lineTo(x, y + tilt * (x - x0) / max(1f, x1 - x0) + (r.nextFloat() - .5f) * .7f * dp)
            }
            c.drawPath(markPath, ink)
        }
        ink.style = Paint.Style.FILL
    }

    /** The selection's two handles: a stem from the line and a drop beneath, hanging outwards. */
    private fun drawHandles(c: Canvas) {
        if (!hasSelection || grip == 3) return
        val rad = 11f * dp
        ink.style = Paint.Style.FILL; ink.color = Stock.ACCENT; ink.strokeWidth = 1.6f * dp
        for (i in 0..1) {
            val h = caret(if (i == 0) selStart else selEnd, i == 1) ?: continue
            val x = h[0]; val y = h[2]
            c.drawLine(x, h[1] + 2f * dp, x, y, ink)
            val dir = if (i == 0) -1f else 1f
            c.drawCircle(x + dir * rad, y + rad, rad, ink)
            c.drawRect(min(x, x + dir * rad), y, max(x, x + dir * rad), y + rad, ink)
        }
    }

    /** Which handle is under (x, y): 1 the start, 2 the end, 0 neither. */
    private fun handleAt(x: Float, y: Float): Int {
        val rad = 11f * dp; val reach = 44f * dp
        var best = 0; var bestD = reach
        for (i in 0..1) {
            val h = caret(if (i == 0) selStart else selEnd, i == 1) ?: continue
            val d = kotlin.math.hypot(x - (h[0] + (if (i == 0) -rad else rad)), y - (h[2] + rad))
            if (d < bestD) { bestD = d; best = i + 1 }
        }
        return best
    }

    // ---- The hand on the leaf

    private val slop = ViewConfiguration.get(c).scaledTouchSlop
    private val PRESS_MS = ViewConfiguration.getLongPressTimeout().coerceAtMost(400).toLong()
    private var downX = 0f; private var downY = 0f
    private var dragging = false
    /** One page, going back: the page before is being drawn out from behind the fold. */
    private var pulling = false
    private var velocity: VelocityTracker? = null

    private fun along(e: MotionEvent) = if (turnAcross) e.x else e.y
    private fun along(e: MotionEvent, h: Int) = if (turnAcross) e.getHistoricalX(h) else e.getHistoricalY(h)

    private val trail = FloatArray(8); private val trailT = LongArray(8); private var trailN = 0
    private fun note(pos: Float, t: Long) { val i = trailN % 8; trail[i] = pos; trailT[i] = t; trailN++ }
    /** px a second along the turning axis over the last ~80 ms of the finger's path. */
    private fun trailSpeed(): Float {
        if (trailN < 2) return 0f
        val last = (trailN - 1) % 8; val tEnd = trailT[last]
        var k = trailN - 2; var first = last
        while (k >= 0 && k > trailN - 8 && tEnd - trailT[k % 8] <= 80) { first = k % 8; k-- }
        val dt = (tEnd - trailT[first]) / 1000f
        return if (dt <= 0f) 0f else (trail[last] - trail[first]) / dt
    }
    private fun acrossOf(e: MotionEvent) = if (turnAcross) e.y else e.x

    /**
     * Only the page under the hand turns, as in a book: on an open spread the right page (the lower,
     * stacked) goes forward and the left (upper) goes back. Pushing a page outwards, away from the
     * spine, turns nothing. One page, or the closed book, has no wrong side.
     */
    private fun underHand(dir: Int, x: Float, y: Float): Boolean {
        if (closed || mode == Mode.SINGLE) return true
        val onAfter = (if (across) x else y) > split
        return if (dir > 0) onAfter else !onAfter
    }

    private fun startDrag(e: MotionEvent, dir: Int): Boolean {
        if (closed) {
            val cur = style()
            val to = Math.floorMod(cur + dir, Jacket.names.size)
            settleNow()
            pulling = dir < 0
            if (pulling) {
                // Pulling right brings the previous cover smoothly over the spine, as inside the book
                beginJacketSlip(cur, to, downY)
                dragging = true
                parent?.requestDisallowInterceptTouchEvent(true)
                follow(e)
                return true
            }
            beginJacket(cur, to)
            leaf.take(max(frameU(downX, downY), leaf.len * .3f), frameV(downX, downY))
            dragging = true
            parent?.requestDisallowInterceptTouchEvent(true)
            spring.start(leaf.handU, leaf.handV)
            follow(e)
            return true
        }
        if (!underHand(dir, downX, downY)) return false
        val target = spread + dir
        if (target < 0 || target >= spreads.size) return false
        if (hasSelection) clearSelection()
        closeLink()
        settleNow()
        pulling = mode == Mode.SINGLE && dir < 0
        if (pulling) {
            // The page before is behind the fold: draw it out round the left edge, its fore-edge
            // where the finger has carried it
            beginSlip(target, downY)
            dragging = true
            parent?.requestDisallowInterceptTouchEvent(true)
            follow(e)
            return true
        }
        beginLeaf(min(spread, target), if (dir > 0) 1 else -1)
        leaf.take(max(frameU(downX, downY), leaf.len * .3f), frameV(downX, downY))
        dragging = true
        parent?.requestDisallowInterceptTouchEvent(true)
        spring.start(leaf.handU, leaf.handV)
        follow(e)
        return true
    }

    private fun follow(e: MotionEvent) {
        if (pulling) {
            val maxW = if (slipJacket) jacketRect().width() else width.toFloat()
            slipX = (e.x - downX).coerceIn(0f, maxW)
            invalidate()
            return
        }
        spring.aim(frameU(e.x, e.y), frameV(e.x, e.y), Rate.HAND)
    }

    /**
     * The paper's weight. The hand pulls the sheet through a stiff spring, so it trails the finger by
     * a hair and never jumps; let go and a softer one carries it on with the finger's own speed and
     * lays it down, settling rather than stopping dead. Its speed bows the curl (a quick turn
     * catches air). Runs on the display's frames.
     */
    private object Rate { const val HAND = 34f; const val FALL = 12.5f }
    private inner class Spring : android.view.Choreographer.FrameCallback {
        var u = 0f; var v = 0f; var vu = 0f; var vv = 0f
        var tu = 0f; var tv = 0f
        var omega = Rate.HAND; var zeta = 1f
        var running = false
        var last = 0L
        var arrive: (() -> Unit)? = null
        var started = 0L

        fun start(fromU: Float, fromV: Float) { u = fromU; v = fromV; vu = 0f; vv = 0f; tu = fromU; tv = fromV; arrive = null }

        fun aim(toU: Float, toV: Float, w: Float, z: Float = 1f, then: (() -> Unit)? = null) {
            tu = toU; tv = toV; omega = w; zeta = z; arrive = then
            if (!running) { running = true; last = 0L; started = System.nanoTime(); android.view.Choreographer.getInstance().postFrameCallback(this) }
        }

        fun stop() { running = false; android.view.Choreographer.getInstance().removeFrameCallback(this) }

        override fun doFrame(now: Long) {
            if (!running) return
            val dt = if (last == 0L) 1f / 120f else ((now - last) / 1e9f).coerceIn(1f / 240f, 1f / 30f)
            last = now
            // Semi-implicit Euler, in two half steps for stiffness
            repeat(2) {
                val h = dt / 2
                val k = omega * omega; val c = 2f * zeta * omega
                vu += (k * (tu - u) - c * vu) * h; u += vu * h
                vv += (k * (tv - v) - c * vv) * h; v += vv * h
            }
            leaf.speed = kotlin.math.hypot(vu, vv)
            leaf.hold(u, v)
            invalidate()
            val settled = arrive != null && kotlin.math.abs(tu - u) < .6f && kotlin.math.abs(tv - v) < .6f && leaf.speed < 30f
            val tooLong = arrive != null && System.nanoTime() - started > 1_600_000_000L
            if (settled || tooLong) {
                running = false
                leaf.speed = 0f; leaf.hold(tu, tv)
                val a = arrive; arrive = null
                a?.invoke()
                return
            }
            android.view.Choreographer.getInstance().postFrameCallback(this)
        }

    }
    private val spring = Spring()

    private fun release() {
        dragging = false
        if (pulling) {
            // Drawn a quarter of the way out, or flicked out, it comes; else it slips back behind
            pulling = false
            velocity?.computeCurrentVelocity(1000)
            val vx = velocity?.xVelocity?.takeIf { kotlin.math.abs(it) > 1f } ?: trailSpeed()
            val fast = 340f * dp
            val w = (if (slipJacket) jacketRect().width() else width.toFloat()).coerceAtLeast(1f)
            val come = when { vx > fast -> true; vx < -fast -> false; else -> slipX > w * .24f }
            val rest = if (come) 1f - slipX / w else slipX / w
            // Faster flicks settle briskly; gentle drags land softly
            val boost = (kotlin.math.abs(vx) / (1800f * dp)).coerceIn(0f, .45f)
            val ms = ((160 + 340 * rest) * (1f - boost)).toLong().coerceAtLeast(130L)
            if (slipJacket) {
                if (come) { concentrato(); setCover(jacketTo); paper?.cover() }
                slide(if (come) w else 0f, ms, landed = come)
                return
            }
            if (come) { val quick = concentrato(); spread = slipA; moved(); turnSound(quick) }
            slide(if (come) w else 0f, ms, landed = come)
            return
        }
        val vt = velocity
        vt?.computeCurrentVelocity(1000)
        val tracked = vt?.let { if (turnAcross) it.xVelocity else it.yVelocity } ?: 0f
        val v = sigma * (if (kotlin.math.abs(tracked) > 1f) tracked else trailSpeed())
        val fast = 340f * dp
        // Carried towards the spine and past it, or flicked that way, it goes over; else it settles back
        // On one page (or a shut cover) the spine is the edge: past 28% is natural and effortless
        val halfway = if (!fromJacket && mode != Mode.SINGLE) .5f else .28f
        // Judge by where the finger let go, not where the sheet has reached: it trails the hand by
        // a little, and a quick flick lets go before it catches up
        val reached = ((leaf.grabU - spring.tu) / (2 * leaf.grabU)).coerceIn(0f, 1f)
        val over = when { v < -fast -> true; v > fast -> false; else -> max(reached, leaf.progress) > halfway }
        if (fromJacket) {
            // Commit immediately (matching inside-the-book turns) so rapid consecutive swipes never drop a cover
            if (over) { concentrato(); setCover(jacketTo); paper?.cover() }
            fall(over, v, landed = over) { fromJacket = false }
            return
        }
        val a = leafA
        val now = if (over == (sigma > 0)) a + 1 else a
        val changed = now != spread
        if (changed) { val quick = concentrato(); spread = now; moved(); turnSound(quick) }
        fall(over, v, landed = changed)
    }

    /**
     * Let go: the sheet goes on at the finger's speed ([v], px a second, in the leaf's frame) and a
     * softer spring lays it down, over or back, settling with a breath of give rather than stopping.
     */
    private fun fall(over: Boolean, v: Float, landed: Boolean, done: (() -> Unit)? = null) {
        val vel = velocity?.let { if (turnAcross) it.yVelocity else it.xVelocity } ?: 0f
        spring.vu = v.coerceIn(-9000f * dp / 2.75f, 9000f * dp / 2.75f)
        spring.vv = vel * .2f
        spring.aim(if (over) -leaf.grabU else leaf.grabU, leaf.grabV, Rate.FALL, .82f) {
            leafA = -1
            done?.invoke()
            invalidate()
            if (landed) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
    }

    private fun fadeChrome(to: Float, ms: Long) {
        chromeAnim?.cancel()
        chromeAnim = ValueAnimator.ofFloat(chromeAlpha, to).apply {
            duration = ms; interpolator = Kit.ease
            addUpdateListener { chromeAlpha = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    /**
     * A press held still on a word selects it: after [PRESS_MS] (the phone's own long press, at most 0.4 s), timed here rather than by the
     * gesture detector so the rest of that touch belongs to the selection, never to a page turn (27 Nov 2026).
     */
    private val press = Runnable {
        if (!folding && !dragging && grip == 0 && beginSelect(downX, downY)) {
            if (grip == 0) pressed = true      // a marked passage taken up whole: nothing to draw on
            gestures.onTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_CANCEL, 0f, 0f, 0))
        }
    }
    private var pressed = false

    private val gestures = GestureDetector(c, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            val w = width.toFloat(); val h = height.toFloat()
            // A note open: a tap on another number goes to that one, anywhere else puts it away
            if (openLink >= 0) {
                val i = linkAt(e.x, e.y, margin = false)
                if (i >= 0 && i != openLink) touchLink(i) else closeLink()
                return true
            }
            // A selection showing: a tap on it brings its bar back, anywhere else lets it go
            if (hasSelection) {
                val off = if (onText(e.x, e.y)) offsetAt(e.x, e.y) else null
                if (off != null && off in selStart until selEnd && level < 2) widen() else clearSelection()
                return true
            }
            if (tapOnEar(e.x, e.y)) return true
            if (closed) { onShutTap?.invoke(); peek(); return true }
            // A number in the margin, before the page's own edges are read
            linkAt(e.x, e.y, margin = true).let { if (it >= 0) { touchLink(it); return true } }
            // A tap on a highlighted or underlined passage takes it up, to look it up or rub it out
            if (onText(e.x, e.y)) offsetAt(e.x, e.y)?.let { marked(it) }?.let { r ->
                select(r[0], r[1]); level = 0; publish()
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                return true
            }
            // In a narrow margin a number's reach runs a little over the text beside it
            linkAt(e.x, e.y, margin = false).let { if (it >= 0) { touchLink(it); return true } }
            when {
                e.y < h * .1f -> onTopEdge?.invoke()
                mode == Mode.SIDE && abs(e.x - split) < 36f * dp + gutterW / 2 -> { performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); onSpine?.invoke() }
                mode == Mode.STACK && abs(e.y - split) < 36f * dp + gutterW / 2 -> { performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); onSpine?.invoke() }
                // Pages turn by hand, as paper does; tapping the edges turns them only if chosen
                tapTurns && e.x < w * .3f -> turn(-1)
                tapTurns && e.x > w * .7f -> turn(1)
                else -> onMiddle?.invoke()
            }
            return true
        }
        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            if (grip > 0) return false
            if (abs(vx) > abs(vy) && abs(vx) > 500f * dp / 2.75f) {
                val dir = if (vx < 0) 1 else -1
                if (!underHand(dir, e1?.x ?: e2.x, e1?.y ?: e2.y)) return true
                turn(dir); return true
            }
            return false
        }
    }).apply { setIsLongpressEnabled(false) }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        // A handle held, or a long press still growing the selection: the finger moves its end
        if (grip > 0 && e.actionMasked != MotionEvent.ACTION_DOWN) {
            when (e.actionMasked) {
                MotionEvent.ACTION_MOVE -> extend(e.x, e.y)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { grip = 0; unloupe(); publish(); invalidate() }
            }
            return true
        }
        if (e.actionMasked == MotionEvent.ACTION_DOWN && hasSelection) {
            grip = handleAt(e.x, e.y)
            if (grip > 0) {
                caret(if (grip == 1) selStart else selEnd, grip == 2)?.let { h -> grabDx = h[0] - e.x; grabDy = (h[1] + h[2]) / 2f - e.y }
                heldLine = layout?.getLineForOffset(if (grip == 1) selStart else max(selStart, selEnd - 1)) ?: -1
                parent?.requestDisallowInterceptTouchEvent(true)
                onSelection?.invoke(null)
                return true
            }
        }
        // A press held on a word became a selection: the rest of that touch is the selection's
        if (pressed && e.actionMasked != MotionEvent.ACTION_DOWN) {
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) pressed = false
            return true
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> if (kotlin.math.hypot(e.x - downX, e.y - downY) > slop) removeCallbacks(press)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> removeCallbacks(press)
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                removeCallbacks(press); postDelayed(press, PRESS_MS)
                downX = e.x; downY = e.y; dragging = false; folding = false; trailN = 0
                cornerSide = cornerAt(e.x, e.y)
                velocity?.recycle(); velocity = VelocityTracker.obtain()
            }
        }
        velocity?.addMovement(e)
        // Our own short record of where the finger was, for the flick's speed when the tracker has none
        for (h in 0 until e.historySize) note(along(e, h), e.getHistoricalEventTime(h))
        note(along(e), e.eventTime)
        // A finger on a page's top outer corner, moving in and down, folds the corner
        if (cornerSide >= 0 && !dragging) {
            val k = corner(cornerSide)
            val fu = (e.x - k[0]) * k[2]; val fw = e.y - k[1]
            if (!folding && e.actionMasked == MotionEvent.ACTION_MOVE && kotlin.math.hypot(e.x - downX, e.y - downY) > slop && e.y > downY) {
                folding = true
                parent?.requestDisallowInterceptTouchEvent(true)
                gestures.onTouchEvent(MotionEvent.obtain(e).apply { action = MotionEvent.ACTION_CANCEL })
            }
            if (folding) {
                when (e.actionMasked) {
                    MotionEvent.ACTION_MOVE -> { foldU = fu.coerceAtLeast(0f); foldW = fw.coerceAtLeast(0f); invalidate() }
                    MotionEvent.ACTION_UP -> { foldU = fu.coerceAtLeast(0f); foldW = fw.coerceAtLeast(0f); mark(cornerSide); folding = false; cornerSide = -1; invalidate() }
                    MotionEvent.ACTION_CANCEL -> { folding = false; cornerSide = -1; invalidate() }
                }
                return true
            }
        }
        if (!dragging && e.actionMasked == MotionEvent.ACTION_MOVE) {
            val d = along(e) - (if (turnAcross) downX else downY)
            val side = acrossOf(e) - (if (turnAcross) downY else downX)
            // Not from the top edge when open: that's Giulietta's
            if (abs(d) > slop && abs(d) > abs(side) * 1.2f && (closed || downY > height * .1f) && startDrag(e, if (d < 0) 1 else -1)) {
                gestures.onTouchEvent(MotionEvent.obtain(e).apply { action = MotionEvent.ACTION_CANCEL })
            }
        }
        if (dragging) {
            when (e.actionMasked) {
                MotionEvent.ACTION_MOVE -> follow(e)
                MotionEvent.ACTION_UP -> { follow(e); release() }
                MotionEvent.ACTION_CANCEL -> release()
            }
            return true
        }
        return gestures.onTouchEvent(e)
    }

    // ---- For the emulator walk: what is on screen, in files/layout.json

    private var lastCol = 0
    private var lastSize = 0f

    private fun record(colW: Int = lastCol, sizePx: Float = lastSize) {
        lastCol = colW; lastSize = sizePx
        if (!BuildConfig.DEBUG) return
        val lay = layout ?: return
        val sample = text.toString().let { it.substring(min(it.length, 400), min(it.length, 2400)) }
        val avg = if (sample.isEmpty()) 1f else paint.measureText(sample) / sample.length
        val sp = spreads.getOrNull(spread) ?: return
        val usedRects = (0..1).filter { !(mode == Mode.SINGLE && it == 1) }.map { textRects[it] }
        val spine = when (mode) {
            Mode.SIDE -> RectF(split - gutterW / 2, 0f, split + gutterW / 2, height.toFloat())
            Mode.STACK -> RectF(0f, split - gutterW / 2, width.toFloat(), split + gutterW / 2)
            else -> null
        }
        fun arr(r: RectF) = JSONArray(listOf(r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt()))
        val o = JSONObject()
            .put("mode", mode.name)
            .put("closed", closed)
            .put("cover", style())
            .put("marks", article?.marks?.size ?: 0)
            .put("notes", article?.notes?.size ?: 0)
            .put("entries", entries.size)
            .put("links", refs.size)
            .put("openLink", refs.getOrNull(openLink)?.n ?: 0)
            .put("linksHere", JSONArray().apply { if (!closed) for (s in 0..1) pageOnSide(s)?.let { p -> numbers(p, s).forEach { m ->
                val left = mode == Mode.SIDE && s == 0
                put(JSONArray(listOf(refs[m.i].n, (if (left) m.x - m.w / 2 else m.x + m.w / 2).toInt(), (m.y - m.size * .35f).toInt(), (if (left) m.x - m.w else m.x).toInt(), (if (left) m.x else m.x + m.w).toInt())))
            } } })
            .put("beckon", if (beckonE > beckonS) JSONArray(listOf(beckonS, beckonE)) else JSONObject.NULL)
            .put("plates", plateFiles.size)
            .put("onPlate", held?.let { "${Pager.plateOf(it) + 1}:${listOf("tissue", "plate", "turned")[Pager.faceOf(it)]}" } ?: JSONObject.NULL)
            .put("view", JSONArray(listOf(width, height)))
            .put("pages", starts.size)
            .put("spread", JSONArray(listOf(sp[0], sp[1])))
            .put("charsPerLine", (colW / avg).toInt())
            .put("lines", lay.lineCount)
            .put("offset", offset)
            .put("firstWords", text.toString().substring(offset.coerceIn(0, text.length)).take(40).replace('\n', ' '))
            .put("text", JSONArray(usedRects.map { arr(it) }))
            .put("spine", spine?.let { arr(it) } ?: JSONObject.NULL)
            .put("fold", fold?.let { JSONArray(listOf(it.left, it.top, it.right, it.bottom)) } ?: JSONObject.NULL)
            .put("textOverSpine", spine != null && gutterW > 0 && usedRects.any { RectF.intersects(it, spine) })
            .put("textOverCutout", cutouts.any { c -> usedRects.any { RectF.intersects(it, RectF(c)) } })
        runCatching { File(context.filesDir, "layout.json").writeText(o.toString()) }
    }

    companion object {
        /** How far past its line, as a share of the line's height, a finger may stray before the moving end leaves it. */
        private const val HOLD = .45f

        /**
         * A read's text as the reader sets it, without showing it: for Zibaldone to quote marked
         * passages and find them again. The same [build], so the characters always agree.
         */
        fun settingOf(c: Context, a: Article): Zibaldone.Setting {
            val v = ReaderView(c)
            val t = v.build(a).toString()
            return Zibaldone.Setting(t, v.capAt, v.capLetter, v.capLead)
        }

        /** Body sizes, sp. */
        val SIZES = floatArrayOf(15.5f, 17f, 18.5f, 20f, 22f, 24f)
    }
}
