package com.cerniera.dorso
import java.net.*
import org.junit.Test
class LiveLinksTest {
    private fun get(u0: String): Pair<String,String> { var u=u0; repeat(6){ val c=URL(u).openConnection() as HttpURLConnection; c.instanceFollowRedirects=false; c.connectTimeout=15000;c.readTimeout=20000; c.setRequestProperty("User-Agent",Fetch.UA); c.setRequestProperty("Accept","text/html,application/xhtml+xml,application/xml"); val k=c.responseCode; if(k in 300..399){u=URL(URL(u),c.getHeaderField("Location")).toString();return@repeat}; if(k>=400) error("answered $k"); return u to c.inputStream.use{String(it.readBytes())} }; error("redirects") }
    @Test fun live() { val o=StringBuilder()
        for (f in listOf("https://www.theguardian.com/news/series/the-long-read/rss","https://feeds.arstechnica.com/arstechnica/features","https://feeds.bbci.co.uk/news/rss.xml","https://theconversation.com/uk/articles.atom","https://www.nytimes.com/athletic/rss/news/","https://aeon.co/feed.rss")) runCatching {
            val xml=get(f).second; val item=xml.substringAfter(if("<item" in xml)"<item" else "<entry")
            val link=(Regex("<link>\\s*(?:<!\\[CDATA\\[)?(https?://[^<\\]\\s]+)").find(item)?:Regex("<link[^>]*href=\"([^\"]+)").find(item))!!.groupValues[1].replace("&amp;","&")
            val (u,h)=get(link); val a=Fetch.parse(u,h).article!!; val raw=Regex("<a [^>]*href").findAll(h).count()
            o.append("ARTICLE $u | ${a.words} words | $raw links on the page | ${a.blocks.sumOf{it.links.size}} kept\n")
            a.blocks.forEach{b->b.links.forEach{l->o.append("   '${b.text.substring(l.start,l.end)}' -> ${l.url}\n")}}
        }.onFailure{o.append("FAILED $f ${it.message}\n")}
        java.io.File("live.txt").writeText(o.toString()) } }
