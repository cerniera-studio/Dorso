package com.cerniera.dorso

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import org.jsoup.nodes.Element

/**
 * Tavole (12 Dec 2026): an article's pictures, kept as plates.
 *
 * The 9 Dec page set pictures aside as too hard to flow inside the text. Plates never sit inside the
 * text: each is printed on a leaf of its own, under a tissue, following the page where it stood
 * (a picture before the first paragraph is the frontispiece, facing the opening). So the text is
 * set exactly as before, and a picture never breaks a line, a page or your place.
 *
 * Here: finding a picture's real address in the page (lazy-loading sites hide it in data-src or a
 * srcset), and fetching each once, when the read is saved, into the read's own folder, so it reads
 * the same with no signal. Nothing leaves the phone but the requests for the pictures themselves.
 */
object Plates {
    /** At most this many plates in one read: past it, a gallery rather than an article. */
    private const val MOST = 24
    /** The longest side a plate is kept at: sharper than the main screen's page, a fraction of the original. */
    private const val KEEP_PX = 2400
    /** Smaller than this on its shorter side and it was an icon, an avatar or a rule, not a picture. */
    private const val LEAST_PX = 280

    fun dir(c: Context, id: String) = File(c.filesDir, "plates/$id")
    fun file(c: Context, id: String, name: String) = File(dir(c, id), name)

    /** The picture an <img> stands for, at its largest sensible size; null for icons, pixels and placeholders. */
    fun source(img: Element): String? {
        val w = img.attr("width").toIntOrNull(); val h = img.attr("height").toIntOrNull()
        if ((w != null && w < 120) || (h != null && h < 120)) return null
        val cls = (img.className() + " " + img.parents().take(3).joinToString(" ") { it.className() }).lowercase()
        if (listOf("avatar", "author", "logo", "icon", "emoji", "byline").any { it in cls }) return null
        val sets = listOf(img.attr("srcset"), img.attr("data-srcset")) +
            (img.parent()?.takeIf { it.tagName() == "picture" }?.select("source")?.map { it.attr("srcset").ifBlank { it.attr("data-srcset") } } ?: emptyList())
        val fromSet = sets.mapNotNull { widest(it) }.maxByOrNull { it.second }?.first
        val raw = fromSet ?: listOf("data-src", "data-original", "data-lazy-src", "src").map { img.attr(it) }.firstOrNull { it.isNotBlank() && !it.startsWith("data:") }
            ?: return null
        val src = raw.trim()
        if (src.startsWith("data:") || src.endsWith(".svg", true) || src.contains(".svg?", true)) return null
        // Medium's small square crops are faces in the byline
        Regex("""resize:fill:(\d+):(\d+)""").find(src)?.let { m -> if (m.groupValues[1].toInt() < 200) return null }
        return mediumLarge(src)
    }

    /** The same picture asked for at a sharper size, where the site's address says the size (Medium). */
    private fun mediumLarge(src: String) = src.replace(Regex("""resize:fit:\d+"""), "resize:fit:1600")

    /** The candidate in a srcset with the largest width at or under 2000 px (or the largest there is). */
    private fun widest(set: String): Pair<String, Int>? {
        if (set.isBlank()) return null
        val cands = set.split(Regex(""",\s+(?=\S)""")).mapNotNull { part ->
            val bits = part.trim().split(Regex("""\s+"""))
            val url = bits.getOrNull(0)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val wd = bits.getOrNull(1)?.let { d -> d.removeSuffix("w").toIntOrNull() ?: d.removeSuffix("x").toFloatOrNull()?.let { (it * 1000).toInt() } } ?: 1
            url to wd
        }
        return cands.filter { it.second <= 2000 }.maxByOrNull { it.second } ?: cands.maxByOrNull { it.second }
    }

    /** One key per picture, so the same image in two sizes is kept once. */
    fun key(src: String) = src.substringBefore('?').substringAfterLast('/')

    /**
     * Fetches every plate of [a] into its folder, at most [MOST], each scaled to [KEEP_PX]; plates
     * that won't come, or turn out to be icons, are left out. Returns the read with the plates' file
     * names in place of their addresses. Call off the main thread.
     */
    fun fetch(c: Context, a: Article, page: String): Article {
        val folder = dir(c, a.id).apply { deleteRecursively(); mkdirs() }
        var n = 0
        val blocks = a.blocks.mapNotNull { b ->
            if (b.kind != Block.PLATE) return@mapNotNull b
            if (n >= MOST || b.img.isEmpty()) return@mapNotNull null
            val url = runCatching { URL(URL(page), b.img).toString() }.getOrNull() ?: return@mapNotNull null
            val name = "plate-${n + 1}.jpg"
            if (runCatching { keep(url, page, File(folder, name)) }.getOrDefault(false)) { n++; b.copy(img = name) } else null
        }
        return a.copy(blocks = blocks)
    }

    private const val MAX_IMAGE_BYTES = 15 * 1024 * 1024
    private val ALLOWED_SCHEMES = setOf("http", "https")

    private fun readBounded(stream: InputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val n = stream.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) return null
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun keep(startUrl: String, referer: String, out: File): Boolean {
        var current = startUrl
        repeat(5) {
            val parsed = runCatching { URL(current) }.getOrNull() ?: return false
            if (parsed.protocol.lowercase() !in ALLOWED_SCHEMES) return false
            val c = (parsed.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 12_000; readTimeout = 20_000
                setRequestProperty("User-Agent", Fetch.UA)
                setRequestProperty("Accept", "image/avif,image/webp,image/jpeg,image/png,image/*;q=0.8")
                setRequestProperty("Referer", referer)
            }
            try {
                val code = c.responseCode
                if (code in 300..399) {
                    val loc = c.getHeaderField("Location") ?: return false
                    current = runCatching { URL(parsed, loc).toString() }.getOrNull() ?: return false
                    return@repeat
                }
                if (code >= 400) return false
                val bytes = c.inputStream.use { readBounded(it, MAX_IMAGE_BYTES) } ?: return false
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
                if (o.outWidth <= 0 || minOf(o.outWidth, o.outHeight) < LEAST_PX) return false
                // Banners and rules: far wider than tall
                if (o.outWidth > o.outHeight * 5 || o.outHeight > o.outWidth * 5) return false
                var sample = 1
                while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= KEEP_PX) sample *= 2
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return false
                val k = KEEP_PX.toFloat() / maxOf(bmp.width, bmp.height)
                val fit = if (k < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * k).toInt(), (bmp.height * k).toInt(), true) else bmp
                out.outputStream().use { fit.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                if (fit !== bmp) fit.recycle()
                bmp.recycle()
                return true
            } finally { c.disconnect() }
        }
        return false
    }

    /** Decodes a kept plate to fit within [w]×[h] px (never larger than the file). */
    fun decode(file: File, w: Int, h: Int): Bitmap? {
        if (!file.exists()) return null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, o)
        if (o.outWidth <= 0) return null
        var sample = 1
        while (o.outWidth / (sample * 2) >= w && o.outHeight / (sample * 2) >= h) sample *= 2
        return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }
}
