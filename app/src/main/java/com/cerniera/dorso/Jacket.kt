package com.cerniera.dorso

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.cerniera.kit.Kit
import com.cerniera.kit.blend
import com.cerniera.kit.withAlpha
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * The book's jacket, on the cover screen: the phone shut is the book shut. Twelve designs, each a
 * different tradition of the printed cover, all grown from the read itself (its title, author and
 * site; the drawing seeded by the title, so each read looks like itself), and on every one a
 * champagne ribbon from the head whose length is how far in you are. Swipe across the cover to try
 * another; the one you stop on is kept with the read.
 *
 *  - Bosco: a literary paperback. Author in large spaced capitals, the title slanted beneath, a
 *    stippled treeline at the foot (Solco's grain).
 *  - Classico: the three-band paperback. Coloured bands top and foot, a cream band for the title,
 *    a cartouche with the house's D.
 *  - Svizzero: the Swiss grid. The title huge and flush left in bold sans, ruled columns of facts.
 *  - Tela: a clothbound hardback. Woven cloth, a blind-stamped border, the title stamped in gilt.
 *  - Marmo: marbled boards with a printed paper label (Zibaldone's default at index 4).
 *  - Luna: a night piece. A stippled moon over a dark field, the title in champagne beneath.
 *  - Onda: a woodblock seascape. Layered swells, scalloped foam crests, stippled spray and sun disc.
 *  - Botanica: an engraved botanical plate. Seeded branch with veined leaves inside a double frame.
 *  - Arco: Italian architectural rationalism. Receding portico arches with cast geometric shadows.
 *  - Carta: an antique nautical & celestial chart. Sixteen-point compass rose, rhumb lines, cartouche.
 *  - Alpi: a woodcut alpine ridge. Hatched mountain ranges beneath a burnished sun disc.
 *  - Fregio: Venetian Renaissance printers' ornament. Geometric border, corner rosettes, medallion.
 *
 * Drawn once per read, design and size, pre-warmed off the main thread, then turned like any page.
 */
object Jacket {
    val names = listOf(
        "Bosco", "Classico", "Svizzero", "Tela", "Marmo", "Luna",
        "Onda", "Botanica", "Arco", "Carta", "Alpi", "Fregio"
    )

    /** The design a read starts with, before you choose: its own, from its title. */
    fun auto(a: Article) = Math.floorMod((a.title + a.url).hashCode(), names.size)

    fun draw(c: Canvas, w: Int, h: Int, a: Article, ctx: Context, style: Int = if (a.cover >= 0) a.cover else auto(a)) {
        when (Math.floorMod(style, names.size)) {
            1 -> classico(c, w, h, a, ctx)
            2 -> svizzero(c, w, h, a, ctx)
            3 -> tela(c, w, h, a, ctx)
            4 -> marmo(c, w, h, a, ctx)
            5 -> luna(c, w, h, a, ctx)
            6 -> onda(c, w, h, a, ctx)
            7 -> botanica(c, w, h, a, ctx)
            8 -> arco(c, w, h, a, ctx)
            9 -> carta(c, w, h, a, ctx)
            10 -> alpi(c, w, h, a, ctx)
            11 -> fregio(c, w, h, a, ctx)
            else -> bosco(c, w, h, a, ctx)
        }
        ribbon(c, w, h, a, ctx)
    }

    private fun bosco(c: Canvas, w: Int, h: Int, a: Article, ctx: Context) {
        val dp = ctx.resources.displayMetrics.density
        val paper = if (Kit.dark) Kit.GROUND else blend(Kit.GROUND, 0xFFF6F1E6.toInt(), .45f)
        val ink = Kit.INK
        c.drawColor(paper)
        val seed = (a.title + a.url).hashCode()
        val rnd = Random(seed)

        // The paper's own grain, barely there
        val dot = Paint(Paint.ANTI_ALIAS_FLAG)
        dot.color = withAlpha(ink and 0xFFFFFF, if (Kit.dark) .05f else .045f)
        repeat((w * h / (90 * dp * dp)).toInt().coerceAtMost(9000)) {
            c.drawCircle(rnd.nextFloat() * w, rnd.nextFloat() * h, .55f * dp, dot)
        }

        val margin = w * .1f
        val col = (w - 2 * margin).toInt()

        // Author, large and spaced
        // A name with a separator breaks at it, never leaving the dot alone on a line
        val name = (a.byline.ifBlank { a.site.ifBlank { "Dorso" } }).uppercase().let(::clean).replace(Regex("""\s*[·|•]\s*"""), "\n")
        val big = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Kit.display(ctx); color = ink; letterSpacing = .2f
            textSize = fit(name, this, col, w * .135f, w * .075f, 2)
        }
        var y = h * .13f
        y = block(c, name, big, margin, y, col, 2, 1.12f) + h * .045f

        // Title, slanted and spaced, as on a jacket
        val title = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Kit.display(ctx); color = ink; letterSpacing = .17f; textSkewX = -.2f
            textSize = fit(a.title.uppercase(), this, col, w * .072f, w * .045f, 5)
        }
        y = block(c, a.title.uppercase(), title, margin, y, col, 5, 1.32f)
        val markY = y + h * .04f

        // The treeline, in stipple, rising from one corner
        trees(c, w, h, max(y + h * .06f, h * .6f), rnd, ink, dp)

        // The site at the foot, small, like a publisher's mark
        val mark = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Kit.sans(ctx, 500); color = withAlpha(ink and 0xFFFFFF, .7f)
            textSize = 9.5f * dp; letterSpacing = .3f; textAlign = Paint.Align.LEFT
        }
        if (a.byline.isNotBlank() && a.site.isNotBlank()) { mark.textAlign = Paint.Align.CENTER; c.drawText(a.site.uppercase(), w / 2f, markY, mark) }
    }

    /** The ribbon: from the head, its length how far you've read. */
    private fun ribbon(c: Canvas, w: Int, h: Int, a: Article, ctx: Context) {
        val dp = ctx.resources.displayMetrics.density
        val margin = w * .1f
        // The ribbon: from the head, its length how far you've read
        val p = a.progress.coerceIn(0f, 1f)
        if (p > .005f) {
            val rx = w - margin * .38f; val rw = 6f * dp
            val len = h * (.06f + .2f * p)
            val rib = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Kit.CHAMPAGNE }
            val path = Path().apply {
                moveTo(rx - rw / 2, 0f); lineTo(rx + rw / 2, 0f); lineTo(rx + rw / 2, len)
                lineTo(rx, len - rw * .8f); lineTo(rx - rw / 2, len); close()
            }
            c.drawPath(path, rib)
        }

    }

    private fun clean(s: String) = s.replace(Regex("""^BY\s+"""), "").take(48)

    /** The largest size between [hi] and [lo] at which [s] fits in [lines] lines of [col]. */
    private fun fit(s: String, p: TextPaint, col: Int, hi: Float, lo: Float, lines: Int): Float {
        var size = hi
        while (size > lo) {
            p.textSize = size
            val l = StaticLayout.Builder.obtain(s, 0, s.length, p, col).setBreakStrategy(Layout.BREAK_STRATEGY_BALANCED).build()
            val widest = (0 until l.lineCount).maxOf { l.getLineWidth(it) }
            if (l.lineCount <= lines && widest <= col && whole(l, s)) return size
            size *= .94f
        }
        // A long word that still won't go whole: a little smaller again, rather than broken in two
        size = lo
        while (size > lo * .6f) {
            p.textSize = size
            if (whole(StaticLayout.Builder.obtain(s, 0, s.length, p, col).setBreakStrategy(Layout.BREAK_STRATEGY_BALANCED).build(), s)) return size
            size *= .94f
        }
        return lo
    }

    /** No line of [l] ends inside a word. */
    private fun whole(l: Layout, s: String) = (0 until l.lineCount - 1).none { i ->
        val e = l.getLineEnd(i); e in 1 until s.length && s[e - 1].isLetterOrDigit() && s[e].isLetterOrDigit()
    }

    private fun block(c: Canvas, s: String, p: TextPaint, x: Float, y: Float, col: Int, lines: Int, spacing: Float): Float {
        val l = com.cerniera.kit.Cornice.laid(StaticLayout.Builder.obtain(s, 0, s.length, p, col)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setBreakStrategy(Layout.BREAK_STRATEGY_BALANCED)
            .setLineSpacing(0f, spacing)
            .setMaxLines(lines).setEllipsize(android.text.TextUtils.TruncateAt.END)
            .setIncludePad(false).build(), s)
        c.save(); c.translate(x, y); l.draw(c); c.restore()
        return y + l.height
    }

    /**
     * A treeline: a low ridge with trees standing on it, leaning to the side they rise from, drawn
     * as dots that thicken towards the bottom and the trees' hearts.
     */
    private fun trees(c: Canvas, w: Int, h: Int, top: Float, rnd: Random, ink: Int, dp: Float) {
        val fromRight = rnd.nextBoolean()
        val base = h.toFloat()
        val span = base - top
        // The ridge: highest at one side, falling away
        fun ridge(x: Float): Float {
            val t = if (fromRight) x / w else 1 - x / w
            val k = t.pow(1.7f)
            return base - span * (.18f + .42f * k) + span * .05f * sin(x / w * 7f + rnd0) * (1 - k)
        }
        // Trees: each crown a cluster of lobes, standing on a trunk, along the high side
        class Tree(val x: Float, val ground: Float, val top: Float, val lobes: List<FloatArray>)
        val trees = ArrayList<Tree>()
        val count = 7 + rnd.nextInt(5)
        repeat(count) {
            val t = rnd.nextFloat().pow(.6f)
            val x = if (fromRight) w * (1 - t * .9f) else w * t * .9f
            val g = ridge(x)
            val height = span * (.3f + .5f * (1 - t) * (.6f + .4f * rnd.nextFloat()))
            val r = w * (.045f + .05f * rnd.nextFloat()) * (1.25f - t * .5f)
            val crownTop = g - height
            val lobes = ArrayList<FloatArray>()
            val nl = 4 + rnd.nextInt(4)
            repeat(nl) { k ->
                val f = k.toFloat() / (nl - 1)
                val ly = crownTop + r * .9f + f * (height * .62f - r)
                val spread = r * (.35f + .65f * sin(PI.toFloat() * (.25f + .6f * f)))
                lobes += floatArrayOf(x + (rnd.nextFloat() - .5f) * 2 * spread * .6f, ly, r * (.55f + .45f * rnd.nextFloat()) * (.7f + .5f * sin(PI.toFloat() * (.2f + .7f * f))))
            }
            trees += Tree(x, g, crownTop, lobes)
        }
        val dot = Paint(Paint.ANTI_ALIAS_FLAG)
        val n = (w * span * 1.1f / (3.2f * dp * dp)).toInt().coerceAtMost(110000)
        repeat(n) {
            val x = rnd.nextFloat() * w
            val y = top - span * .1f + rnd.nextFloat() * span * 1.1f
            var d = 0f
            val g = ridge(x)
            if (y > g) d = .3f + .6f * ((y - g) / max(1f, base - g)).coerceIn(0f, 1f).pow(.7f)
            for (t in trees) {
                if (abs(x - t.x) < t.lobes[0][2] * .09f && y in t.top..t.ground) d = max(d, .85f)
                for (l in t.lobes) {
                    val dx = (x - l[0]) / l[2]; val dy = (y - l[1]) / (l[2] * 1.1f)
                    val e = dx * dx + dy * dy
                    if (e < 1f) {
                        // Dense at the heart, lighter towards the edge, the edge itself crisp; the lit side paler
                        val lit = ((x - l[0]) / l[2] * (if (fromRight) -1f else 1f) + (l[1] - y) / l[2]) * .18f
                        d = max(d, (.92f - .45f * e - lit).coerceIn(.18f, .95f))
                    }
                }
            }
            if (d > 0f && rnd.nextFloat() < d * d) {
                dot.color = withAlpha(ink and 0xFFFFFF, .62f + .35f * rnd.nextFloat())
                c.drawCircle(x, y, (.42f + .4f * rnd.nextFloat()) * dp, dot)
            }
        }
    }

    private const val rnd0 = (PI / 3).toFloat()
    // ---- The other designs

    private fun seeded(a: Article) = Random((a.title + a.url).hashCode())
    private fun author(a: Article) = clean(a.byline.uppercase()).let { if (it.isBlank()) "" else it }
    private fun paint(ctx: Context, face: android.graphics.Typeface, colour: Int, spacing: Float = 0f) =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = face; color = colour; letterSpacing = spacing }

    /** Text set in [col] from [x] (left, centre or right per [align]), returning the bottom. */
    private fun set(c: Canvas, s: String, p: TextPaint, x: Float, y: Float, col: Int, lines: Int, spacing: Float,
                    align: Layout.Alignment = Layout.Alignment.ALIGN_CENTER): Float {
        if (s.isBlank()) return y
        val l = com.cerniera.kit.Cornice.laid(StaticLayout.Builder.obtain(s, 0, s.length, p, col).setAlignment(align)
            .setBreakStrategy(Layout.BREAK_STRATEGY_BALANCED).setLineSpacing(0f, spacing)
            .setMaxLines(lines).setEllipsize(android.text.TextUtils.TruncateAt.END).setIncludePad(false).build(), s)
        c.save(); c.translate(x, y); l.draw(c); c.restore()
        return y + l.height
    }

    /** Classico: coloured bands top and foot, a cream band for the title, the house's cartouche. */
    private fun classico(c: Canvas, w: Int, h: Int, a: Article, ctx: Context) {
        val dp = ctx.resources.displayMetrics.density
        val bands = intArrayOf(0xFFD3612A.toInt(), 0xFF2E6B4E.toInt(), 0xFF2C4C7C.toInt(), 0xFF7B2D3B.toInt(), 0xFF5B3A6B.toInt(), 0xFF2A6A6E.toInt())
        val band = bands[Math.floorMod(a.site.hashCode(), bands.size)]
        val cream = 0xFFF2EADB.toInt(); val ink = 0xFF221E1A.toInt()
        c.drawColor(cream)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val top = h * .25f; val foot = h * .75f
        p.color = band; c.drawRect(0f, 0f, w.toFloat(), top, p); c.drawRect(0f, foot, w.toFloat(), h.toFloat(), p)
        // The fine cream rules set inside each band, as printed
        p.color = cream; p.strokeWidth = 1.2f * dp
        c.drawLine(0f, top - 7 * dp, w.toFloat(), top - 7 * dp, p); c.drawLine(0f, foot + 7 * dp, w.toFloat(), foot + 7 * dp, p)
        val margin = w * .1f; val col = (w - 2 * margin).toInt()
        val site = paint(ctx, Kit.sans(ctx, 600), cream, .32f).apply { textSize = w * .045f }
        set(c, a.site.uppercase().ifBlank { "DORSO" }, site, margin, top * .42f, col, 1, 1f)
        val title = paint(ctx, Kit.sans(ctx, 500), ink, .02f)
        title.textSize = fit(a.title, title, col, w * .085f, w * .05f, 4)
        val tl = com.cerniera.kit.Cornice.laid(StaticLayout.Builder.obtain(a.title, 0, a.title.length, title, col).setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setBreakStrategy(Layout.BREAK_STRATEGY_BALANCED).setLineSpacing(0f, 1.12f).setMaxLines(4)
            .setEllipsize(android.text.TextUtils.TruncateAt.END).setIncludePad(false).build(), a.title)
        val by = author(a)
        val byP = paint(ctx, Kit.sans(ctx, 400), withAlpha(ink and 0xFFFFFF, .8f), .2f).apply { textSize = w * .034f }
        val blockH = tl.height + (if (by.isNotEmpty()) 30 * dp + byP.textSize else 0f)
        var y = (top + foot) / 2 - blockH / 2
        c.save(); c.translate(margin, y); tl.draw(c); c.restore(); y += tl.height
        if (by.isNotEmpty()) {
            p.color = band; p.strokeWidth = 1.2f * dp; c.drawLine(w / 2f - 14 * dp, y + 13 * dp, w / 2f + 14 * dp, y + 13 * dp, p)
            set(c, by, byP, margin, y + 24 * dp, col, 1, 1f)
        }
        // The cartouche: a cream oval with the house's D
        val cx = w / 2f; val cy = (foot + h) / 2f + 3 * dp; val rx = w * .095f; val ry = w * .065f
        p.style = Paint.Style.FILL; p.color = cream; c.drawOval(cx - rx, cy - ry, cx + rx, cy + ry, p)
        p.style = Paint.Style.STROKE; p.color = band; p.strokeWidth = 1f * dp; c.drawOval(cx - rx + 3 * dp, cy - ry + 3 * dp, cx + rx - 3 * dp, cy + ry - 3 * dp, p)
        p.style = Paint.Style.FILL
        val d = paint(ctx, Kit.display(ctx), band).apply { textSize = ry * 1.35f; textAlign = Paint.Align.CENTER }
        c.drawText("D", cx, cy + d.textSize * .34f, d)
    }

    /** Svizzero: the Swiss grid. The title huge and flush left, ruled columns of facts, one bold disc. */
    private fun svizzero(c: Canvas, w: Int, h: Int, a: Article, ctx: Context) {
        val dp = ctx.resources.displayMetrics.density
        val schemes = arrayOf(
            intArrayOf(0xFFEDEAE3.toInt(), 0xFF141414.toInt(), 0xFFD7262E.toInt()),
            intArrayOf(0xFF171716.toInt(), 0xFFF1EEE7.toInt(), 0xFFE5B12C.toInt()),
            intArrayOf(0xFF1E3E8C.toInt(), 0xFFF4F1EA.toInt(), 0xFFE9573F.toInt()),
        )
        val (bg, ink, accent) = schemes[Math.floorMod((a.title).hashCode(), schemes.size)].let { Triple(it[0], it[1], it[2]) }
        c.drawColor(bg)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        // The disc, bold, partly off the page
        p.color = accent; c.drawCircle(w * .86f, h * .86f, w * .52f, p)
        val m = w * .08f; val col = (w - 2 * m).toInt()
        // The head: two columns of facts over a rule
        val fact = paint(ctx, Kit.sans(ctx, 500), ink, .06f).apply { textSize = w * .034f }
        c.drawText(a.site.ifBlank { "Dorso" }, m, h * .055f + fact.textSize, fact)
        fact.textAlign = Paint.Align.RIGHT; c.drawText("${a.minutes} min", w - m, h * .055f + fact.textSize, fact); fact.textAlign = Paint.Align.LEFT
        p.color = ink; p.strokeWidth = 1.6f * dp
        val rule = h * .055f + fact.textSize * 1.8f
        c.drawLine(m, rule, w - m, rule, p)
        // The title: as large as it will go, flush left, tight
        val t = paint(ctx, Kit.sans(ctx, 700), ink, -.02f)
        t.textSize = fit(a.title, t, col, w * .15f, w * .075f, 6)
        set(c, a.title, t, m, rule + h * .035f, col, 6, .98f, Layout.Alignment.ALIGN_NORMAL)
        // The foot: author, and the house, in the grid's columns
        p.strokeWidth = 1f * dp; c.drawLine(m, h * .8f, w * .55f, h * .8f, p)
        val by = a.byline.replace(Regex("""^[Bb]y\s+"""), "").take(40)
        val foot = paint(ctx, Kit.sans(ctx, 600), ink, .02f).apply { textSize = w * .04f }
        if (by.isNotBlank()) set(c, by, foot, m, h * .8f + 10 * dp, (w * .47f).toInt(), 2, 1.1f, Layout.Alignment.ALIGN_NORMAL)
        val house = paint(ctx, Kit.sans(ctx, 500), withAlpha(ink and 0xFFFFFF, .7f), .3f).apply { textSize = w * .028f }
        c.drawText("DORSO", m, h - m * .9f, house)
    }

    /** Tela: a clothbound hardback, the title stamped in gilt within a blind-stamped border. */
    private fun tela(c: Canvas, w: Int, h: Int, a: Article, ctx: Context) {
        val dp = ctx.resources.displayMetrics.density
        val cloths = intArrayOf(0xFF5A1A20.toInt(), 0xFF1C2A44.toInt(), 0xFF1F3A2C.toInt(), 0xFF4E3220.toInt())
        val cloth = cloths[Math.floorMod(a.site.hashCode() + a.title.length, cloths.size)]
        c.drawColor(cloth)
        val r = seeded(a)
        // The weave: fine threads both ways, each a shade lighter or darker than the cloth
        val p = Paint(); p.strokeWidth = .9f * dp
        var x = 0f
        while (x < w) { p.color = withAlpha(if (r.nextBoolean()) 0xFFFFFF else 0x000000, .012f + .018f * r.nextFloat()); c.drawLine(x, 0f, x, h.toFloat(), p); x += 1.1f * dp }
        var y = 0f
        while (y < h) { p.color = withAlpha(if (r.nextBoolean()) 0xFFFFFF else 0x000000, .012f + .02f * r.nextFloat()); c.drawLine(0f, y, w.toFloat(), y, p); y += 1.1f * dp }
        // The cloth's own slubs: a scatter of tiny thicker threads
        repeat((w * h / (240 * dp * dp)).toInt().coerceAtMost(4000)) {
            p.color = withAlpha(if (r.nextBoolean()) 0xFFFFFF else 0x000000, .05f)
            val sx = r.nextFloat() * w; val sy = r.nextFloat() * h; val l = (2f + 3f * r.nextFloat()) * dp
            if (r.nextBoolean()) c.drawLine(sx, sy, sx + l, sy, p) else c.drawLine(sx, sy, sx, sy + l, p)
        }
        // The joint: the board's hinge groove near the spine
        p.strokeWidth = 2.2f * dp; p.color = withAlpha(0x000000, .35f); c.drawLine(w * .055f, 0f, w * .055f, h.toFloat(), p)
        p.strokeWidth = 1f * dp; p.color = withAlpha(0xFFFFFF, .08f); c.drawLine(w * .055f + 2.5f * dp, 0f, w * .055f + 2.5f * dp, h.toFloat(), p)
        // Blind-stamped border: pressed in, so dark above and light below each line
        fun blind(inset: Float) {
            val l = w * .055f + inset; val t = inset; val rr = w - inset; val b = h - inset
            p.style = Paint.Style.STROKE; p.strokeWidth = 1.3f * dp
            p.color = withAlpha(0x000000, .38f); c.drawRect(l, t, rr, b, p)
            p.color = withAlpha(0xFFFFFF, .09f); c.drawRect(l + 1.2f * dp, t + 1.2f * dp, rr + 1.2f * dp, b + 1.2f * dp, p)
            p.style = Paint.Style.FILL
        }
        blind(w * .06f); blind(w * .075f)
        // Gilt: a gold that catches the light across its face
        fun gilt(t: TextPaint, top: Float, bottom: Float) {
            t.shader = android.graphics.LinearGradient(0f, top, 0f, bottom,
                intArrayOf(0xFFF3DDA5.toInt(), 0xFFC9A15A.toInt(), 0xFF8E6B33.toInt(), 0xFFE2C27F.toInt()),
                floatArrayOf(0f, .45f, .7f, 1f), android.graphics.Shader.TileMode.CLAMP)
        }
        val m = w * .17f; val col = (w - m - w * .12f).toInt()
        val title = paint(ctx, Kit.display(ctx), 0xFFE6C987.toInt(), .1f)
        title.textSize = fit(a.title.uppercase(), title, col, w * .078f, w * .05f, 5)
        val tl = com.cerniera.kit.Cornice.laid(StaticLayout.Builder.obtain(a.title.uppercase(), 0, a.title.uppercase().length, title, col).setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setBreakStrategy(Layout.BREAK_STRATEGY_BALANCED).setLineSpacing(0f, 1.25f).setMaxLines(5)
            .setEllipsize(android.text.TextUtils.TruncateAt.END).setIncludePad(false).build(), a.title.uppercase())
        val ty = h * .36f - tl.height / 2f
        gilt(title, ty, ty + tl.height)
        // The stamp sits slightly into the cloth: a dark edge above, then the gold
        val shadow = TextPaint(title).apply { shader = null; color = withAlpha(0x000000, .45f) }
        val sl = com.cerniera.kit.Cornice.laid(StaticLayout.Builder.obtain(a.title.uppercase(), 0, a.title.uppercase().length, shadow, col).setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setBreakStrategy(Layout.BREAK_STRATEGY_BALANCED).setLineSpacing(0f, 1.25f).setMaxLines(5)
            .setEllipsize(android.text.TextUtils.TruncateAt.END).setIncludePad(false).build(), a.title.uppercase())
        val lx = w * .055f + (w - w * .055f - col) / 2f
        c.save(); c.translate(lx, ty - 1.2f * dp); sl.draw(c); c.restore()
        c.save(); c.translate(lx, ty); tl.draw(c); c.restore()
        // A gilt panel of double rules around the title, and a fleuron beneath
        val gp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFD8B873.toInt(); style = Paint.Style.STROKE; strokeWidth = 1f * dp }
        val pl = lx - 14 * dp; val pt = ty - 18 * dp; val pr = lx + col + 14 * dp; val pb = ty + tl.height + 18 * dp
        c.drawRect(pl, pt, pr, pb, gp); c.drawRect(pl + 4 * dp, pt + 4 * dp, pr - 4 * dp, pb - 4 * dp, gp)
        gp.style = Paint.Style.FILL
        val fx = (pl + pr) / 2; val fy = pb + 30 * dp; val fs = 6 * dp
        c.drawPath(Path().apply { moveTo(fx, fy - fs); lineTo(fx + fs, fy); lineTo(fx, fy + fs); lineTo(fx - fs, fy); close() }, gp)
        gp.strokeWidth = .9f * dp; c.drawLine(fx - 34 * dp, fy, fx - fs - 5 * dp, fy, gp); c.drawLine(fx + fs + 5 * dp, fy, fx + 34 * dp, fy, gp)
        val by = author(a).ifBlank { a.site.uppercase() }
        val byP = paint(ctx, Kit.sans(ctx, 500), 0xFFD8B873.toInt(), .3f).apply { textSize = w * .032f }
        set(c, by, byP, lx, h * .86f, col, 1, 1f)
    }

    /** Marmo: marbled boards, a printed paper label pasted on. */
    private fun marmo(c: Canvas, w: Int, h: Int, a: Article, ctx: Context) {
        val dp = ctx.resources.displayMetrics.density
        val r = seeded(a)
        val palettes = arrayOf(
            intArrayOf(0xFF1F2B4A.toInt(), 0xFFE9DFC9.toInt(), 0xFFB5552F.toInt(), 0xFFC9A04F.toInt()),
            intArrayOf(0xFF233A31.toInt(), 0xFFEDE4D1.toInt(), 0xFF8C2F2B.toInt(), 0xFF6F8F86.toInt()),
            intArrayOf(0xFF3A2440.toInt(), 0xFFF0E6D6.toInt(), 0xFF2F5E7A.toInt(), 0xFFD1A75A.toInt()),
        )
        val pal = palettes[Math.floorMod(a.title.hashCode() / 7, palettes.size)]
        // The marbling: combed bands of colour, pulled about by layered swirls (domain warping),
        // drawn small and laid over the board smoothly
        val bw = 420; val bh = (bw * h / w.toFloat()).toInt().coerceAtLeast(1)
        val px = IntArray(bw * bh)
        val f = FloatArray(6) { 1.5f + 5f * r.nextFloat() }; val ph = FloatArray(6) { 6.28f * r.nextFloat() }
        for (j in 0 until bh) for (i in 0 until bw) {
            val u = i / bw.toFloat(); val v = j / bh.toFloat() * h / w
            val wx = sin(v * f[0] + ph[0]) * .35f + sin((u + v) * f[1] + ph[1]) * .18f
            val wy = sin(u * f[2] + ph[2]) * .35f + sin((u - v) * f[3] + ph[3]) * .15f
            val q = sin((u + wx) * f[4] * 2.2f + sin((v + wy) * f[5] * 1.6f) * 2.4f + ph[4])
            val vein = sin((v + wy * 1.4f) * 38f + q * 3f)
            val col = when {
                vein > .92f -> pal[3]
                q > .45f -> pal[2]
                q > -.15f -> pal[1]
                else -> pal[0]
            }
            px[j * bw + i] = col
        }
        val bmp = android.graphics.Bitmap.createBitmap(px, bw, bh, android.graphics.Bitmap.Config.ARGB_8888)
        c.drawBitmap(bmp, null, android.graphics.RectF(0f, 0f, w.toFloat(), h.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
        // The label: cream paper with a double rule, a soft shadow where it sits on the board
        val lw = w * .66f; val lh = h * .27f; val lx = (w - lw) / 2; val ly = h * .27f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = withAlpha(0x000000, .28f); c.drawRect(lx + 2 * dp, ly + 3 * dp, lx + lw + 2 * dp, ly + lh + 3 * dp, p)
        p.color = 0xFFF1E9D7.toInt(); c.drawRect(lx, ly, lx + lw, ly + lh, p)
        p.style = Paint.Style.STROKE; p.color = 0xFF2A2420.toInt(); p.strokeWidth = 1.4f * dp
        c.drawRect(lx + 6 * dp, ly + 6 * dp, lx + lw - 6 * dp, ly + lh - 6 * dp, p)
        p.strokeWidth = .7f * dp; c.drawRect(lx + 9 * dp, ly + 9 * dp, lx + lw - 9 * dp, ly + lh - 9 * dp, p)
        p.style = Paint.Style.FILL
        val col = (lw - 34 * dp).toInt()
        val t = paint(ctx, Kit.display(ctx), 0xFF221C18.toInt(), .04f)
        t.textSize = fit(a.title, t, col, w * .07f, w * .042f, 4)
        val tl = com.cerniera.kit.Cornice.laid(StaticLayout.Builder.obtain(a.title, 0, a.title.length, t, col).setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setBreakStrategy(Layout.BREAK_STRATEGY_BALANCED).setLineSpacing(0f, 1.15f).setMaxLines(4)
            .setEllipsize(android.text.TextUtils.TruncateAt.END).setIncludePad(false).build(), a.title)
        val by = author(a).ifBlank { a.site.uppercase() }
        val byP = paint(ctx, Kit.sans(ctx, 500), 0xFF5A4E44.toInt(), .25f).apply { textSize = w * .028f }
        val total = tl.height + 16 * dp + byP.textSize
        var y = ly + (lh - total) / 2
        c.save(); c.translate(lx + 17 * dp, y); tl.draw(c); c.restore(); y += tl.height + 16 * dp
        set(c, by, byP, lx + 17 * dp, y, col, 1, 1f)
    }

    /** Luna: a night piece, a stippled moon over a dark field, the title in champagne. */
    private fun luna(c: Canvas, w: Int, h: Int, a: Article, ctx: Context) {
        val dp = ctx.resources.displayMetrics.density
        val r = seeded(a)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = android.graphics.LinearGradient(0f, 0f, 0f, h.toFloat(), 0xFF0B1020.toInt(), 0xFF18203A.toInt(), android.graphics.Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p); p.shader = null
        // Stars, a few bright, most faint
        repeat(260) {
            val b = r.nextFloat().pow(3f)
            p.color = withAlpha(0xF3ECDD, .15f + .75f * b)
            c.drawCircle(r.nextFloat() * w, r.nextFloat() * h * .62f, (.4f + 1.1f * b) * dp, p)
        }
        // The moon: a disc of stipple, lit to a phase grown from the title, with darker seas
        val cx = w * .5f; val cy = h * .33f; val rad = w * .27f
        val phase = .25f + .7f * r.nextFloat()           // how much of the disc is lit, from the right
        val seas = List(6) { floatArrayOf(cx + (r.nextFloat() - .5f) * rad * 1.1f, cy + (r.nextFloat() - .5f) * rad * 1.1f, rad * (.15f + .25f * r.nextFloat())) }
        val n = (rad * rad * 3.14f / (2.1f * dp * dp)).toInt().coerceAtMost(70000)
        repeat(n) {
            val ang = r.nextFloat() * 6.2832f; val rr = rad * kotlin.math.sqrt(r.nextFloat())
            val x = cx + rr * kotlin.math.cos(ang); val y = cy + rr * sin(ang)
            // Lit if right of the terminator (an ellipse across the disc)
            val yy = (y - cy) / rad; val half = kotlin.math.sqrt((1 - yy * yy).coerceAtLeast(0f))
            val term = cx + rad * half * (1 - 2 * phase)
            var d = if (x > term) .9f else .06f
            val limb = (rr / rad); d *= (1f - .35f * limb.pow(6f))
            for (s in seas) { val dx = x - s[0]; val dy = y - s[1]; if (dx * dx + dy * dy < s[2] * s[2]) d *= .62f }
            if (r.nextFloat() < d) {
                p.color = withAlpha(0xF3ECDD, .55f + .45f * r.nextFloat())
                c.drawCircle(x, y, (.45f + .35f * r.nextFloat()) * dp, p)
            }
        }
        val m = w * .1f; val col = (w - 2 * m).toInt()
        val t = paint(ctx, Kit.display(ctx), 0xFFD9BB86.toInt(), .2f)
        t.textSize = fit(a.title.uppercase(), t, col, w * .068f, w * .043f, 5)
        val y = set(c, a.title.uppercase(), t, m, h * .64f, col, 5, 1.3f)
        val by = author(a)
        val byP = paint(ctx, Kit.sans(ctx, 500), withAlpha(0xF3ECDD, .75f), .3f).apply { textSize = w * .03f }
        set(c, by.ifBlank { a.site.uppercase() }, byP, m, max(y + 22 * dp, h * .86f), col, 1, 1f)
    }

    /** Onda: a woodblock seascape with layered swells, scalloped crests, spray, and a printed sun disc. */
    private fun onda(c: Canvas, w: Int, h: Int, a: Article, ctx: Context) {
        val dp = ctx.resources.displayMetrics.density
        val r = seeded(a)
        // [skyTop, skyBot, sun, deepWave, midWave, paleWave, foam, ink]
        val palettes = arrayOf(
            intArrayOf(0xFFF3EAD8.toInt(), 0xFFE6D7BE.toInt(), 0xFFC7462B.toInt(), 0xFF16314A.toInt(), 0xFF285378.toInt(), 0xFF567D9B.toInt(), 0xFFF5EFE2.toInt(), 0xFF162433.toInt()),
            intArrayOf(0xFFF0E9DC.toInt(), 0xFFDED2BC.toInt(), 0xFFD18A36.toInt(), 0xFF173A3A.toInt(), 0xFF2B605E.toInt(), 0xFF5B8C85.toInt(), 0xFFF5EFE2.toInt(), 0xFF142828.toInt()),
            intArrayOf(0xFF131A26.toInt(), 0xFF1F2B3E.toInt(), 0xFFD9BB86.toInt(), 0xFF0A121D.toInt(), 0xFF1D334D.toInt(), 0xFF395675.toInt(), 0xFFE9DFC9.toInt(), 0xFFF3ECDD.toInt()),
        )
        val pal = palettes[Math.floorMod((a.title + a.site).hashCode(), palettes.size)]
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 0f, h * .65f, pal[0], pal[1], Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p); p.shader = null

        // Woodblock grain lines across the sky
        p.color = withAlpha(pal[7] and 0xFFFFFF, .035f); p.strokeWidth = .9f * dp
        var gy = 0f
        while (gy < h * .65f) {
            c.drawLine(0f, gy, w.toFloat(), gy + (r.nextFloat() - .5f) * 2f * dp, p)
            gy += (3.5f + r.nextFloat() * 3.5f) * dp
        }

        // Printed sun/moon disc resting near the horizon
        val sunX = w * (.28f + .44f * r.nextFloat())
        val sunY = h * .53f
        val sunR = w * .155f
        p.color = pal[2]; c.drawCircle(sunX, sunY, sunR, p)
        // Subtle woodblock paper flecks over the disc
        p.color = withAlpha(pal[0] and 0xFFFFFF, .14f)
        repeat(140) {
            val ang = r.nextFloat() * 6.283f; val rr = sunR * sqrt(r.nextFloat())
            c.drawCircle(sunX + rr * cos(ang), sunY + rr * sin(ang), (.5f + .6f * r.nextFloat()) * dp, p)
        }

        // Hairline print frame, the sea rising over its foot
        val frame = w * .065f
        p.style = Paint.Style.STROKE; p.color = withAlpha(pal[7] and 0xFFFFFF, .28f); p.strokeWidth = 1f * dp
        c.drawRect(frame, frame, w - frame, h - frame, p)
        p.style = Paint.Style.FILL

        // Layered woodblock wave bands rising from the lower half
        val waveCols = intArrayOf(pal[5], pal[4], pal[3], blend(pal[3], 0xFF070C14.toInt(), .35f))
        val path = Path()
        for (layer in 0..3) {
            val baseY = h * (.57f + layer * .095f)
            val amp = h * (.028f + layer * .009f)
            val freq = 2.1f + layer * .65f
            val ph = r.nextFloat() * 6.283f
            path.reset()
            path.moveTo(0f, h.toFloat())
            val steps = 72
            for (i in 0..steps) {
                val t = i.toFloat() / steps
                val x = t * w
                // Asymmetric curling swell: steep rise, gentle back
                val wave = sin(t * PI.toFloat() * freq + ph) * amp +
                    sin(t * PI.toFloat() * freq * 2f + ph * 1.4f) * amp * .28f -
                    cos(t * PI.toFloat() * 1.1f + layer) * amp * .45f
                path.lineTo(x, baseY + wave)
            }
            path.lineTo(w.toFloat(), h.toFloat()); path.close()
            p.style = Paint.Style.FILL; p.color = waveCols[layer]
            c.drawPath(path, p)

            // Scalloped foam crest + woodblock contour ribs
            p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND
            p.color = withAlpha(pal[6] and 0xFFFFFF, .78f - layer * .08f)
            p.strokeWidth = (2.2f - layer * .2f) * dp
            val crest = Path()
            for (i in 0..steps) {
                val t = i.toFloat() / steps
                val x = t * w
                val y = baseY + sin(t * PI.toFloat() * freq + ph) * amp +
                    sin(t * PI.toFloat() * freq * 2f + ph * 1.4f) * amp * .28f -
                    cos(t * PI.toFloat() * 1.1f + layer) * amp * .45f
                if (i == 0) crest.moveTo(x, y) else crest.lineTo(x, y)
            }
            c.drawPath(crest, p)
            // Spray flung up from the first two crests, thinning as it rises
            if (layer < 2) {
                p.style = Paint.Style.FILL
                repeat(110) {
                    val t = r.nextFloat(); val up = r.nextFloat().let { it * it }
                    val y = baseY + sin(t * PI.toFloat() * freq + ph) * amp + sin(t * PI.toFloat() * freq * 2f + ph * 1.4f) * amp * .28f - cos(t * PI.toFloat() * 1.1f + layer) * amp * .45f
                    p.color = withAlpha(pal[6] and 0xFFFFFF, .85f * (1f - up))
                    c.drawCircle(t * w, y - 2 * dp - up * h * .05f, (.5f + .9f * r.nextFloat() * (1f - up)) * dp, p)
                }
                p.style = Paint.Style.STROKE
                p.color = withAlpha(pal[6] and 0xFFFFFF, .78f - layer * .08f)
            }

            // Secondary interior wave striations
            p.color = withAlpha(pal[6] and 0xFFFFFF, .22f); p.strokeWidth = .9f * dp
            for (rib in 1..2) {
                val off = rib * 9f * dp
                c.save(); c.translate(0f, off); c.drawPath(crest, p); c.restore()
            }
            p.style = Paint.Style.FILL
        }

        // Typography in the upper sky field
        val m = w * .115f; val col = (w - 2 * m).toInt()
        val siteP = paint(ctx, Kit.sans(ctx, 500), withAlpha(pal[7] and 0xFFFFFF, .65f), .32f).apply { textSize = w * .028f }
        var y = set(c, a.site.uppercase().ifBlank { "DORSO" }, siteP, m, h * .105f, col, 1, 1f) + 14 * dp
        val titleP = paint(ctx, Kit.display(ctx), pal[7], .07f)
        titleP.textSize = fit(a.title.uppercase(), titleP, col, w * .082f, w * .048f, 4)
        y = set(c, a.title.uppercase(), titleP, m, y, col, 4, 1.22f)
        val by = author(a)
        if (by.isNotEmpty()) {
            p.color = pal[2]; p.strokeWidth = 1.3f * dp
            c.drawLine(w / 2f - 18 * dp, y + 12 * dp, w / 2f + 18 * dp, y + 12 * dp, p)
            val byP = paint(ctx, Kit.sans(ctx, 500), withAlpha(pal[7] and 0xFFFFFF, .78f), .24f).apply { textSize = w * .031f }
            set(c, by, byP, m, y + 22 * dp, col, 1, 1f)
        }
    }

    /** Botanica: an engraved herbarium monograph plate with a seeded, veined botanical specimen. */
    private fun botanica(c: Canvas, w: Int, h: Int, a: Article, ctx: Context) {
        val dp = ctx.resources.displayMetrics.density
        val r = seeded(a)
        // [paper, ink, leafFill, accent]
        val palettes = arrayOf(
            intArrayOf(0xFFF3ECE0.toInt(), 0xFF1F2B24.toInt(), 0xFF3E614B.toInt(), 0xFF9C5138.toInt()),
            intArrayOf(0xFFF5EFE4.toInt(), 0xFF2B241E.toInt(), 0xFF566844.toInt(), 0xFFB07839.toInt()),
            intArrayOf(0xFF121C18.toInt(), 0xFFEFE6D6.toInt(), 0xFF315443.toInt(), 0xFFD9BB86.toInt()),
        )
        val pal = palettes[Math.floorMod(a.title.hashCode() / 3, palettes.size)]
        c.drawColor(pal[0])
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        // Subtle rag-paper fibre grain
        p.color = withAlpha(pal[1] and 0xFFFFFF, .035f)
        repeat(1600) { c.drawCircle(r.nextFloat() * w, r.nextFloat() * h, .5f * dp, p) }

        // Double engraved plate frame with corner registration marks
        val f1 = w * .06f; val f2 = f1 + 4.5f * dp
        p.style = Paint.Style.STROKE
        p.color = withAlpha(pal[1] and 0xFFFFFF, .48f); p.strokeWidth = 1.2f * dp
        c.drawRect(f1, f1, w - f1, h - f1, p)
        p.color = withAlpha(pal[1] and 0xFFFFFF, .22f); p.strokeWidth = .7f * dp
        c.drawRect(f2, f2, w - f2, h - f2, p)

        // Engraved botanical branch growing upward from the lower margin
        val stemBaseX = w * (.44f + .12f * r.nextFloat())
        val stemBaseY = h * .89f
        val stemTopY = h * .40f
        val sway = (if (r.nextBoolean()) 1f else -1f) * w * (.09f + .06f * r.nextFloat())
        fun stemX(t: Float) = stemBaseX + sway * sin(t * PI.toFloat() * .95f) + (sway * .25f) * t * t
        fun stemY(t: Float) = stemBaseY - (stemBaseY - stemTopY) * t

        // Draw curved stem
        val stemPath = Path()
        for (i in 0..48) {
            val t = i / 48f
            val sx = stemX(t); val sy = stemY(t)
            if (i == 0) stemPath.moveTo(sx, sy) else stemPath.lineTo(sx, sy)
        }
        p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND
        p.color = pal[1]; p.strokeWidth = 1.9f * dp
        c.drawPath(stemPath, p)

        // Paired alternating leaves with engraved midrib and lateral veins
        val leafCount = 9 + r.nextInt(5)
        val leafPath = Path()
        for (i in 1..leafCount) {
            val t = .14f + .78f * (i.toFloat() / (leafCount + 1))
            val side = if (i % 2 == 0) 1f else -1f
            val sx = stemX(t); val sy = stemY(t)
            val sizeScale = sin(PI.toFloat() * (.15f + .75f * t))
            val len = w * (.14f + .09f * sizeScale) * (.85f + .25f * r.nextFloat())
            val wid = len * (.34f + .12f * r.nextFloat())
            val ang = (-PI / 2.0 + side * (.55 + .42 * r.nextDouble())).toFloat()
            val ex = sx + cos(ang) * len; val ey = sy + sin(ang) * len
            val nx = -sin(ang); val ny = cos(ang)

            // Petiole
            p.style = Paint.Style.STROKE; p.color = pal[1]; p.strokeWidth = 1.1f * dp
            val px0 = sx + cos(ang) * (len * .16f); val py0 = sy + sin(ang) * (len * .16f)
            c.drawLine(sx, sy, px0, py0, p)

            // Leaf blade
            val mx = (px0 + ex) * .5f; val my = (py0 + ey) * .5f
            leafPath.reset()
            leafPath.moveTo(px0, py0)
            leafPath.quadTo(mx + nx * wid, my + ny * wid, ex, ey)
            leafPath.quadTo(mx - nx * wid, my - ny * wid, px0, py0)
            leafPath.close()

            p.style = Paint.Style.FILL; p.color = withAlpha(pal[2] and 0xFFFFFF, .28f + .14f * (i % 3))
            c.drawPath(leafPath, p)
            p.style = Paint.Style.STROKE; p.color = pal[1]; p.strokeWidth = 1.05f * dp
            c.drawPath(leafPath, p)

            // Midrib + delicate venation
            p.strokeWidth = .75f * dp; p.color = withAlpha(pal[1] and 0xFFFFFF, .72f)
            c.drawLine(px0, py0, ex, ey, p)
            c.save(); c.clipPath(leafPath)
            for (v in 1..4) {
                val vt = v / 5f
                val vx = px0 + (ex - px0) * vt; val vy = py0 + (ey - py0) * vt
                val vLen = wid * .72f * sin(vt * PI.toFloat())
                val tipX = px0 + (ex - px0) * (vt + .16f); val tipY = py0 + (ey - py0) * (vt + .16f)
                c.drawLine(vx, vy, tipX + nx * vLen * .65f, tipY + ny * vLen * .65f, p)
                c.drawLine(vx, vy, tipX - nx * vLen * .65f, tipY - ny * vLen * .65f, p)
            }
            c.restore()

            // Occasional berry/bud on accent nodes
            if (i % 3 == 0) {
                val bx = sx + cos(ang - side * .35f) * (len * .38f)
                val by = sy + sin(ang - side * .35f) * (len * .38f)
                p.style = Paint.Style.STROKE; p.color = pal[1]; p.strokeWidth = .8f * dp
                c.drawLine(sx, sy, bx, by, p)
                p.style = Paint.Style.FILL; p.color = pal[3]
                c.drawCircle(bx, by, 3.6f * dp, p)
                p.style = Paint.Style.STROKE; p.color = pal[1]; p.strokeWidth = .7f * dp
                c.drawCircle(bx, by, 3.6f * dp, p)
            }
        }

        // Terminal blossom / bud at tip of stem
        val tx = stemX(1f); val ty = stemY(1f)
        p.style = Paint.Style.FILL; p.color = pal[3]
        c.drawCircle(tx, ty, 5f * dp, p)
        p.style = Paint.Style.STROKE; p.color = pal[1]; p.strokeWidth = 1f * dp
        c.drawCircle(tx, ty, 5f * dp, p)

        // Specimen typography in the upper field + plate number at the foot
        p.style = Paint.Style.FILL
        val m = w * .12f; val col = (w - 2 * m).toInt()
        val plateNo = "TAB. ${1 + Math.floorMod(a.title.hashCode(), 48)}"
        val figP = paint(ctx, Kit.sans(ctx, 500), pal[3], .34f).apply { textSize = w * .026f }
        var y = set(c, plateNo, figP, m, h * .095f, col, 1, 1f) + 14 * dp
        val titleP = paint(ctx, Kit.display(ctx), pal[1], .05f)
        titleP.textSize = fit(a.title, titleP, col, w * .082f, w * .048f, 4)
        y = set(c, a.title, titleP, m, y, col, 4, 1.18f)
        val by = author(a).ifBlank { a.site.uppercase() }
        val byP = paint(ctx, Kit.sans(ctx, 500), withAlpha(pal[1] and 0xFFFFFF, .7f), .28f).apply { textSize = w * .027f }
        set(c, by, byP, m, h * .915f, col, 1, 1f)
    }

    /** Arco: Italian architectural rationalism — receding classical portico arches with cast geometric light. */
    private fun arco(c: Canvas, w: Int, h: Int, a: Article, ctx: Context) {
        val dp = ctx.resources.displayMetrics.density
        val r = seeded(a)
        // [wall, deepShadow, sunLight, archVoid, ink, accent]
        val palettes = arrayOf(
            intArrayOf(0xFFE6D5BF.toInt(), 0xFFB89E82.toInt(), 0xFFF7EFE2.toInt(), 0xFF2B221C.toInt(), 0xFF211B16.toInt(), 0xFFB84F32.toInt()),
            intArrayOf(0xFFC96E4B.toInt(), 0xFF93462C.toInt(), 0xFFE89B79.toInt(), 0xFF231816.toInt(), 0xFFF5EDE0.toInt(), 0xFFD9BB86.toInt()),
            intArrayOf(0xFF1F272B.toInt(), 0xFF13181B.toInt(), 0xFF334047.toInt(), 0xFF0A0D0F.toInt(), 0xFFF2EADB.toInt(), 0xFFD9BB86.toInt()),
        )
        val pal = palettes[Math.floorMod((a.title + a.site).hashCode(), palettes.size)]
        c.drawColor(pal[0])
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        // Architectural portico geometry occupying the lower 62% of the cover
        val entablatureY = h * .38f
        val plinthY = h * .86f
        val leftX = w * .10f; val rightX = w * .90f
        val portW = rightX - leftX

        // Horizontal cornice / entablature band
        p.color = pal[1]; c.drawRect(0f, entablatureY - 8 * dp, w.toFloat(), entablatureY, p)
        p.color = pal[2]; c.drawRect(0f, entablatureY, w.toFloat(), entablatureY + 3 * dp, p)

        // Floor plane beneath the arcade
        p.color = pal[1]; c.drawRect(0f, plinthY, w.toFloat(), h.toFloat(), p)

        // A vaulted passage seen through each arch: rib after rib drawing in to one vanishing point,
        // paler towards the far end, where it opens on the sea with the sun standing on it
        val twin = r.nextBoolean()
        val side = if (r.nextBoolean()) 1f else -1f
        fun arch(l: Float, t: Float, rr: Float, b: Float) = Path().apply {
            val ww = rr - l
            moveTo(l, b); lineTo(l, t + ww / 2); arcTo(RectF(l, t, rr, t + ww), 180f, 180f, false); lineTo(rr, b); close()
        }
        fun drawArchPortal(ax: Float, aw: Float, top: Float, bottom: Float, depth: Int) {
            val vx = ax + aw * (.5f + .1f * side); val vy = bottom - (bottom - top) * .3f
            val f = FloatArray(depth + 1) { k -> .72f.pow(k) }
            fun lx(k: Int) = vx + (ax - vx) * f[k]
            fun rx(k: Int) = vx + (ax + aw - vx) * f[k]
            fun ty(k: Int) = vy + (top - vy) * f[k]
            fun by(k: Int) = vy + (bottom - vy) * f[k]
            for (k in 0 until depth) {
                val near = k / (depth - 1f)
                val stone = blend(pal[3], pal[1], .1f + .8f * near)
                c.save(); c.clipPath(arch(lx(k), ty(k), rx(k), by(k)))
                p.style = Paint.Style.FILL; p.color = stone; c.drawRect(lx(k), ty(k), rx(k), by(k), p)
                // One wall in the light from the far end, the other in shade
                fun wall(x0: Float, x1: Float, colour: Int) {
                    p.color = colour
                    c.drawPath(Path().apply { moveTo(x0, by(k)); lineTo(x0, ty(k)); lineTo(x1, ty(k + 1)); lineTo(x1, by(k + 1)); close() }, p)
                }
                wall(lx(k), lx(k + 1), if (side > 0) blend(stone, pal[2], .16f) else blend(stone, pal[3], .35f))
                wall(rx(k), rx(k + 1), if (side > 0) blend(stone, pal[3], .35f) else blend(stone, pal[2], .16f))
                // The floor, the light running down it
                p.color = blend(stone, pal[2], .3f + .35f * near)
                c.drawPath(Path().apply { moveTo(lx(k), by(k)); lineTo(rx(k), by(k)); lineTo(rx(k + 1), by(k + 1)); lineTo(lx(k + 1), by(k + 1)); close() }, p)
                c.restore()
                // The rib's lit arris
                if (k > 0) { p.style = Paint.Style.STROKE; p.color = withAlpha(pal[2] and 0xFFFFFF, .22f + .3f * near); p.strokeWidth = .9f * dp; c.drawPath(arch(lx(k), ty(k), rx(k), by(k)), p) }
            }
            // The far opening: sky, the sun, the sea
            val l = lx(depth); val t = ty(depth); val rr = rx(depth); val b = by(depth)
            p.style = Paint.Style.FILL
            c.save(); c.clipPath(arch(l, t, rr, b))
            p.color = blend(pal[2], 0xFFFFF6E4.toInt(), .45f); c.drawRect(l, t, rr, b, p)
            val sea = b - (b - t) * .3f
            p.color = pal[5]; c.drawCircle(l + (rr - l) * .5f, sea - (rr - l) * .08f, (rr - l) * .25f, p)
            p.color = blend(pal[1], 0xFF35606B.toInt(), .7f); c.drawRect(l, sea, rr, b, p)
            c.restore()

            // Crisp stone archivolt: two mouldings and a keystone on the crown
            val outer = arch(ax, top, ax + aw, bottom)
            p.style = Paint.Style.STROKE; p.color = pal[1]; p.strokeWidth = 7f * dp; c.save()
            c.clipOutPath(outer); c.drawPath(arch(ax, top, ax + aw, bottom), p)
            p.color = withAlpha(pal[2] and 0xFFFFFF, .7f); p.strokeWidth = 1.2f * dp
            c.drawPath(arch(ax - 4.5f * dp, top - 4.5f * dp, ax + aw + 4.5f * dp, bottom), p); c.restore()
            p.style = Paint.Style.FILL; p.color = pal[5]
            val kx = ax + aw / 2
            c.drawPath(Path().apply { moveTo(kx - 5 * dp, top - 8 * dp); lineTo(kx + 5 * dp, top - 8 * dp); lineTo(kx + 3.2f * dp, top + 3 * dp); lineTo(kx - 3.2f * dp, top + 3 * dp); close() }, p)
        }

        if (twin) {
            val gap = w * .06f
            val aw = (portW - gap) / 2f
            drawArchPortal(leftX, aw, entablatureY + h * .05f, plinthY, 4)
            drawArchPortal(leftX + aw + gap, aw, entablatureY + h * .05f, plinthY, 4)
        } else {
            val aw = portW * .78f
            drawArchPortal((w - aw) / 2f, aw, entablatureY + h * .045f, plinthY, 5)
        }

        // Cast diagonal plinth shadow
        val sh = Path().apply {
            moveTo(0f, plinthY); lineTo(w.toFloat(), plinthY)
            lineTo(w.toFloat(), plinthY + 14 * dp); lineTo(0f, plinthY + 26 * dp); close()
        }
        p.color = withAlpha(0x000000, .14f); c.drawPath(sh, p)

        // Typography in the upper entablature field + plinth author
        val m = w * .10f; val col = (w - 2 * m).toInt()
        val siteP = paint(ctx, Kit.sans(ctx, 600), pal[5], .34f).apply { textSize = w * .028f }
        var y = set(c, a.site.uppercase().ifBlank { "DORSO" }, siteP, m, h * .085f, col, 1, 1f) + 12 * dp
        val titleP = paint(ctx, Kit.display(ctx), pal[4], .12f)
        titleP.textSize = fit(a.title.uppercase(), titleP, col, w * .076f, w * .044f, 4)
        set(c, a.title.uppercase(), titleP, m, y, col, 4, 1.18f)

        val by = author(a).ifBlank { "${a.minutes} MIN READ" }
        val byP = paint(ctx, Kit.sans(ctx, 500), withAlpha(pal[4] and 0xFFFFFF, .82f), .28f).apply { textSize = w * .03f }
        set(c, by, byP, m, plinthY + (h - plinthY) * .44f, col, 1, 1f)
    }

    /** Carta: an antique nautical & celestial chart with 16-point compass rose, rhumb lines, and cartouche. */
    private fun carta(c: Canvas, w: Int, h: Int, a: Article, ctx: Context) {
        val dp = ctx.resources.displayMetrics.density
        val r = seeded(a)
        // [ground, ink, mutedInk, accent, cartoucheBg]
        val palettes = arrayOf(
            intArrayOf(0xFF0E1A2B.toInt(), 0xFFF0E6D2.toInt(), 0xFF7B90AD.toInt(), 0xFFD9BB86.toInt(), 0xFF132238.toInt()),
            intArrayOf(0xFFF0E6D1.toInt(), 0xFF231D17.toInt(), 0xFF7A6D5C.toInt(), 0xFF9E3B2B.toInt(), 0xFFF7F0E0.toInt()),
            intArrayOf(0xFF12231E.toInt(), 0xFFEFE6D4.toInt(), 0xFF6B8A7E.toInt(), 0xFFD9BB86.toInt(), 0xFF182E28.toInt()),
        )
        val pal = palettes[Math.floorMod(a.title.hashCode() / 5, palettes.size)]
        c.drawColor(pal[0])
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        // Compass centre in the lower-middle field
        val cx = w * (.38f + .24f * r.nextFloat())
        val cy = h * .64f
        val outerR = w * .34f

        // Radiating rhumb lines (32 winds) across the whole sheet
        p.style = Paint.Style.STROKE; p.strokeWidth = .65f * dp
        val reach = max(w, h) * 1.4f
        for (i in 0 until 32) {
            val ang = (i * PI / 16.0).toFloat()
            p.color = withAlpha(pal[2] and 0xFFFFFF, if (i % 4 == 0) .34f else .16f)
            c.drawLine(cx, cy, cx + cos(ang) * reach, cy + sin(ang) * reach, p)
        }

        // Latitude / meridian arcs
        p.color = withAlpha(pal[2] and 0xFFFFFF, .22f); p.strokeWidth = .8f * dp
        for (k in 1..4) {
            c.drawCircle(cx, cy, outerR * (.55f + k * .48f), p)
        }

        // Graduated degree ring around the compass rose
        p.color = withAlpha(pal[3] and 0xFFFFFF, .75f); p.strokeWidth = 1.3f * dp
        c.drawCircle(cx, cy, outerR, p)
        p.strokeWidth = .75f * dp
        c.drawCircle(cx, cy, outerR * .92f, p)
        for (deg in 0 until 72) {
            val ang = (deg * 5.0 * PI / 180.0).toFloat()
            val inner = if (deg % 6 == 0) outerR * .86f else outerR * .92f
            p.color = withAlpha(pal[3] and 0xFFFFFF, if (deg % 6 == 0) .85f else .4f)
            c.drawLine(cx + cos(ang) * inner, cy + sin(ang) * inner, cx + cos(ang) * outerR, cy + sin(ang) * outerR, p)
        }

        // 16-point faceted compass star (alternating dark/lit halves per ray)
        fun drawStar(points: Int, tipR: Float, waistR: Float, fillA: Int, fillB: Int) {
            val ray = Path()
            for (i in 0 until points) {
                val a0 = (i * 2.0 * PI / points - PI / 2.0).toFloat()
                val aL = a0 - (PI / points).toFloat()
                val aR = a0 + (PI / points).toFloat()
                val tx = cx + cos(a0) * tipR; val ty = cy + sin(a0) * tipR
                val lx = cx + cos(aL) * waistR; val ly = cy + sin(aL) * waistR
                val rx = cx + cos(aR) * waistR; val ry = cy + sin(aR) * waistR
                p.style = Paint.Style.FILL
                ray.reset(); ray.moveTo(cx, cy); ray.lineTo(tx, ty); ray.lineTo(lx, ly); ray.close()
                p.color = fillA; c.drawPath(ray, p)
                ray.reset(); ray.moveTo(cx, cy); ray.lineTo(tx, ty); ray.lineTo(rx, ry); ray.close()
                p.color = fillB; c.drawPath(ray, p)
            }
        }
        drawStar(8, outerR * .62f, outerR * .14f, withAlpha(pal[2] and 0xFFFFFF, .55f), withAlpha(pal[1] and 0xFFFFFF, .22f))
        drawStar(4, outerR * .84f, outerR * .16f, pal[3], pal[1])
        p.style = Paint.Style.FILL; p.color = pal[0]; c.drawCircle(cx, cy, outerR * .07f, p)
        p.style = Paint.Style.STROKE; p.color = pal[3]; p.strokeWidth = 1.1f * dp; c.drawCircle(cx, cy, outerR * .07f, p)

        // Border with alternating scale bar dashes
        val b = w * .055f
        p.style = Paint.Style.STROKE; p.color = withAlpha(pal[3] and 0xFFFFFF, .65f); p.strokeWidth = 1.2f * dp
        c.drawRect(b, b, w - b, h - b, p)
        c.drawRect(b + 4 * dp, b + 4 * dp, w - b - 4 * dp, h - b - 4 * dp, p)

        // Framed nautical cartouche in the upper half for title & author
        p.style = Paint.Style.FILL
        val cw = w * .74f; val ch = h * .28f; val cl = (w - cw) / 2f; val ct = h * .115f
        p.color = withAlpha(0x000000, .25f); c.drawRect(cl + 3 * dp, ct + 4 * dp, cl + cw + 3 * dp, ct + ch + 4 * dp, p)
        p.color = pal[4]; c.drawRect(cl, ct, cl + cw, ct + ch, p)
        p.style = Paint.Style.STROKE; p.color = pal[3]; p.strokeWidth = 1.4f * dp
        c.drawRect(cl + 5 * dp, ct + 5 * dp, cl + cw - 5 * dp, ct + ch - 5 * dp, p)
        p.strokeWidth = .7f * dp; c.drawRect(cl + 8.5f * dp, ct + 8.5f * dp, cl + cw - 8.5f * dp, ct + ch - 8.5f * dp, p)
        p.style = Paint.Style.FILL

        val col = (cw - 32 * dp).toInt()
        val titleP = paint(ctx, Kit.display(ctx), pal[1], .06f)
        titleP.textSize = fit(a.title.uppercase(), titleP, col, w * .068f, w * .042f, 4)
        val tl = com.cerniera.kit.Cornice.laid(StaticLayout.Builder.obtain(a.title.uppercase(), 0, a.title.uppercase().length, titleP, col)
            .setAlignment(Layout.Alignment.ALIGN_CENTER).setBreakStrategy(Layout.BREAK_STRATEGY_BALANCED)
            .setLineSpacing(0f, 1.18f).setMaxLines(4).setEllipsize(android.text.TextUtils.TruncateAt.END).setIncludePad(false).build(), a.title.uppercase())
        val by = author(a).ifBlank { a.site.uppercase() }
        val byP = paint(ctx, Kit.sans(ctx, 500), pal[3], .26f).apply { textSize = w * .027f }
        val totalH = tl.height + 14 * dp + byP.textSize
        var y = ct + (ch - totalH) / 2f
        c.save(); c.translate(cl + 16 * dp, y); tl.draw(c); c.restore()
        set(c, by, byP, cl + 16 * dp, y + tl.height + 14 * dp, col, 1, 1f)
    }

    /** Alpi: woodcut alpine mountain ridges with hatched shaded slopes and a burnished sun disc. */
    private fun alpi(c: Canvas, w: Int, h: Int, a: Article, ctx: Context) {
        val dp = ctx.resources.displayMetrics.density
        val r = seeded(a)
        // [skyTop, skyBot, sun, ridgeFar, ridgeMid, ridgeNear, ink]
        val palettes = arrayOf(
            intArrayOf(0xFFEFE5D4.toInt(), 0xFFDCC9AE.toInt(), 0xFFC96032.toInt(), 0xFF8B99A1.toInt(), 0xFF455763.toInt(), 0xFF1A242B.toInt(), 0xFF1A2228.toInt()),
            intArrayOf(0xFF11181F.toInt(), 0xFF23303D.toInt(), 0xFFD9BB86.toInt(), 0xFF3E5060.toInt(), 0xFF22303C.toInt(), 0xFF0C1217.toInt(), 0xFFF2EADB.toInt()),
            intArrayOf(0xFFF2EBE0.toInt(), 0xFFE2D8C7.toInt(), 0xFFB8873D.toInt(), 0xFF8A9686.toInt(), 0xFF425447.toInt(), 0xFF1B2620.toInt(), 0xFF1B241E.toInt()),
        )
        val pal = palettes[Math.floorMod((a.title + a.byline).hashCode(), palettes.size)]
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 0f, h * .65f, pal[0], pal[1], Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p); p.shader = null

        // Sun disc resting behind the distant saddle
        val sunX = w * (.32f + .36f * r.nextFloat())
        val sunY = h * .49f
        val sunR = w * .135f
        p.color = pal[2]; c.drawCircle(sunX, sunY, sunR, p)

        // Three ranges, each nearer one darker, mist lying at the foot of each. Every peak has a lit
        // face and a shaded one, parted by a broken spine and cut with a woodblock's slanting strokes
        val ridge = intArrayOf(pal[3], pal[4], pal[5])
        val base = floatArrayOf(h * .63f, h * .755f, h * .885f)
        val amp = floatArrayOf(h * .165f, h * .15f, h * .135f)
        for (layer in 0..2) {
            val peaks = 2 + layer
            val gap = w / peaks.toFloat()
            val shift = gap * (r.nextFloat() * .5f - .25f)
            // Valley, peak, valley… from beyond one edge to beyond the other
            val count = 2 * peaks + 3
            val xs = FloatArray(count) { i -> (i - 1) * gap / 2 + shift + (if (i % 2 == 0) 0f else gap * .16f * (r.nextFloat() - .5f)) }
            val ys = FloatArray(count) { i -> if (i % 2 == 0) base[layer] - amp[layer] * .22f * r.nextFloat() else base[layer] - amp[layer] * (.62f + .38f * r.nextFloat()) }
            val foot = h.toFloat()
            // The skyline between a valley and a peak is broken once or twice, never ruled
            val line = Path(); line.moveTo(xs[0], foot); line.lineTo(xs[0], ys[0])
            for (i in 1 until count) {
                for (q in 1..2) {
                    val t = q / 3f + .1f * (r.nextFloat() - .5f)
                    line.lineTo(xs[i - 1] + (xs[i] - xs[i - 1]) * t, ys[i - 1] + (ys[i] - ys[i - 1]) * t + amp[layer] * .07f * (r.nextFloat() - .35f))
                }
                line.lineTo(xs[i], ys[i])
            }
            line.lineTo(xs[count - 1], foot); line.close()
            val mist = blend(ridge[layer], pal[1], if (layer == 2) .05f else .38f)
            val solid = 0xFF000000.toInt()     // a shader takes the paint's own alpha: whole, for these
            p.style = Paint.Style.FILL; p.color = solid
            p.shader = LinearGradient(0f, base[layer] - amp[layer] * .6f, 0f, base[layer] + h * .11f, ridge[layer], mist, Shader.TileMode.CLAMP)
            c.drawPath(line, p); p.shader = null

            c.save(); c.clipPath(line)
            for (i in 1 until count step 2) {
                val reach = (base[layer] + amp[layer] * .55f) - ys[i]
                val far = if (i + 1 < count) xs[i + 1] else xs[i] + gap / 2
                val spine = FloatArray(6) { q -> xs[i] + gap * .07f * (if (q % 2 == 0) -1 else 1) * (if (q == 0) 0f else .5f + r.nextFloat()) + gap * .03f * q }
                val face = Path().apply {
                    moveTo(xs[i], ys[i] - 4 * dp)
                    for (q in 1..5) lineTo(spine[q], ys[i] + reach * q / 5f)
                    // Out along the foot of the slope to the valley, so the shade ends on the hill's own line
                    if (i + 1 < count) lineTo(far, ys[i + 1] + amp[layer] * .12f)
                    lineTo(far, ys[i] - 4 * dp); close()
                }
                // Darkest under the summit, gone by the foot, as the mist takes it
                p.shader = LinearGradient(0f, ys[i], 0f, ys[i] + reach, withAlpha(0x05090C, if (layer == 2) .5f else .36f), withAlpha(0x05090C, 0f), Shader.TileMode.CLAMP)
                c.drawPath(face, p); p.shader = null
                c.save(); c.clipPath(face)
                p.style = Paint.Style.STROKE; p.strokeWidth = .9f * dp
                p.shader = LinearGradient(0f, ys[i], 0f, ys[i] + reach * .8f, withAlpha(pal[0] and 0xFFFFFF, .3f), withAlpha(pal[0] and 0xFFFFFF, 0f), Shader.TileMode.CLAMP)
                var q = -reach
                while (q < gap) { c.drawLine(xs[i] - gap * .2f + q, ys[i], xs[i] - gap * .2f + q + reach * .7f, ys[i] + reach, p); q += 5f * dp }
                p.shader = null; p.style = Paint.Style.FILL
                c.restore()
            }
            // The lit edge of the skyline
            p.style = Paint.Style.STROKE; p.strokeWidth = 1.1f * dp; p.color = withAlpha(blend(pal[2], pal[0], .5f) and 0xFFFFFF, .4f - .1f * layer)
            c.drawPath(line, p); p.style = Paint.Style.FILL
            c.restore()
        }

        // Crisp topographic rule framing the sky
        val m = w * .10f; val col = (w - 2 * m).toInt()
        val siteP = paint(ctx, Kit.sans(ctx, 600), pal[2], .34f).apply { textSize = w * .028f }
        var y = set(c, a.site.uppercase().ifBlank { "DORSO" }, siteP, m, h * .09f, col, 1, 1f) + 14 * dp
        val titleP = paint(ctx, Kit.display(ctx), pal[6], .1f)
        titleP.textSize = fit(a.title.uppercase(), titleP, col, w * .08f, w * .045f, 4)
        y = set(c, a.title.uppercase(), titleP, m, y, col, 4, 1.22f)
        val by = author(a)
        if (by.isNotEmpty()) {
            val byP = paint(ctx, Kit.sans(ctx, 500), withAlpha(pal[6] and 0xFFFFFF, .75f), .25f).apply { textSize = w * .03f }
            set(c, by, byP, m, y + 16 * dp, col, 1, 1f)
        }
    }

    /** Fregio: Venetian Renaissance printers' ornament with geometric interlace border, rosettes, and medallion. */
    private fun fregio(c: Canvas, w: Int, h: Int, a: Article, ctx: Context) {
        val dp = ctx.resources.displayMetrics.density
        // [ground, ink, rubric, gold]
        val palettes = arrayOf(
            intArrayOf(0xFFF4ECDC.toInt(), 0xFF1F1A17.toInt(), 0xFF9B2626.toInt(), 0xFFB08A42.toInt()),
            intArrayOf(0xFF151312.toInt(), 0xFFF3EBD9.toInt(), 0xFFC74A38.toInt(), 0xFFD9BB86.toInt()),
            intArrayOf(0xFF281316.toInt(), 0xFFF4EBDC.toInt(), 0xFFD9BB86.toInt(), 0xFFCFA866.toInt()),
        )
        val pal = palettes[Math.floorMod((a.title + a.url).hashCode() / 3, palettes.size)]
        c.drawColor(pal[0])
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        // Outer & inner Venetian frame rules
        val f1 = w * .055f; val f2 = f1 + 14f * dp
        p.style = Paint.Style.STROKE
        p.color = pal[3]; p.strokeWidth = 1.5f * dp
        c.drawRect(f1, f1, w - f1, h - f1, p)
        c.drawRect(f2, f2, w - f2, h - f2, p)
        p.color = withAlpha(pal[1] and 0xFFFFFF, .35f); p.strokeWidth = .7f * dp
        c.drawRect(f1 + 3.5f * dp, f1 + 3.5f * dp, w - f1 - 3.5f * dp, h - f1 - 3.5f * dp, p)
        c.drawRect(f2 - 3.5f * dp, f2 - 3.5f * dp, w - f2 + 3.5f * dp, h - f2 + 3.5f * dp, p)

        // Geometric diamond-knot frieze running inside the border channel
        val midOff = (f1 + f2) / 2f
        val dR = 3.2f * dp
        val step = 13f * dp
        fun diamond(dx: Float, dy: Float, filled: Boolean) {
            val dpth = Path().apply {
                moveTo(dx, dy - dR); lineTo(dx + dR, dy); lineTo(dx, dy + dR); lineTo(dx - dR, dy); close()
            }
            p.style = if (filled) Paint.Style.FILL else Paint.Style.STROKE
            p.color = if (filled) pal[2] else pal[3]
            p.strokeWidth = .9f * dp
            c.drawPath(dpth, p)
        }
        var x = f2 + step * .5f; var idx = 0
        while (x < w - f2 - step * .3f) {
            diamond(x, midOff, idx % 2 == 0)
            diamond(x, h - midOff, idx % 2 == 0)
            x += step; idx++
        }
        var yy = f2 + step * .5f; idx = 0
        while (yy < h - f2 - step * .3f) {
            diamond(midOff, yy, idx % 2 == 1)
            diamond(w - midOff, yy, idx % 2 == 1)
            yy += step; idx++
        }

        // Corner 8-petal rosettes
        fun rosette(rx: Float, ry: Float, rad: Float) {
            p.style = Paint.Style.FILL; p.color = pal[0]; c.drawCircle(rx, ry, rad * 1.15f, p)
            p.style = Paint.Style.STROKE; p.color = pal[3]; p.strokeWidth = 1f * dp; c.drawCircle(rx, ry, rad, p)
            for (k in 0 until 8) {
                val ang = (k * PI / 4.0).toFloat()
                c.drawLine(rx, ry, rx + cos(ang) * rad, ry + sin(ang) * rad, p)
            }
            p.style = Paint.Style.FILL; p.color = pal[2]; c.drawCircle(rx, ry, rad * .32f, p)
        }
        val rr = 7.5f * dp
        rosette(midOff, midOff, rr); rosette(w - midOff, midOff, rr)
        rosette(midOff, h - midOff, rr); rosette(w - midOff, h - midOff, rr)

        // Centered typography + rubricated Renaissance medallion emblem
        p.style = Paint.Style.FILL
        val m = f2 + w * .07f; val col = (w - 2 * m).toInt()
        val siteP = paint(ctx, Kit.sans(ctx, 500), pal[2], .34f).apply { textSize = w * .028f }
        set(c, a.site.uppercase().ifBlank { "DORSO" }, siteP, m, f2 + h * .075f, col, 1, 1f)

        val titleP = paint(ctx, Kit.display(ctx), pal[1], .08f)
        titleP.textSize = fit(a.title.uppercase(), titleP, col, w * .076f, w * .044f, 5)
        val ty = set(c, a.title.uppercase(), titleP, m, h * .24f, col, 5, 1.25f)

        // Printer's medallion below the title
        val mx = w / 2f; val my = max(ty + h * .15f, h * .64f); val mr = min(w * .14f, h * .095f)
        p.style = Paint.Style.STROKE; p.color = pal[3]; p.strokeWidth = 1.4f * dp
        c.drawCircle(mx, my, mr, p)
        p.strokeWidth = .75f * dp; c.drawCircle(mx, my, mr * .84f, p)
        // Scalloped rays around the medallion
        for (k in 0 until 24) {
            val ang = (k * PI / 12.0).toFloat()
            p.color = withAlpha(pal[3] and 0xFFFFFF, if (k % 2 == 0) .85f else .4f)
            c.drawLine(mx + cos(ang) * mr, my + sin(ang) * mr, mx + cos(ang) * (mr + 6 * dp), my + sin(ang) * (mr + 6 * dp), p)
        }
        p.style = Paint.Style.FILL; p.color = pal[2]
        val initial = a.title.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "D"
        val initP = paint(ctx, Kit.display(ctx), pal[2]).apply { textSize = mr * 1.15f; textAlign = Paint.Align.CENTER }
        c.drawText(initial, mx, my + initP.textSize * .35f, initP)

        val by = author(a).ifBlank { "EDIZIONI DORSO" }
        val byP = paint(ctx, Kit.sans(ctx, 500), withAlpha(pal[1] and 0xFFFFFF, .75f), .28f).apply { textSize = w * .028f }
        set(c, by, byP, m, h - f2 - h * .085f, col, 1, 1f)
    }
}
