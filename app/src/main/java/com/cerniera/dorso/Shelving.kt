package com.cerniera.dorso

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors

/**
 * Fetching a link and putting it on the shelf: from the shelf itself, or from a note in a read's
 * margin (Postille, 31 Dec 2026), so both shelve a page in the same way. One at a time, on a worker
 * that belongs to the app: a fetch under way when its screen closes is let finish, so its read is kept.
 */
object Shelving {
    /**
     * [article] as shelved, or null and the [problem]. [words] came through; [teaser] when that is only
     * a preview. [worse]: what's on the shelf already holds as much, and was left as it is. [already]:
     * the page was on the shelf whole. [back]: passages Zibaldone put back onto its pages.
     */
    class Outcome(val article: Article?, val problem: String? = null, val words: Int = 0, val teaser: Boolean = false,
                  val worse: Boolean = false, val already: Boolean = false, val back: Int = 0)

    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    /** The read on the shelf from [url], however its address is written. */
    fun onShelf(c: Context, url: String): Article? =
        Postille.key(url).let { k -> Store.all(c).firstOrNull { it.url.startsWith("http") && Postille.key(it.url) == k } }

    /**
     * Fetches [url] with its pictures and shelves it, in place of [had] (a preview) if given. [once]:
     * a page that turns out to be on the shelf already, whole, is left as it is. [onPictures] and
     * [done] are called on the main thread.
     */
    fun fetch(app: Context, url: String, had: Article?, once: Boolean = false, onPictures: () -> Unit = {}, done: (Outcome) -> Unit) = worker.execute {
        val r = Fetch.article(app, url)
        val a = r.article
        if (a == null) { main.post { done(Outcome(null, r.problem ?: "Couldn't read that page.")) }; return@execute }
        // A short link can lead to a page you already have
        val here = if (once) onShelf(app, a.url)?.takeIf { it.words >= 350 || it.words >= a.words } else null
        if (here != null) { main.post { done(Outcome(here, words = here.words, already = true)) }; return@execute }
        // A second fetch replaces the preview, keeping its place on the shelf
        val got = if (had != null) a.copy(id = had.id, savedAt = had.savedAt) else a
        if (had != null && r.teaser && had.words >= got.words) { main.post { done(Outcome(had, words = had.words, teaser = true, worse = true)) }; return@execute }
        // Tavole: the pictures come with the read, fetched once as plates into its own folder
        val kept = if (got.blocks.any { it.kind == Block.PLATE }) { main.post(onPictures); Plates.fetch(app, got, url) } else got
        main.post {
            Store.put(app, kept)
            // A read shared again: what Zibaldone kept from it goes back onto its pages
            val back = runCatching { Zibaldone.welcomeBack(app, kept) }.getOrDefault(0)
            Nightstand.refresh(app)
            done(Outcome(kept, words = a.words, teaser = r.teaser, back = back))
        }
    }

    /**
     * For a read saved before links were kept: fetches its page again only to read its links. Gives
     * the page's blocks and whether they were whole, or the problem.
     */
    fun links(app: Context, a: Article, done: (blocks: List<Block>?, whole: Boolean, problem: String?) -> Unit) = worker.execute {
        val r = Fetch.article(app, a.url)
        main.post { done(r.article?.blocks, !r.teaser, r.problem) }
    }
}
