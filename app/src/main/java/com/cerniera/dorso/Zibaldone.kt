package com.cerniera.dorso

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import com.cerniera.kit.Kit
import com.cerniera.kit.blend
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Zibaldone (17 Dec 2026): the commonplace book on the shelf.
 *
 * Mechack: "your highlights and underlines are stored inside each article, and removing an article
 * deletes them. Zibaldone gathers every marked passage into one commonplace book on the shelf. You
 * can open each passage at its line in the article, share it with its source, and keep it after the
 * article is gone."
 *
 * Named for Leopardi's Zibaldone di pensieri, the notebook he filled with what he read and thought.
 *
 * - Every highlight and underline is copied in here as a passage: its words, the read it came from
 *   (title, site, author, link), where it lies in the read, and whether it was highlighted,
 *   underlined or both. A highlight and a pencil line over the same words are one passage, as they
 *   read on the page. Mark or rub out in the read and the book follows.
 * - Removing a read keeps its passages: they stay in the book, marked "off the shelf", until you
 *   remove them yourself. Share the same link to Dorso again and they go back onto its pages.
 * - The book is read like any other: the same paper, the same turns. Each read is a section headed
 *   by its title and source; each passage an entry numbered in the margin, carrying its own marks.
 *   Tap a passage to open it at its line, share it with its source, copy it, or take it out.
 *
 * Kept as one JSON file in the app's own files, beside the reads. Nothing leaves the phone.
 */
object Zibaldone {
    const val ID = "zibaldone"
    const val TITLE = "Zibaldone"

    /** Bits of [Passage.kinds]. */
    const val HL = 1
    const val UL = 2
    fun bit(kind: Int) = if (kind == Note.HIGHLIGHT) HL else UL

    /**
     * A marked passage. [start] and [end] are characters in the read's text as the reader sets it
     * (title and byline included), as [Note]'s are. [text] is the passage as printed in the article
     * (a drop cap's letter put back, its small capitals in their own case); [raw] is exactly the
     * reader's characters, to find it again in the read. [where] is how far into the read it lies.
     */
    data class Passage(
        val id: String, val read: String, val url: String, val title: String, val site: String, val byline: String,
        val start: Int, val end: Int, val kinds: Int, val text: String, val raw: String,
        val at: Long, val where: Float, val gone: Boolean = false, val goneAt: Long = 0L,
    )

    /**
     * The reader's text for a read, and how to quote from it as the article printed it. The opening
     * paragraph's first letter is drawn as a drop cap (not in the text) and the rest of its first
     * words set in small capitals (upper-cased in the text): [quote] puts both back.
     */
    class Setting(val plain: String, private val capAt: Int = -1, private val capLetter: String = "", private val capLead: String = "") {
        fun quote(s: Int, e: Int): String {
            val a = s.coerceIn(0, plain.length); val b = e.coerceIn(a, plain.length)
            val leadEnd = capAt + capLead.length
            if (capAt < 0 || b <= capAt || a >= leadEnd) return plain.substring(a, b)
            val sb = StringBuilder()
            if (a <= capAt) sb.append(plain, a, capAt).append(capLetter)
            val from = max(a, capAt); val upTo = min(b, leadEnd)
            if (upTo > from) sb.append(capLead, from - capAt, upTo - capAt)
            if (b > leadEnd) sb.append(plain, leadEnd, b)
            return sb.toString()
        }
    }

    // ---- Gathering (pure, tested in ZibaldoneTest)

    /**
     * The passages a read's marks make: marks that overlap or touch read as one passage, whatever
     * their kinds. A passage that was already in the book keeps its id and the day it was first
     * marked, so the book's order and numbering don't move when a mark is widened.
     */
    fun gather(a: Article, setting: Setting, old: List<Passage>, now: Long): List<Passage> {
        val notes = a.notes.filter { it.end > it.start }.sortedBy { it.start }
        val ranges = ArrayList<IntArray>()      // start, end, kinds
        for (n in notes) {
            val last = ranges.lastOrNull()
            if (last != null && n.start <= last[1]) { last[1] = max(last[1], n.end); last[2] = last[2] or bit(n.kind) }
            else ranges += intArrayOf(n.start, n.end, bit(n.kind))
        }
        val len = setting.plain.length.coerceAtLeast(1)
        return ranges.mapNotNull { r ->
            val raw = setting.plain.substring(r[0].coerceIn(0, setting.plain.length), r[1].coerceIn(0, setting.plain.length))
            val text = tidy(setting.quote(r[0], r[1]))
            if (text.isBlank()) return@mapNotNull null
            val was = old.filter { it.start < r[1] && it.end > r[0] }
            Passage(
                id = was.minByOrNull { it.at }?.id ?: "${a.id}-${r[0]}-$now",
                read = a.id, url = a.url, title = a.title, site = a.site, byline = a.byline,
                start = r[0], end = r[1], kinds = r[2], text = text, raw = raw,
                at = was.minOfOrNull { it.at } ?: now, where = r[0].toFloat() / len,
            )
        }
    }

    /** A passage's words as an entry: paragraph breaks kept, the spaces inside them as one. */
    fun tidy(s: String) = s.split('\n').map { it.trim().replace(Regex("\\s+"), " ") }.filter { it.isNotEmpty() }.joinToString("\n")

    /**
     * Kept passages put back onto a read shared again: each found by its exact characters (else by
     * its words, spaces aside) in the new text. Returns the notes to add and the passages, now on
     * the shelf again at their new places; passages not found stay kept as they were.
     */
    fun reattach(a: Article, setting: Setting, kept: List<Passage>): Pair<List<Note>, List<Passage>> {
        val notes = ArrayList<Note>(); val back = ArrayList<Passage>()
        val len = setting.plain.length.coerceAtLeast(1)
        for (p in kept) {
            val r = find(setting.plain, p.raw) ?: continue
            if (p.kinds and HL != 0) notes += Note(r.first, r.last + 1, Note.HIGHLIGHT)
            if (p.kinds and UL != 0) notes += Note(r.first, r.last + 1, Note.UNDERLINE)
            back += p.copy(read = a.id, title = a.title, site = a.site, byline = a.byline, start = r.first, end = r.last + 1,
                where = r.first.toFloat() / len, gone = false, goneAt = 0L)
        }
        return notes to back
    }

    /** Where [raw] lies in [plain]: exactly, or with any run of spaces and line breaks matching any other. */
    fun find(plain: String, raw: String): IntRange? {
        val t = raw.trim()
        if (t.isEmpty()) return null
        val i = plain.indexOf(t)
        if (i >= 0) return i until i + t.length
        val words = t.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val m = Regex(words.joinToString("\\s+") { Regex.escape(it) }).find(plain) ?: return null
        return m.range
    }

    /** The book's order: reads in the order you first marked them, passages as they lie in each. */
    fun ordered(all: List<Passage>): List<List<Passage>> =
        all.groupBy { if (it.gone) "gone:" + it.url + ":" + it.goneAt else it.read }.values
            .map { g -> g.sortedBy { it.start } }
            .sortedBy { g -> g.minOf { it.at } }

    /** Where a passage came from: the site, then the byline's names, each once (a byline often repeats the site). */
    fun source(p: Passage): List<String> {
        val seen = HashSet<String>(); val out = ArrayList<String>()
        for (part in listOf(p.site) + p.byline.split("·", "|", " - ")) {
            val t = part.trim()
            if (t.isNotEmpty() && seen.add(t.lowercase())) out += t
        }
        return out
    }

    /** What sharing a passage sends: its words, then where they came from. */
    fun shared(p: Passage): String {
        val from = (listOf(p.title) + source(p).filter { it != "Dorso" }).joinToString(", ")
        val link = p.url.takeIf { it.startsWith("http") }
        return "“" + p.text.replace("\n", "\n\n") + "”\n\n— " + from + (link?.let { "\n$it" } ?: "")
    }

    // ---- The book's file

    private fun file(c: Context) = File(c.filesDir, "zibaldone.json")

    /** When the book last changed, so an open copy knows to be set again. */
    fun stamp(c: Context) = file(c).lastModified()

    @Synchronized fun all(c: Context): List<Passage> = runCatching {
        val arr = JSONArray(file(c).readText())
        (0 until arr.length()).map { i ->
            arr.getJSONObject(i).let { o ->
                Passage(o.getString("id"), o.getString("read"), o.optString("url"), o.optString("title"), o.optString("site"), o.optString("byline"),
                    o.getInt("s"), o.getInt("e"), o.getInt("k"), o.getString("t"), o.optString("r", o.getString("t")),
                    o.getLong("at"), o.optDouble("w", 0.0).toFloat(), o.optBoolean("gone"), o.optLong("goneAt"))
            }
        }
    }.getOrDefault(emptyList())

    @Synchronized private fun save(c: Context, ps: List<Passage>) {
        val arr = JSONArray()
        for (p in ps) arr.put(JSONObject().put("id", p.id).put("read", p.read).put("url", p.url).put("title", p.title).put("site", p.site)
            .put("byline", p.byline).put("s", p.start).put("e", p.end).put("k", p.kinds).put("t", p.text).put("r", p.raw)
            .put("at", p.at).put("w", p.where.toDouble()).put("gone", p.gone).put("goneAt", p.goneAt))
        val tmp = File(c.filesDir, "zibaldone.json.tmp")
        tmp.writeText(arr.toString()); tmp.renameTo(file(c))
    }

    /** Copies a read's marks into the book as they stand now (after any mark or rub-out). */
    @Synchronized fun sync(c: Context, a: Article) {
        if (a.id == ID) return
        val all = all(c)
        val mine = all.filter { it.read == a.id && !it.gone }
        val fresh = gather(a, ReaderView.settingOf(c, a), mine, System.currentTimeMillis())
        if (fresh == mine) return
        save(c, all.filterNot { it.read == a.id && !it.gone } + fresh)
    }

    /** A read leaving the shelf: its passages stay in the book, kept. Returns how many. */
    @Synchronized fun keep(c: Context, a: Article): Int {
        sync(c, a)
        val now = System.currentTimeMillis()
        val all = all(c)
        val n = all.count { it.read == a.id && !it.gone }
        if (n > 0) save(c, all.map { if (it.read == a.id && !it.gone) it.copy(gone = true, goneAt = now) else it })
        return n
    }

    /** A read shared again: its kept passages go back onto its pages. Returns how many came back. */
    @Synchronized fun welcomeBack(c: Context, a: Article): Int {
        val all = all(c)
        val kept = all.filter { it.gone && it.url == a.url && a.url.isNotEmpty() }
        if (kept.isEmpty()) return 0
        val (notes, back) = reattach(a, ReaderView.settingOf(c, a), kept)
        if (back.isEmpty()) return 0
        a.notes += notes; a.notes.sortBy { it.start }
        Store.put(c, a)
        val ids = back.map { it.id }.toSet()
        save(c, all.filterNot { it.id in ids } + back)
        sync(c, a)        // passages that now touch read as one
        return back.size
    }

    /** Takes a kept passage out of the book for good. */
    @Synchronized fun forget(c: Context, id: String) { save(c, all(c).filterNot { it.id == id }) }

    /** Rubs a passage out of its read (it leaves the book with it), as the read's own Remove does. */
    fun rubOut(c: Context, p: Passage) {
        val a = Store.get(c, p.read) ?: run { forget(c, p.id); return }
        a.notes.removeAll { it.start < p.end && it.end > p.start }
        Store.put(c, a)
        sync(c, a)
    }

    /** Once: the marks made before Zibaldone, copied in. */
    fun gatherOnce(c: Context) {
        val prefs = c.getSharedPreferences("dorso", Context.MODE_PRIVATE)
        if (prefs.getInt("zibaldoneV", 0) >= 1) return
        for (a in Store.all(c)) if (a.notes.isNotEmpty()) runCatching { sync(c, a) }
        prefs.edit().putInt("zibaldoneV", 1).apply()
    }

    /** The line under the book's name on the shelf. */
    fun summary(c: Context): String {
        val all = all(c)
        if (all.isEmpty()) return "Commonplace book · every passage you mark gathers here"
        val reads = ordered(all).size
        return "Commonplace book · ${all.size} passage${if (all.size == 1) "" else "s"} from $reads read${if (reads == 1) "" else "s"}"
    }

    // ---- The book itself

    /** The book as the reader sets it, and its passages in the order of its entries. */
    class Book(val article: Article, val passages: List<Passage>, val sections: List<List<Passage>>)

    fun book(c: Context): Book {
        val sections = ordered(all(c))
        val passages = sections.flatten()
        val blocks = ArrayList<Block>()
        if (sections.isEmpty()) {
            blocks += Block(Block.QUOTE, "Nothing gathered yet.")
            blocks += Block(Block.QUOTE, "Press and hold a word in any read, draw on to take the passage, then highlight or underline it. It is copied in here with where it came from, and it stays here even after the read has left the shelf.")
        }
        for (g in sections) {
            val p = g.first()
            blocks += Block(Block.HEAD, p.title)
            blocks += Block(Block.SOURCE, (source(p) + listOfNotNull(if (p.gone) "off the shelf" else null)).joinToString("  ·  ").ifEmpty { " " })
            for (q in g) blocks += Block(Block.ENTRY, q.text, marks = q.kinds)
        }
        val reads = sections.size
        val by = if (passages.isEmpty()) "" else "${passages.size} passage${if (passages.size == 1) "" else "s"} from $reads read${if (reads == 1) "" else "s"}"
        val p = c.getSharedPreferences("dorso", Context.MODE_PRIVATE)
        val a = Article(ID, "dorso://zibaldone", TITLE, by, "Commonplace book", blocks, 0L,
            offset = p.getInt("zibOffset", 0), progress = p.getFloat("zibProgress", 0f), cover = p.getInt("zibCover", JACKET))
        return Book(a, passages, sections)
    }

    /** The commonplace book's own boards: marbled, as such books were bound. */
    const val JACKET = 4

    fun remember(c: Context, a: Article) {
        c.getSharedPreferences("dorso", Context.MODE_PRIVATE).edit()
            .putInt("zibOffset", a.offset).putFloat("zibProgress", a.progress).putInt("zibCover", a.cover).apply()
    }

    fun share(c: Context, p: Passage) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, shared(p)).putExtra(Intent.EXTRA_SUBJECT, p.title)
        c.startActivity(Intent.createChooser(send, "Share the passage"))
    }

    /**
     * The book on the shelf's row: a small quarter-bound notebook standing upright, marbled boards
     * combed in the paper's colours, a leather spine in champagne with two gilt bands, the fore-edge
     * of its pages showing. Drawn, not an icon; seated at the row's end where a read shows nothing.
     */
    class Spine(c: Context) : View(c) {
        private val dp = c.resources.displayMetrics.density
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        override fun onMeasure(w: Int, h: Int) = setMeasuredDimension((30 * dp).toInt(), (40 * dp).toInt())
        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            val r = RectF(2 * dp, 2 * dp, w - 4 * dp, h - 2 * dp)
            // A soft shadow where it stands
            p.style = Paint.Style.FILL; p.color = 0x33000000
            c.drawRoundRect(RectF(r.left + 2 * dp, r.top + 2 * dp, r.right + 2 * dp, r.bottom + 1.5f * dp), 2 * dp, 2 * dp, p)
            // The fore-edge: the pages' block, a hair proud of the boards
            p.color = blend(0xFFF3EAD7.toInt(), Kit.INK, .08f)
            c.drawRect(r.right - 2 * dp, r.top + 1.5f * dp, r.right + 1.2f * dp, r.bottom - 1.5f * dp, p)
            // The marbled board: combed waves in two tones over the ground
            c.save(); c.clipRect(r)
            val board = if (Kit.dark) 0xFF263430.toInt() else 0xFF3E4A5C.toInt()
            p.color = board; c.drawRect(r, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = 1.1f * dp
            val tones = intArrayOf(Kit.CHAMPAGNE, 0xFFB5473A.toInt(), 0xFFEFE6D2.toInt())
            var y = r.top - 2 * dp; var k = 0
            while (y < r.bottom + 4 * dp) {
                p.color = (tones[k % 3] and 0xFFFFFF) or (if (k % 3 == 2) 0x66000000 else 0x99000000.toInt())
                path.reset(); path.moveTo(r.left, y)
                var x = r.left
                while (x <= r.right) { x += 1.5f * dp; path.lineTo(x, y + sin((x - r.left) / (3.2f * dp) + k * 1.7f) * 1.6f * dp) }
                c.drawPath(path, p)
                y += 2.6f * dp; k++
            }
            c.restore()
            // The leather spine, in champagne, rounded on the light
            p.style = Paint.Style.FILL
            val sw = 7.5f * dp
            p.shader = LinearGradient(r.left, 0f, r.left + sw, 0f,
                intArrayOf(blend(Kit.CHAMPAGNE, 0xFF000000.toInt(), .35f), Kit.CHAMPAGNE, blend(Kit.CHAMPAGNE, 0xFF000000.toInt(), .25f)), null, Shader.TileMode.CLAMP)
            c.drawRoundRect(RectF(r.left, r.top, r.left + sw, r.bottom), 1.6f * dp, 1.6f * dp, p)
            p.shader = null
            // Two gilt bands across the spine, and the hairline where leather meets board
            p.color = blend(Kit.CHAMPAGNE, 0xFFFFFFFF.toInt(), .45f)
            for (fy in floatArrayOf(.2f, .8f)) c.drawRect(r.left, r.top + r.height() * fy - .6f * dp, r.left + sw, r.top + r.height() * fy + .6f * dp, p)
            p.color = 0x55000000; c.drawRect(r.left + sw, r.top, r.left + sw + .7f * dp, r.bottom, p)
        }
    }
}
