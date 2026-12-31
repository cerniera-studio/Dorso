package com.cerniera.dorso

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import net.dankito.readability4j.Readability4J
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

/**
 * Turns a shared link into an [Article]: fetch the page, find its article with Readability (the
 * same rules as Firefox's Reader View), and keep only paragraphs, headings and quotations,
 * with the pictures ([Plates]) and where the links lead ([Postille]).
 *
 * Signed-in pages (The Athletic, Medium member stories) come through as their public teaser for
 * now; [Result.teaser] says so. Reading them through your own signed-in session is a later step.
 */
object Fetch {
    class Result(val article: Article?, val problem: String?, val teaser: Boolean = false)

    const val UA = "Mozilla/5.0 (Linux; Android 16; SM-F976B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/138.0 Mobile Safari/537.36"

    /** The first web link in shared text ("Title https://…" from most apps). */
    fun linkIn(text: String?): String? = text?.let { Regex("""https?://\S+""").find(it)?.value?.trimEnd('.', ',', ')', '"', '\'') }

    /** A site that turned the download away (Cloudflare's 403, a rate limit), as opposed to one that isn't there. */
    class Refused(val code: Int) : Exception("the site answered $code")

    /**
     * A plain download first (quick, no JavaScript); if the site refuses it, as Medium does, the
     * same page through [Browser], which passes the check the way Chrome does. Call off the main thread.
     */
    fun article(context: Context, url: String): Result {
        // Signed in to this site: read it as you, through the browser that holds your session
        if (Accounts.signedInFor(context, url)) {
            val viaBrowser = runCatching { Browser.page(context, url) }.map { parse(it.url, it.html) }
            viaBrowser.getOrNull()?.takeIf { it.article != null }?.let { return it }
        }
        val page = runCatching { download(url) }.recoverCatching { e ->
            if (e is Refused && e.code in REFUSALS) Browser.page(context, url).let { it.url to it.html } else throw e
        }
        val (finalUrl, html) = page.getOrElse { return Result(null, problem(it)) }
        return parse(finalUrl, html)
    }

    private val REFUSALS = setOf(401, 403, 429, 503)

    private fun problem(e: Throwable): String = when {
        e is Refused && e.code == 404 -> "That page isn't there (the site answered 404)."
        e is Refused -> "The site turned Dorso away (it answered ${e.code})."
        e is java.net.UnknownHostException -> "Couldn't reach the site: check the connection."
        e is java.net.SocketTimeoutException -> "The site took too long to answer."
        else -> "Couldn't reach the page (${e.message ?: e.javaClass.simpleName})."
    }

    fun parse(url: String, html: String): Result {
        val parsed = runCatching { Readability4J(url, html).parse() }.getOrElse { return Result(null, "Couldn't find an article on that page.") }
        val content: Element = parsed.articleContent ?: return Result(null, "Couldn't find an article on that page.")
        val blocks = blocksOf(content, url)
        if (blocks.isEmpty()) return Result(null, "Couldn't find any text on that page.")
        val host = runCatching { URL(url).host.removePrefix("www.").removePrefix("m.") }.getOrDefault("")
        val title = parsed.title?.trim().orEmpty().ifBlank { Jsoup.parse(html).title() }.ifBlank { host }
        val a = Article(UUID.randomUUID().toString().take(12), url, title, parsed.byline?.trim().orEmpty(), siteName(host), blocks, System.currentTimeMillis(), linked = true)
        // A paywall's teaser: a few hundred words at most
        return Result(a, null, teaser = a.words < 350)
    }

    private const val MAX_HTML_BYTES = 5 * 1024 * 1024
    private val ALLOWED_SCHEMES = setOf("http", "https")

    private fun readBounded(stream: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val n = stream.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) error("the page is too large to read")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun download(start: String): Pair<String, String> {
        var url = start
        repeat(6) {
            val parsed = URL(url)
            require(parsed.protocol.lowercase() in ALLOWED_SCHEMES) { "unsupported link" }
            val c = (parsed.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 12_000; readTimeout = 20_000
                setRequestProperty("User-Agent", UA)
                setRequestProperty("Accept", "text/html,application/xhtml+xml")
                setRequestProperty("Accept-Language", "en-GB,en;q=0.9")
            }
            try {
                val code = c.responseCode
                if (code in 300..399) {
                    val loc = c.getHeaderField("Location") ?: error("redirect with no address")
                    url = URL(parsed, loc).toString(); return@repeat
                }
                if (code >= 400) throw Refused(code)
                val cs = c.contentType?.substringAfter("charset=", "")?.substringBefore(';')?.trim()?.ifBlank { null } ?: "UTF-8"
                val body = c.inputStream.use { readBounded(it, MAX_HTML_BYTES) }.toString(runCatching { charset(cs) }.getOrDefault(Charsets.UTF_8))
                return url to body
            } finally {
                c.disconnect()
            }
        }
        error("too many redirects")
    }

    private val KEEP = setOf("p", "h1", "h2", "h3", "h4", "blockquote", "li", "pre")

    private fun blocksOf(root: Element, page: String): List<Block> {
        val out = ArrayList<Block>()
        val seen = HashSet<String>()
        // Figures that gave a plate: their caption goes with the plate, not into the text
        val plated = HashSet<Element>()
        for (e in root.select(KEEP.joinToString(",") + ",img")) {
            if (e.tagName() == "img") {
                val src = Plates.source(e) ?: continue
                if (!seen.add(Plates.key(src))) continue
                val fig = e.parents().firstOrNull { it.tagName() == "figure" }
                val cap = (fig?.selectFirst("figcaption")?.text() ?: "").replace(Regex("\\s+"), " ").trim()
                fig?.let { plated += it }
                out += Block(Block.PLATE, cap, src)
                continue
            }
            // A plate's own caption, already with its plate
            if (e.parents().any { it in plated }) continue
            // Text inside a kept parent (a paragraph in a quotation) is read with its parent
            if (e.parents().any { it.tagName() in KEEP }) continue
            val t = e.text().replace(Regex("\\s+"), " ").trim()
            if (t.isEmpty()) continue
            // Postille: where its links lead, by the characters they lie over
            val links = runCatching { Postille.links(e, page, t) }.getOrDefault(emptyList())
            out += when (e.tagName()) {
                "h1", "h2", "h3", "h4" -> Block(Block.HEAD, t, links = links)
                "blockquote" -> Block(Block.QUOTE, t, links = links)
                "li" -> Block(Block.PARA, "• $t", links = links.map { it.copy(start = it.start + 2, end = it.end + 2) })
                else -> Block(Block.PARA, t, links = links)
            }
        }
        return out
    }

    private fun siteName(host: String) = when {
        host.endsWith("medium.com") -> "Medium"
        host.endsWith("theathletic.com") || host.contains("nytimes.com/athletic") -> "The Athletic"
        host.endsWith("reddit.com") -> "Reddit"
        else -> host
    }
}
