package com.cerniera.dorso

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import com.cerniera.kit.ChoiceList
import com.cerniera.kit.Kit
import com.cerniera.kit.Sheet
import com.cerniera.kit.Swatch
import com.cerniera.kit.pressable
import com.cerniera.kit.px
import com.cerniera.kit.rounded
import com.cerniera.kit.text
import com.cerniera.kit.withAlpha

/**
 * The reading options, shared by the shelf and the book's Settings sheet so both say the same thing
 * in the same order (29 Nov 2026, Mechack: how to reach the page settings must be clear from the
 * shelf, and settings follow the family's order).
 *
 * Kit order: App (type size, tap to turn), then Look (paper, sound of the pages), then Notes (how to read).
 * All kept in prefs `dorso`: `type`, `tapTurns`, `paper`, `sound`. The book reads them as it opens.
 */
object Options {
    fun prefs(c: Context) = c.getSharedPreferences("dorso", Context.MODE_PRIVATE)

    fun typeStep(c: Context) = prefs(c).getInt("type", 2).coerceIn(0, ReaderView.SIZES.size - 1)
    fun setTypeStep(c: Context, v: Int) = prefs(c).edit().putInt("type", v.coerceIn(0, ReaderView.SIZES.size - 1)).apply()
    fun typeLabel(step: Int) = "Size ${step + 1} of ${ReaderView.SIZES.size}"

    fun tapTurns(c: Context) = prefs(c).getBoolean("tapTurns", false)
    fun setTapTurns(c: Context, on: Boolean) = prefs(c).edit().putBoolean("tapTurns", on).apply()

    fun sound(c: Context) = prefs(c).getBoolean("sound", true)
    fun setSound(c: Context, on: Boolean) = prefs(c).edit().putBoolean("sound", on).apply()

    const val TAP_TURN_NOTE = "Tap a page's outer edge to turn it, as well as by hand"
    const val SOUND_NOTE = "Real page recordings; silent when the phone is"
    const val GUIDE_NOTE = "Turning, the ribbon, selecting, marking, links in the margin, folding a corner"

    /** The paper the book is printed on: night, sepia, white, or the phone's light. */
    fun paper(a: Activity, chosen: (Stock.Tone) -> Unit) {
        val tones = Stock.Tone.values()
        val phoneDark = (a.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) != Configuration.UI_MODE_NIGHT_NO
        Sheet.show(a, "Paper") { sh ->
            sh.body.addView(ChoiceList(a, tones.map { t ->
                Triple(t.title, t.detail, { c: Canvas, r: RectF -> samplePage(a, c, r, Stock.sample(t, phoneDark)) })
            }, tones.indexOf(Stock.tone)) { i ->
                Stock.save(a, tones[i])
                chosen(tones[i])
                sh.body.postDelayed({ sh.dismiss() }, 320)
            })
        }
    }

    /** A swatch: a scrap of the page in that stock, a few lines of type and a capital. */
    private fun samplePage(a: Activity, c: Canvas, r: RectF, colours: IntArray) {
        c.drawColor(colours[0])
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colours[1]; typeface = Kit.display(a); textSize = r.height() * .52f
        }
        c.drawText("Aa", r.left + r.width() * .14f, r.top + r.height() * .62f, p)
        p.strokeWidth = a.px(1.5f).toFloat(); p.color = withAlpha(colours[1] and 0xFFFFFF, .42f)
        val x0 = r.left + r.width() * .58f; val x1 = r.right - r.width() * .1f
        for (k in 0..3) {
            val y = r.top + r.height() * (.3f + k * .14f)
            c.drawLine(x0, y, if (k == 3) x0 + (x1 - x0) * .55f else x1, y, p)
        }
    }

    /** A − and + pair for the type size, as on the trim. */
    fun stepper(a: Activity, onStep: (Int) -> Unit): View = LinearLayout(a).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = rounded(Kit.RAISED, a.px(18).toFloat(), Kit.HAIRLINE, a.px(1))
        for ((label, d) in listOf("A−" to -1, "A+" to 1)) addView(a.text(label, 15f, Kit.INK, 500).apply {
            setPadding(a.px(14), a.px(7), a.px(14), a.px(7))
            contentDescription = if (d < 0) "Smaller type" else "Larger type"
            pressable()
            setOnClickListener { onStep(d) }
        })
    }

    /**
     * The shelf's pointer to the page settings: the ribbon drawn on a scrap of page, and how it works.
     * A tap opens How to read.
     */
    fun ribbonCard(a: Activity): View = LinearLayout(a).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(a.px(10), a.px(10), a.px(14), a.px(10))
        background = rounded(Kit.SURFACE, a.px(20).toFloat(), Kit.HAIRLINE, a.px(1))
        val dp = a.resources.displayMetrics.density
        addView(Swatch(a) { c, r -> Guide.drawRibbon(c, r, dp) }, LinearLayout.LayoutParams(a.px(104), a.px(78)))
        val words = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(a.px(16), 0, 0, 0) }
        words.addView(a.text("In a book, pull the ribbon", 16.5f, Kit.INK, 500))
        words.addView(a.text("It hangs from the head of the spine. Pull it down, or tap it, for type size, paper, marks and settings. The same settings are below, under Reading and The page.", 13.5f, Kit.MUTED).apply {
            setLineSpacing(0f, 1.25f)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = a.px(3) })
        words.addView(a.text("How to read", 13.5f, Kit.CHAMPAGNE, 500), LinearLayout.LayoutParams(-2, -2).apply { topMargin = a.px(8) })
        addView(words, LinearLayout.LayoutParams(0, -2, 1f))
        contentDescription = "How to reach the page settings: pull the ribbon. Opens How to read."
        pressable()
        setOnClickListener { Guide.show(a) }
    }
}
