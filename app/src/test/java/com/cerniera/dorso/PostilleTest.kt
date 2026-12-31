package com.cerniera.dorso

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.jsoup.Jsoup

class PostilleTest {
    private val page = "https://www.example.com/news/story"
    private fun of(html: String): Pair<String, List<Link>> {
        val e = Jsoup.parse("<p>$html</p>").selectFirst("p")!!
        val t = e.text().replace(Regex("\\s+"), " ").trim()
        return t to Postille.links(e, page, t)
    }
    private fun words(r: Pair<String, List<Link>>) = r.second.map { r.first.substring(it.start, it.end) }

    @Test fun aLinksPlaceIsItsWords() {
        val r = of("The <a href='https://a.org/x'>first</a> and the  <a href='/b'> <em>second</em> one </a>, then the first again.")
        assertEquals(listOf("first", "second one"), words(r))
        assertEquals(listOf("https://a.org/x", "https://www.example.com/b"), r.second.map { it.url })
    }

    @Test fun repeatedWordsAreNotConfused() {
        val r = of("Here, here and <a href='https://a.org/'>here</a>.")
        assertEquals("Here, here and ".length, r.second.single().start)
    }

    @Test fun aLinkCutByEmphasisIsOne() {
        val r = of("See <a href='https://a.org/x'>The </a><em><a href='https://a.org/x'>Long Read</a></em> now")
        assertEquals(listOf("The Long Read"), words(r))
    }

    @Test fun whatIsNotAReferenceIsLeftOut() {
        val r = of("<a href='#n1'>1</a> <a href='mailto:a@b.c'>write</a> <a href='javascript:x()'>go</a> <a href='https://x.com/intent/tweet?u=1'>share</a> " +
            "<a href='$page#top'>top</a> <a href='https://a.org'><img src='x.jpg'></a> <a name='q'>anchor</a> end")
        assertTrue(r.second.toString(), r.second.isEmpty())
    }

    @Test fun addressesAreTidied() {
        assertEquals("https://a.org/x?id=3", Postille.clean("https://a.org/x?utm_source=n&id=3&fbclid=z", page))
        assertEquals("https://medium.com/@ann/story-1", Postille.clean("https://medium.com/@ann/story-1?source=post_page-----09c8---------------------------------------", page))
        assertEquals("https://a.org/?source=rss", Postille.clean("https://a.org/?source=rss", page))
        assertNull(Postille.clean("https://medium.com/m/signin?x=1", page))
        assertNull(Postille.clean("/topics/flight-57090", page))
        assertEquals("https://a.org/topics/flight", Postille.clean("https://a.org/topics/flight", page))
        assertEquals(Postille.key("http://www.a.org/x/"), Postille.key("https://a.org/x?utm_medium=y#part"))
        assertEquals("a.org" to "/wiki/Größe", Postille.parts("https://www.a.org/wiki/Gr%C3%B6%C3%9Fe"))
    }

    @Test fun numbersKeepTheirDistanceAndStayOnThePage() {
        assertArrayEquals(floatArrayOf(10f, 100f), Postille.place(floatArrayOf(10f, 100f), 20f, 0f, 200f), .01f)
        // Three on one line step down; three at the foot are lifted
        assertArrayEquals(floatArrayOf(50f, 70f, 90f), Postille.place(floatArrayOf(50f, 50f, 50f), 20f, 0f, 200f), .01f)
        assertArrayEquals(floatArrayOf(160f, 180f, 200f), Postille.place(floatArrayOf(190f, 190f, 195f), 20f, 0f, 200f), .01f)
        // More than fit: evenly, never off the page
        val y = Postille.place(FloatArray(21) { 150f }, 20f, 0f, 200f)
        assertEquals(0f, y.first(), .01f); assertEquals(200f, y.last(), .01f)
        for (i in 1 until y.size) assertTrue(y[i] > y[i - 1])
    }

    @Test fun anOldReadGetsItsLinksAndKeepsItsText() {
        val old = listOf(Block(Block.PARA, "One two"), Block(Block.PLATE, "cap", "plate-1.jpg"), Block(Block.PARA, "Same"), Block(Block.PARA, "Same"), Block(Block.PARA, "Since cut"))
        val l1 = listOf(Link(4, 7, "https://a.org/")); val l2 = listOf(Link(0, 4, "https://b.org/"))
        val now = Postille.restore(old, listOf(Block(Block.PARA, "New first"), Block(Block.PARA, "One two", links = l1), Block(Block.PARA, "Same"), Block(Block.PARA, "Same", links = l2)))
        assertEquals(old.map { it.text to it.img }, now.map { it.text to it.img })
        assertEquals(listOf(l1, emptyList(), emptyList(), l2, emptyList<Link>()), now.map { it.links })
    }

    @Test fun theSamplesLinksLeaveItsWords() {
        val (t, l) = Postille.inline("In [Medium](https://medium.com/) or [Reddit](https://www.reddit.com/).")
        assertEquals("In Medium or Reddit.", t)
        assertEquals(listOf("Medium", "Reddit"), l.map { t.substring(it.start, it.end) })
    }

    /** The whole way from a page to a saved read: a bullet's mark shifts its link, a plate's caption keeps none. */
    @Test fun aSavedReadKeepsItsLinks() {
        val para = "<p>" + "A long enough paragraph, with commas, so that the reader keeps it as the article. ".repeat(6) + "<a href='https://a.org/x'>Linked words</a> end it.</p>"
        val r = Fetch.parse(page, "<html><head><title>T</title></head><body><article>$para$para<ul><li>See <a href='/b'>the list</a>, which is part of this article</li></ul>$para</article></body></html>").article!!
        assertTrue(r.linked)
        val got = r.blocks.flatMap { b -> b.links.map { b.text.substring(it.start, it.end) to it.url } }
        assertEquals(3, got.count { it == ("Linked words" to "https://a.org/x") })
        assertEquals(1, got.count { it == ("the list" to "https://www.example.com/b") })
    }
}
