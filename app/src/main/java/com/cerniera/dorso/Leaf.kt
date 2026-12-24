package com.cerniera.dorso

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The turning leaf: one sheet of paper hinged at the spine, rolled over by the hand that holds it.
 *
 * In the leaf's own frame u runs from the spine (0) out to the fore-edge ([len]) and v along the spine
 * (0 to [breadth]); the leaf starts lying flat on the u > 0 side. The hand has taken the paper at
 * [grab] and holds it at [hand]. The paper rolls over a soft cylinder whose axis is square to the
 * hand's pull, so the fold runs at whatever angle the hand sets: take the bottom corner and lift it
 * across, and the fold runs diagonally, as with a real page. Paper on the near side of the fold lies
 * flat; on the cylinder it curls up; past it, it lies over on its back, showing the other side.
 * The cylinder is slim when the turn starts and ends and fullest mid-way, so the page lands flat.
 *
 * The paper can't stretch: the hand is kept no further from each end of the spine than the point it
 * holds was, so the spine never lifts. Each triangle of the mesh shows the front or the back
 * according to which way it faces; light falls off over the roll.
 */
internal class Leaf {
    var front: Bitmap? = null
    var back: Bitmap? = null
    var len = 1f; private set
    var breadth = 1f; private set

    val grabU get() = gu
    val grabV get() = gv
    private var gu = 0f; private var gv = 0f
    var handU = 0f; private set
    var handV = 0f; private set

    private val cols = 30
    private val rows = 22
    private val n = (cols + 1) * (rows + 1)
    /** The grid's points, then those added where the roll cuts across a cell (see [shape]). */
    private val most = n + 3000
    private var used = n
    private val pos = FloatArray(most * 2)      // on screen
    private val tex = FloatArray(most * 2)
    private val light = IntArray(most)
    private val sheen = IntArray(most)          // the highlight along the roll, added over the paper
    private val sp = Paint(Paint.ANTI_ALIAS_FLAG).apply { blendMode = android.graphics.BlendMode.SCREEN }
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    private val rimPath = android.graphics.Path()

    /** How fast the hand is moving, px a second: a page moved quickly bows more. */
    var speed = 0f
    /** How strongly the roll catches the light: more at night, when it is all that shows the sheet. */
    var gloss = .35f
    private val run = FloatArray(n)          // each grid point's distance past the roll's start
    private val pt = FloatArray(2)
    private val frontIdx = ShortArray(cols * rows * 6 + 9000)
    private val backIdx = ShortArray(cols * rows * 6 + 9000)
    // A cell being cut: its corners (u, v), and the piece of it in one band of the roll
    private val cell = FloatArray(8)
    private val pieceA = FloatArray(32); private val pieceB = FloatArray(32)
    private var frontCount = 0; private var backCount = 0
    private val fp = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val bp = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val shadow = Paint()

    /** The roll: where its axis is, which way it runs, how thick. For the shadow. */
    private var fu = 0f; private var fv = 0f; private var du = 1f; private var dv = 0f; private var radius = 0f

    fun size(len: Float, breadth: Float) {
        this.len = len; this.breadth = breadth
        for (j in 0..rows) for (i in 0..cols) {
            val k = j * (cols + 1) + i
            tex[k * 2] = len * i / cols; tex[k * 2 + 1] = breadth * j / rows
        }
    }

    fun shaders() {
        front?.let { fp.shader = BitmapShader(it, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
        back?.let { bp.shader = BitmapShader(it, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
    }

    fun take(u: Float, v: Float) { gu = u.coerceIn(1f, len); gv = v.coerceIn(0f, breadth); handU = gu; handV = gv }

    /** How far over the leaf is: 0 lying where it started, 1 lying on the other side. */
    val progress get() = ((gu - handU) / (2 * gu)).coerceIn(0f, 1f)

    /** Moves the hand to (u, v), keeping it where paper hinged at the spine can reach. */
    fun hold(u: Float, v: Float) {
        var x = u.coerceIn(-gu * 1.02f, gu); var y = v
        val rMax = maxRadius()
        repeat(3) {
            for (cv in floatArrayOf(0f, breadth)) {
                val reach = hypot(gu, gv - cv) - .5f
                val d = hypot(x, y - cv)
                if (d > reach) { x = x * reach / d; y = cv + (y - cv) * reach / d }
            }
        }
        handU = x; handV = y
        // Fullest mid-turn; a quick hand bows the paper further, as air catches it
        radius = rMax * sin(PI * progress).toFloat() * (1f + (speed / (3200f * dpScale)).coerceIn(0f, .55f))
    }

    private fun maxRadius() = min(len * .12f, 64f * dpScale)
    var dpScale = 1f

    /** Bends one point of the sheet, [s] past the roll's start, into vertex [k]: where it lands and how it is lit. */
    private fun bend(k: Int, u: Float, v: Float, s: Float, toScreen: (Float, Float, FloatArray) -> Unit) {
        val r = radius; val pi = PI.toFloat()
        var s2 = s; var a = 0f
        if (s > 0f) {
            if (r < .5f) { a = pi; s2 = -s }
            else if (s < pi * r) { a = s / r; s2 = r * sin(a) }
            else { a = pi; s2 = -(s - pi * r) }
        }
        toScreen(u + (s2 - s) * du, v + (s2 - s) * dv, pt)
        pos[k * 2] = pt[0]; pos[k * 2 + 1] = pt[1]
        // Light: full on the flat, falling off over the roll, a touch lower on the back
        // Matte paper: the face dims gently as it turns from the light, the back a little greyer
        val l = when {
            a <= 0f -> 1f
            a >= pi -> .95f
            a < pi / 2 -> .8f + .2f * cos(a)
            else -> .8f - .15f * cos(a)
        }
        val g = (l * 255).toInt().coerceIn(0, 255)
        light[k] = Color.rgb(g, g, g)
        // The sheen: where the roll turns its face to the light (a little past upright)
        val shine = if (a <= 0f || a >= pi) 0f else cos(a - 1.15f).coerceAtLeast(0f).let { it * it * it * it * it * it }
        val sa = (255 * gloss * shine * sin(PI * progress).toFloat()).toInt().coerceIn(0, 255)
        sheen[k] = Color.argb(sa, 255, 250, 238)
    }

    /** The part of polygon [src] ([count] points) past ([keepPast]) or before the line [at] along the roll, into [out]; returns its points. */
    private fun cut(src: FloatArray, count: Int, at: Float, keepPast: Boolean, out: FloatArray): Int {
        var m = 0
        for (i in 0 until count) {
            val o = (i + 1) % count
            val u0 = src[i * 2]; val v0 = src[i * 2 + 1]; val u1 = src[o * 2]; val v1 = src[o * 2 + 1]
            val d0 = ((u0 - fu) * du + (v0 - fv) * dv - at) * (if (keepPast) 1f else -1f)
            val d1 = ((u1 - fu) * du + (v1 - fv) * dv - at) * (if (keepPast) 1f else -1f)
            if (d0 >= 0f) { out[m * 2] = u0; out[m * 2 + 1] = v0; m++ }
            if ((d0 >= 0f) != (d1 >= 0f)) {
                val f = d0 / (d0 - d1)
                out[m * 2] = u0 + (u1 - u0) * f; out[m * 2 + 1] = v0 + (v1 - v0) * f; m++
            }
        }
        return m
    }

    /**
     * Bends the mesh for the hand where it is. [toScreen] places a leaf point on the screen.
     *
     * Where the roll crosses a cell of the mesh, the cell is cut along the roll's own lines (where it
     * leaves the page, where it stands upright, where it comes down), so the fold is one clean edge
     * however tight it is. Whole cells used to go to one face or the other, which left a saw-tooth
     * along the fold: hidden on a page, whose two sides are the same paper, plain to see on a cover
     * with its green endpaper (24 Dec 2026).
     */
    fun shape(toScreen: (Float, Float, FloatArray) -> Unit) {
        val pu = gu - handU; val pv = gv - handV
        val dist = hypot(pu, pv)
        val r = radius; val pi = PI.toFloat()
        if (dist < .5f) {
            du = 1f; dv = 0f; fu = len * 4; fv = 0f
        } else {
            du = pu / dist; dv = pv / dist
            // Where the roll's axis must sit for the grabbed point to land under the hand
            val s0 = (dist + pi * r) / 2
            fu = gu - du * s0; fv = gv - dv * s0
        }
        for (k in 0 until n) {
            val u = tex[k * 2]; val v = tex[k * 2 + 1]
            run[k] = (u - fu) * du + (v - fv) * dv
            bend(k, u, v, run[k], toScreen)
        }
        used = n
        frontCount = 0; backCount = 0
        val tight = r < .5f
        val up = if (tight) 0f else pi * r / 2; val down = if (tight) 0f else pi * r
        for (j in 0 until rows) for (i in 0 until cols) {
            val k = j * (cols + 1) + i
            val a = run[k]; val b = run[k + 1]; val d = run[k + cols + 1]; val e = run[k + cols + 2]
            val lo = min(min(a, b), min(d, e)); val hi = maxOf(maxOf(a, b), maxOf(d, e))
            val crosses = (lo < 0f && hi > 0f) || (lo < up && hi > up) || (lo < down && hi > down)
            if (!crosses || used > most - 40 || frontCount > frontIdx.size - 120 || backCount > backIdx.size - 120) {
                val front = (lo + hi) / 2 < up
                val to = if (front) frontIdx else backIdx
                var at = if (front) frontCount else backCount
                to[at++] = k.toShort(); to[at++] = (k + 1).toShort(); to[at++] = (k + cols + 1).toShort()
                to[at++] = (k + 1).toShort(); to[at++] = (k + cols + 2).toShort(); to[at++] = (k + cols + 1).toShort()
                if (front) frontCount = at else backCount = at
                continue
            }
            // The cell's corners in order round it, then its piece in each band of the roll
            for (c in 0..3) {
                val p = CORNERS[c]
                val g = k + (p and 1) + (p shr 1) * (cols + 1)
                cell[c * 2] = tex[g * 2]; cell[c * 2 + 1] = tex[g * 2 + 1]
            }
            for (band in 0..3) {
                val from = when (band) { 0 -> -FAR; 1 -> 0f; 2 -> up; else -> down }
                val until = when (band) { 0 -> 0f; 1 -> up; 2 -> down; else -> FAR }
                if (until <= from || until <= lo || from >= hi) continue
                var m = cut(cell, 4, from, true, pieceA)
                m = cut(pieceA, m, until, false, pieceB)
                if (m < 3) continue
                val first = used
                for (q in 0 until m) {
                    val u = pieceB[q * 2]; val v = pieceB[q * 2 + 1]
                    tex[used * 2] = u; tex[used * 2 + 1] = v
                    bend(used, u, v, ((u - fu) * du + (v - fv) * dv).coerceIn(from, until), toScreen)
                    used++
                }
                val front = band < 2
                val to = if (front) frontIdx else backIdx
                var at = if (front) frontCount else backCount
                for (q in 1 until m - 1) { to[at++] = first.toShort(); to[at++] = (first + q).toShort(); to[at++] = (first + q + 1).toShort() }
                if (front) frontCount = at else backCount = at
            }
        }
    }

    /** The shadow the roll casts on the page beneath, just past it. */
    fun drawShadow(c: Canvas, toScreen: (Float, Float, FloatArray) -> Unit, strength: Float, w: Int, h: Int) {
        val lift = sin(PI * progress).toFloat()
        if (lift < .01f || (du == 1f && dv == 0f && fu > len * 2)) return
        val reach = (10f + 40f * lift) * dpScale
        toScreen(fu + du * (radius - 2f), fv + dv * (radius - 2f), pt); val x0 = pt[0]; val y0 = pt[1]
        toScreen(fu + du * radius, fv + dv * radius, pt); val x1 = pt[0]; val y1 = pt[1]
        toScreen(fu + du * (radius + reach), fv + dv * (radius + reach), pt); val x2 = pt[0]; val y2 = pt[1]
        val total = hypot(x2 - x0, y2 - y0).coerceAtLeast(1f)
        val dark = Color.argb((255 * strength * lift).toInt().coerceIn(0, 255), 0, 0, 0)
        shadow.shader = LinearGradient(x0, y0, x2, y2, intArrayOf(Color.TRANSPARENT, dark, Color.TRANSPARENT),
            floatArrayOf(0f, (hypot(x1 - x0, y1 - y0) / total).coerceIn(0f, .5f), 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), shadow)
    }

    fun draw(c: Canvas) {
        drawPaper(c)
        // The sheen over both faces, then the edge of the sheet, lit
        if (frontCount > 0) c.drawVertices(Canvas.VertexMode.TRIANGLES, used * 2, pos, 0, null, 0, sheen, 0, frontIdx, 0, frontCount, sp)
        if (backCount > 0) c.drawVertices(Canvas.VertexMode.TRIANGLES, used * 2, pos, 0, null, 0, sheen, 0, backIdx, 0, backCount, sp)
    }

    /**
     * The sheet's free edges (head, fore-edge and tail, not the spine), drawn as a fine line: light
     * at night, a little darker by day, so the sheet reads as a sheet against the page beneath.
     */
    fun drawEdge(c: Canvas, colour: Int, width: Float) {
        if (progress < .005f) return
        rimPath.reset()
        rimPath.moveTo(pos[0], pos[1])
        for (i in 1..cols) rimPath.lineTo(pos[i * 2], pos[i * 2 + 1])
        for (j in 1..rows) { val k = j * (cols + 1) + cols; rimPath.lineTo(pos[k * 2], pos[k * 2 + 1]) }
        for (i in cols - 1 downTo 0) { val k = rows * (cols + 1) + i; rimPath.lineTo(pos[k * 2], pos[k * 2 + 1]) }
        rim.color = colour; rim.strokeWidth = width
        c.drawPath(rimPath, rim)
    }

    private fun drawPaper(c: Canvas) {
        if (frontCount > 0) c.drawVertices(Canvas.VertexMode.TRIANGLES, used * 2, pos, 0, tex, 0, light, 0, frontIdx, 0, frontCount, fp)
        if (backCount > 0) c.drawVertices(Canvas.VertexMode.TRIANGLES, used * 2, pos, 0, tex, 0, light, 0, backIdx, 0, backCount, bp)
    }

    private companion object {
        /** Farther along the roll than any point of a sheet. */
        const val FAR = 1e6f
        /** A cell's corners in order round it: bit 0 across, bit 1 down. */
        val CORNERS = intArrayOf(0, 1, 3, 2)
    }

}
