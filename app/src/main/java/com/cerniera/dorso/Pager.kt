package com.cerniera.dorso

import kotlin.math.max

/**
 * Cuts laid-out lines into pages, anchored on one line.
 *
 * The anchor is the line holding the sentence you were reading. It always starts a page, so after
 * a fold, a turn or a new type size the same sentence sits at the top of the page again (top left
 * of the spread). Pages after it run forward from it; pages before it are cut backwards from it,
 * so only the very first page of the article can come out short.
 *
 * Pure arithmetic over line tops and bottoms, so it is tested on the JVM.
 */
object Pager {

    /**
     * Page start lines, ascending. [tops] and [bottoms] are each line's top and bottom (px);
     * [pageH] the height a page holds; [anchor] the line that must start a page.
     */
    fun pages(tops: FloatArray, bottoms: FloatArray, pageH: Float, anchor: Int): IntArray {
        val n = tops.size
        if (n == 0) return intArrayOf(0)
        val a = anchor.coerceIn(0, n - 1)
        val forward = ArrayList<Int>()
        var start = a
        while (start < n) {
            forward += start
            var end = start
            while (end < n && bottoms[end] - tops[start] <= pageH) end++
            start = if (end == start) start + 1 else end   // a line taller than the page gets a page of its own
        }
        val backward = ArrayList<Int>()
        var end = a
        while (end > 0) {
            var s = end
            while (s > 0 && bottoms[end - 1] - tops[s - 1] <= pageH) s--
            if (s == end) s = end - 1
            backward += s
            end = s
        }
        backward.reverse()
        return (backward + forward).toIntArray()
    }

    /** The page index holding [line]. */
    fun pageOf(starts: IntArray, line: Int): Int {
        var i = 0
        while (i + 1 < starts.size && starts[i + 1] <= line) i++
        return i
    }

    /**
     * Spreads: two pages side by side (or one above the other). The anchored page must be the
     * left (or upper) one, so when it falls at an odd index the first spread opens on a blank left
     * page, as a book's first page is a right-hand one. Returns, for each spread, its left and
     * right page indices (-1 for blank).
     */
    fun spreads(pageCount: Int, anchorPage: Int, perSpread: Int): List<IntArray> {
        if (perSpread <= 1) return (0 until pageCount).map { intArrayOf(it, -1) }
        val lead = anchorPage % 2
        val out = ArrayList<IntArray>()
        var i = -lead
        while (i < pageCount) {
            out += intArrayOf(if (i >= 0) i else -1, if (i + 1 < pageCount) i + 1 else -1)
            i += 2
        }
        return out
    }

    /** The spread holding [page]. */
    fun spreadOf(spreads: List<IntArray>, page: Int): Int =
        spreads.indexOfFirst { it[0] == page || it[1] == page }.coerceAtLeast(0)

    // ---- Tavole: plates on leaves of their own

    /*
     * A spread's sides hold a text page (0 and up), a blank page (-1), or one face of a plate's leaf,
     * coded as -2 - 4 × plate - face. A plate brings two spreads (12 Dec 2026):
     *   open book:  [blank | tissue over the plate]   then   [the tissue, turned | the plate]
     *   one page:   [tissue over the plate]            then   [the plate]
     * The tissue is a leaf of its own, turned like any page, so the plate is uncovered by hand.
     */
    const val BLANK = -1
    const val TISSUE = 0
    const val PLATE = 1
    const val LYING = 2

    fun code(plate: Int, face: Int) = -2 - 4 * plate - face
    fun isPlate(code: Int) = code <= -2
    fun plateOf(code: Int) = (-2 - code) / 4
    fun faceOf(code: Int) = (-2 - code) % 4

    /**
     * [spreads] with each plate's two spreads let in. [after] gives, for each plate in order, the
     * text page it follows: its spreads come straight after the spread holding that page, so the
     * plate is met at the turn after you've read where it stood. -1 makes it the frontispiece, before
     * the opening.
     */
    fun withPlates(spreads: List<IntArray>, after: IntArray, perSpread: Int): List<IntArray> {
        if (after.isEmpty()) return spreads
        fun leaves(j: Int) = if (perSpread <= 1) listOf(intArrayOf(code(j, TISSUE), BLANK), intArrayOf(code(j, PLATE), BLANK))
            else listOf(intArrayOf(BLANK, code(j, TISSUE)), intArrayOf(code(j, LYING), code(j, PLATE)))
        val out = ArrayList<IntArray>()
        var j = 0
        while (j < after.size && after[j] < 0) { out += leaves(j); j++ }
        for ((k, sp) in spreads.withIndex()) {
            out += sp
            val last = k == spreads.lastIndex
            val most = max(sp[0], sp[1])
            while (j < after.size && (after[j] <= most || last)) { out += leaves(j); j++ }
        }
        return out
    }

    /** For each spread, how many text pages have been reached by it (a plate's spreads count the pages before them). */
    fun reached(spreads: List<IntArray>): IntArray {
        var most = 0
        return IntArray(spreads.size) { i -> most = max(most, max(spreads[i][0], spreads[i][1]) + 1); most }
    }

    /** The spread showing [code] (a text page or a plate's face), or -1. */
    fun spreadWith(spreads: List<IntArray>, code: Int): Int = spreads.indexOfFirst { it[0] == code || it[1] == code }
}
