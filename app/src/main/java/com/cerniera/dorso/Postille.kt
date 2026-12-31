package com.cerniera.dorso

import java.net.URL
import kotlin.math.max
import kotlin.math.min
import org.jsoup.nodes.Element

/**
 * A link in a [Block]: the characters of its text it was laid over ([start] to [end]), and where it goes.
 */
data class Link(val start: Int, val end: Int, val url: String)

/**
 * Postille (31 Dec 2026): an article's links, as numbered notes in the outer margin.
 *
 * Mechack: "an article's links come back as faint numbered notes in the outer margin; tap one to see
 * where it goes, then shelve it in Dorso, open it or copy it; today every link's address is dropped
 * when an article is saved."
 *
 * The text is set exactly as it was: a link adds no character, no colour and no underline to the
 * page, so every place, mark and passage kept by character stays true. Only its number stands in the
 * margin, level with the line the link starts on, as a scholar's note does.
 *
 * Here: reading the links out of the page as it is saved, tidying their addresses, and spacing the
 * numbers down the margin. All pure, tested in PostilleTest. [ReaderView] draws them.
 */
object Postille {
    // Two code points that never appear in text, set round each link to find it again in the block's words
    private const val OPEN = '\uFDD0'
    private const val SHUT = '\uFDD1'

    /**
     * The links in [e], a block whose text is saved as [shown]. The block is read again with a mark at
     * each end of every link, so a link's place is known exactly, spaces and nested emphasis included;
     * should the two readings differ, each link is found by its words instead, in order.
     */
    fun links(e: Element, page: String, shown: String): List<Link> {
        if (e.select("a[href]").isEmpty()) return emptyList()
        val copy = e.clone()
        val urls = ArrayList<String?>(); val words = ArrayList<String>()
        for (a in copy.select("a[href]")) {
            urls += clean(a.attr("href"), page); words += squeeze(a.text())
            a.prependText(OPEN.toString()); a.appendText(SHUT.toString())
        }
        val out = StringBuilder(); val spans = ArrayList<IntArray>(); val open = ArrayDeque<Int>()
        for (ch in copy.text()) when {
            ch == OPEN -> { spans += intArrayOf(out.length, out.length); open.addLast(spans.lastIndex) }
            ch == SHUT -> open.removeLastOrNull()?.let { spans[it][1] = out.length }
            isSpace(ch) -> if (out.isNotEmpty() && out.last() != ' ') out.append(' ')
            else -> out.append(ch)
        }
        val exact = out.toString().trim() == shown && spans.size == urls.size
        val found = ArrayList<Link>(); var from = 0
        for (i in urls.indices) {
            val url = urls[i]
            var s: Int; var en: Int
            if (exact) { s = spans[i][0]; en = min(spans[i][1], shown.length) }
            else {
                if (words[i].isEmpty()) continue
                s = shown.indexOf(words[i], from); if (s < 0) continue
                en = s + words[i].length; from = en
            }
            while (s < en && shown[s].isWhitespace()) s++
            while (en > s && shown[en - 1].isWhitespace()) en--
            // A picture's link, or one the page hid its words from: nothing on the page to number
            if (url == null || en <= s || (s until en).none { shown[it].isLetterOrDigit() }) continue
            // One link cut in two by emphasis reads as one
            val last = found.lastOrNull()
            if (last != null && last.url == url && shown.substring(min(last.end, s), s).isBlank()) found[found.lastIndex] = last.copy(end = en)
            else found += Link(s, en, url)
        }
        return found
    }

    private fun isSpace(c: Char) = c == ' ' || c in '\t'..'\r'
    private fun squeeze(s: String) = s.replace(Regex("\\s+"), " ").trim()

    /**
     * Where a link goes, whole and tidy: made absolute against the [page] it stood on, the trackers
     * taken off it. Null for what isn't a reference: a jump within the page, a script, a mail address,
     * and the page's own furniture (share, sign in, tags).
     */
    fun clean(href: String, page: String): String? {
        val raw = href.trim().replace(" ", "%20")
        if (raw.isEmpty() || raw.startsWith("#")) return null
        val u = runCatching { URL(URL(page), raw) }.getOrNull() ?: return null
        if (u.protocol.lowercase() !in setOf("http", "https") || u.host.isNullOrBlank()) return null
        val query = u.query?.split('&')?.filterNot { tracker(it) }?.joinToString("&").orEmpty()
        val out = buildString {
            append(u.protocol.lowercase()).append("://").append(u.authority).append(u.path.ifEmpty { "/" })
            if (query.isNotEmpty()) append('?').append(query)
            if (!u.ref.isNullOrEmpty()) append('#').append(u.ref)
        }
        if (key(out) == key(page) || furniture(u) || tag(u, page)) return null
        return out
    }

    private val TRACKERS = setOf("fbclid", "gclid", "mc_cid", "mc_eid", "igshid", "cmpid", "ref_src")
    private fun tracker(part: String): Boolean {
        val name = part.substringBefore('=').lowercase()
        // Medium stamps every link with where on its page it was clicked: source=post_page-----…
        return name.startsWith("utm_") || name in TRACKERS || (name == "source" && "---" in part)
    }

    /** A site's own subject page, linked by its software wherever the subject's name comes up. */
    private fun tag(u: URL, page: String) = Regex("^/(tags?|topics?)/").containsMatchIn(u.path.lowercase()) &&
        runCatching { URL(page).host.removePrefix("www.") }.getOrNull() == u.host.removePrefix("www.")

    private fun furniture(u: URL): Boolean {
        val h = u.host.lowercase().removePrefix("www."); val p = u.path.lowercase()
        return when {
            h == "medium.com" || h.endsWith(".medium.com") -> p.startsWith("/m/") || p.startsWith("/tag/") || p.startsWith("/plans")
            h == "twitter.com" || h == "x.com" -> p.startsWith("/intent") || p.startsWith("/share")
            h == "facebook.com" -> p.startsWith("/sharer") || p.startsWith("/dialog")
            h == "linkedin.com" -> p.startsWith("/share")
            h == "reddit.com" -> p.startsWith("/submit")
            h == "pinterest.com" -> p.startsWith("/pin/create")
            h == "wa.me" || h == "api.whatsapp.com" || h == "t.me" && p.startsWith("/share") -> true
            else -> false
        }
    }

    /** One key per address, whichever way it was written: no scheme, www, trackers, fragment or last slash. */
    fun key(url: String): String {
        val u = runCatching { URL(url) }.getOrNull() ?: return url
        val q = u.query?.split('&')?.filterNot { tracker(it) }?.joinToString("&").orEmpty()
        return u.host.lowercase().removePrefix("www.").removePrefix("m.") + u.path.trimEnd('/') + (if (q.isEmpty()) "" else "?$q")
    }

    /** An address in two parts for the eye: the site in full, so you see whose it is, then the rest. */
    fun parts(url: String): Pair<String, String> {
        val u = runCatching { URL(url) }.getOrNull() ?: return url to ""
        val rest = u.path + (u.query?.let { "?$it" } ?: "") + (u.ref?.let { "#$it" } ?: "")
        return u.host.removePrefix("www.") to (runCatching { java.net.URLDecoder.decode(rest.replace("+", "%2B"), "UTF-8") }.getOrDefault(rest)).let { if (it == "/") "" else it }
    }

    /**
     * Where each number stands down the margin. [want] is each one's own line, in order; no two come
     * closer than [gap], so a crowded line's numbers step down one below another, and a crowd at the
     * foot is lifted to stay between [top] and [bottom]. More than the margin can hold draw closer.
     */
    fun place(want: FloatArray, gap: Float, top: Float, bottom: Float): FloatArray {
        val n = want.size
        if (n == 0) return want
        val g = if (n == 1) 0f else min(gap, (bottom - top).coerceAtLeast(0f) / (n - 1))
        val y = FloatArray(n)
        for (i in 0 until n) y[i] = if (i == 0) max(want[0], top) else max(want[i], y[i - 1] + g)
        for (i in 0 until n) y[i] = min(y[i], bottom - (n - 1 - i) * g)
        return y
    }

    /**
     * A read saved before its links were kept: [old]'s blocks, each given the links of the [fresh]
     * block with the same words. The text is never touched, so places and marks stay true.
     */
    fun restore(old: List<Block>, fresh: List<Block>): List<Block> {
        val by = HashMap<String, ArrayDeque<List<Link>>>()
        for (b in fresh) if (b.kind != Block.PLATE) by.getOrPut(b.text) { ArrayDeque() }.addLast(b.links)
        return old.map { b ->
            if (b.kind == Block.PLATE) b else by[b.text]?.removeFirstOrNull()?.let { b.copy(links = it) } ?: b
        }
    }

    /** Text with links written [words](address), as the sample's are. */
    fun inline(s: String): Pair<String, List<Link>> {
        val out = StringBuilder(); val links = ArrayList<Link>(); var at = 0
        for (m in Regex("""\[([^\]]+)]\((https?://[^)\s]+)\)""").findAll(s)) {
            out.append(s, at, m.range.first)
            val st = out.length
            out.append(m.groupValues[1]); links += Link(st, out.length, m.groupValues[2])
            at = m.range.last + 1
        }
        return out.append(s, at, s.length).toString() to links
    }
}
