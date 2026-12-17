package com.cerniera.dorso

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Zibaldone's gathering (17 Dec 2026): passages from marks, quoted as printed, found again. */
class ZibaldoneTest {
    private val plain = "The spine\nDORSO\n\nHE QUIET ROOM was empty when we came.\nA second paragraph runs on here, and on.\nThe third holds a line worth keeping.\n"
    // The drop cap's letter "T" is drawn, not in the text; "he quiet room" is set in small capitals
    private val capAt = plain.indexOf("HE QUIET")
    private val setting = Zibaldone.Setting(plain, capAt, "T", "he quiet room")

    private fun read(vararg notes: Note) = Article("r1", "https://example.com/a", "The spine", "Ann Writer", "Example", emptyList(), 0L,
        notes = notes.toMutableList())

    private fun at(s: String) = plain.indexOf(s)

    @Test fun `the opening is quoted as printed, its drop cap and small capitals put back`() {
        val s = capAt; val e = at(" was empty") + " was empty".length
        assertEquals("The quiet room was empty", setting.quote(s, e))
        // Starting inside the small capitals: their own case, no drop cap
        assertEquals("quiet room was", setting.quote(at("QUIET"), at(" empty")))
        // Elsewhere: the text as it is
        assertEquals("second paragraph", setting.quote(at("second"), at(" runs")))
    }

    @Test fun `overlapping and touching marks of any kind are one passage with both kinds`() {
        val s = at("second"); val m = at(" runs"); val e = at(", and on")
        val ps = Zibaldone.gather(read(Note(s, m, Note.HIGHLIGHT), Note(m, e, Note.UNDERLINE)), setting, emptyList(), 100L)
        assertEquals(1, ps.size)
        assertEquals("second paragraph runs on here", ps[0].text)
        assertEquals(Zibaldone.HL or Zibaldone.UL, ps[0].kinds)
        assertEquals(100L, ps[0].at)
    }

    @Test fun `separate marks are separate passages and a passage spanning paragraphs keeps the break`() {
        val ps = Zibaldone.gather(read(
            Note(at("third"), at(" worth"), Note.UNDERLINE),
            Note(at("runs on"), at("The third") + 3, Note.HIGHLIGHT),
        ), setting, emptyList(), 5L)
        assertEquals(2, ps.size)
        assertEquals("runs on here, and on.\nThe", ps[0].text)
        assertEquals("third holds a line", ps[1].text)
    }

    @Test fun `a widened mark keeps its passage's id and the day it was first marked`() {
        val first = Zibaldone.gather(read(Note(at("line"), at(" worth"), Note.HIGHLIGHT)), setting, emptyList(), 10L)
        val wider = Zibaldone.gather(read(Note(at("a line"), at(" keeping"), Note.HIGHLIGHT)), setting, first, 99L)
        assertEquals(first[0].id, wider[0].id)
        assertEquals(10L, wider[0].at)
        assertEquals("a line worth", wider[0].text)
    }

    @Test fun `kept passages go back onto a read shared again, even set a little differently`() {
        val kept = Zibaldone.gather(read(Note(at("second"), at(", and on"), Note.HIGHLIGHT)), setting, emptyList(), 1L)
            .map { it.copy(gone = true, goneAt = 7L) }
        val again = "Another title\n\nA second  paragraph\nruns on here, and on.\n"
        val (notes, back) = Zibaldone.reattach(read().copy(id = "r2"), Zibaldone.Setting(again), kept)
        assertEquals(1, back.size)
        assertEquals("r2", back[0].read)
        assertTrue(!back[0].gone)
        assertEquals(1, notes.size)
        assertEquals("second  paragraph\nruns on here", again.substring(notes[0].start, notes[0].end))
        assertNull(Zibaldone.find(again, "not in it at all"))
    }

    @Test fun `the book orders reads by when first marked, passages as they lie`() {
        fun p(id: String, read: String, start: Int, at: Long) = Zibaldone.Passage(id, read, "u$read", "T$read", "", "", start, start + 3, 1, "x", "x", at, 0f)
        val g = Zibaldone.ordered(listOf(p("a", "1", 50, 30L), p("b", "2", 9, 10L), p("c", "1", 5, 40L)))
        assertEquals(listOf("b"), g[0].map { it.id })
        assertEquals(listOf("c", "a"), g[1].map { it.id })
    }

    @Test fun `a source names the site and each author once`() {
        val p = Zibaldone.Passage("a", "r", "u", "T", "Dorso", "Cerniera · Dorso", 0, 1, 1, "x", "x", 0L, 0f)
        assertEquals(listOf("Dorso", "Cerniera"), Zibaldone.source(p))
    }

    @Test fun `a shared passage carries its source and link`() {
        val p = Zibaldone.gather(read(Note(at("third"), at(" worth"), Note.HIGHLIGHT)), setting, emptyList(), 1L)[0]
        assertEquals("“third holds a line”\n\n— The spine, Example, Ann Writer\nhttps://example.com/a", Zibaldone.shared(p))
    }
}
