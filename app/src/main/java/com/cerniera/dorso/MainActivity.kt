package com.cerniera.dorso

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.graphics.Paint
import android.graphics.Canvas
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.cerniera.kit.Card
import com.cerniera.kit.Crash
import com.cerniera.kit.Kit
import com.cerniera.kit.Tier
import com.cerniera.kit.Toggle
import com.cerniera.kit.Row
import com.cerniera.kit.Screen
import com.cerniera.kit.Sheet
import com.cerniera.kit.field
import com.cerniera.kit.primary
import com.cerniera.kit.px
import com.cerniera.kit.text

/**
 * The shelf: the reads you have shared to Dorso, newest or most recently opened first, each with
 * where you are in it. Share a link from any app to add one, or paste it here.
 *
 * One column in every shape (the Kit's Screen keeps it to a comfortable measure on the main
 * screen); the reading itself happens in [ReaderActivity].
 */
class MainActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var screen: Screen
    private lateinit var shelf: LinearLayout
    private lateinit var note: TextView
    private lateinit var accounts: LinearLayout
    private lateinit var reading: LinearLayout
    private lateinit var page: LinearLayout
    private var busy = false

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        if (Crash.show(this, "Dorso")) return
        Kit.follow(this)
        // For the emulator walks (debug builds only): the first-time guide would sit over the page they turn
        if (BuildConfig.DEBUG && intent?.getBooleanExtra("noguide", false) == true) getSharedPreferences("dorso", MODE_PRIVATE).edit().putBoolean("guided", true).commit()
        window.statusBarColor = Kit.GROUND; window.navigationBarColor = Kit.GROUND
        window.decorView.setBackgroundColor(Kit.GROUND)

        screen = Screen(this, "Dorso", "Long reads, set as a book")
        screen.add(text("Share a long read to Dorso from Medium, The Athletic, Reddit or your browser, then open the phone: the crease is the spine.", 14.5f, Kit.MUTED).apply {
            setPadding(px(4), px(8), 0, px(14))
        })

        // How to reach the page settings, before anything else (29 Nov 2026)
        screen.add(Options.ribbonCard(this))

        // How it works (30 Nov 2026): folded, under how to reach the page settings. These notes sat at
        // the foot inside the doctrine card; the doctrine itself now lives on the studio's site only.
        screen.add(howItWorks("The spread, turning fast, and every shape", DOCTRINE_NOTES), px(12))

        shelf = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        screen.section("On the shelf", Tier.APP)
        screen.add(shelf)

        note = text("", 13.5f, Kit.MUTED).apply { setPadding(px(4), px(10), 0, 0); visibility = View.GONE }
        screen.section("Add a link", Tier.APP)
        val link = field("Paste a link")
        screen.add(link)
        screen.add(primary("Save to the shelf") { save(link.text.toString()); link.setText("") }, px(12))
        screen.add(note)

        // The page settings, as in the book's Settings sheet: Reading (app), The page (look)
        reading = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        screen.section("Reading", Tier.APP)
        screen.add(reading)

        accounts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        screen.section("Signed in", Tier.APP)
        screen.add(accounts)
        screen.add(text("Sign in to a site you subscribe to and Dorso reads its full articles as you. Your sign-in stays in Dorso on this phone.", 12.5f, Kit.MUTED).apply {
            setPadding(px(4), px(10), 0, 0)
        })

        page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        screen.section("The page", Tier.LOOK)
        screen.add(page)


        setContentView(screen.root)
        seedOnce()
        runCatching { Zibaldone.gatherOnce(this) }
        intent?.let { handle(it) }
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); setIntent(i); handle(i) }

    override fun onResume() {
        super.onResume()
        if (!::shelf.isInitialized) return
        fill()
        fillAccounts()
        fillOptions()
    }

    private fun handle(i: Intent) {
        if (i.action == Intent.ACTION_SEND) {
            save(i.getStringExtra(Intent.EXTRA_TEXT) ?: "")
            return
        }
        Nightstand.seatFrom(this, i)
        // Momento's note in Fold Widgets ("Carry on · …"): open that read at your page
        i.getStringExtra("read")?.let { id -> i.removeExtra("read"); if (VALID_ID.matches(id) && Store.get(this, id) != null) { ReaderActivity.open(this, id); return } }
        // Everything below is for the emulator walks: in the Play build no other app can reach it
        if (!BuildConfig.DEBUG) return
        // Every jacket in contact sheets, for the eye: a short title by day, a long one by night, and one with no author
        if (i.getStringExtra("jackets") != null) { i.removeExtra("jackets"); jacketSheets() }
        // For the emulator walk: draw the nightstand at each of a matrix of sizes (dp) in several
        // finishes over a wallpaper-like ground, into files/nightstand-<finish>-<w>x<h>.png
        i.getStringExtra("nightstand")?.let { spec ->
            val wall = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888).also { b ->
                val g = Canvas(b)
                g.drawRect(0f, 0f, 240f, 240f, Paint().apply { shader = android.graphics.LinearGradient(0f, 0f, 240f, 240f,
                    intArrayOf(0xFF3A4B57.toInt(), 0xFF7A6A52.toInt(), 0xFF1E2A26.toInt()), null, android.graphics.Shader.TileMode.CLAMP) })
                val band = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 6f; color = 0x33FFFFFF }
                var x = -240f; while (x < 240f) { g.drawLine(x, 240f, x + 240f, 0f, band); x += 28f }
            }
            val ground = com.cerniera.kit.Ground.of(wall, 0, true)
            val a = Nightstand.current(this)
            for (f in listOf(com.cerniera.kit.Finish.VETRO, com.cerniera.kit.Finish.CARBONIO, com.cerniera.kit.Finish.AVORIO)) {
                for (sz in spec.split("+")) {
                    val (w, h) = sz.split("x").map { it.toFloat() }
                    val b = Nightstand.paint(this, w, h, resources.displayMetrics.density, WidgetLook(f, 24f), ground, a)
                    java.io.File(filesDir, "nightstand-${f.name.lowercase()}-${w.toInt()}x${h.toInt()}.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
                }
            }
            // A long title at the shapes it is hardest on, for the eye and the test (24 Dec 2026)
            a?.copy(title = "The quiet engineering behind the longest tunnel under the Alps", byline = "By Francesca Bianchi", site = "The Athletic",
                blocks = List(14) { _ -> a.blocks }.flatten(), progress = .34f)?.let { l ->
                for (sz in listOf("72x200", "72x360", "96x380", "130x420", "128x267", "177x300", "248x184", "340x170", "260x260", "430x536")) {
                    val (w, h) = sz.split("x").map { it.toFloat() }
                    val b = Nightstand.paint(this, w, h, resources.displayMetrics.density, WidgetLook(com.cerniera.kit.Finish.AVORIO, 24f), ground, l)
                    java.io.File(filesDir, "nightstand-long-$sz.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
                }
            }
            // The picker's preview: Carbonio at the widget's 2x3 size, on the family's one preview canvas
            // (960 px square at 2.625 px per dp, as Fold Widgets' previews), so it shows at true size beside theirs
            a?.let {
                val pv = Nightstand.paint(this, 128f, 267f, 2.625f, WidgetLook(com.cerniera.kit.Finish.CARBONIO, 24f), com.cerniera.kit.Ground.flat(0xFF16191A.toInt()), it)
                val out = Bitmap.createBitmap(960, 960, Bitmap.Config.ARGB_8888)
                Canvas(out).drawBitmap(pv, ((960 - pv.width) / 2).toFloat(), ((960 - pv.height) / 2).toFloat(), null)
                java.io.File(filesDir, "preview_nightstand.png").outputStream().use { o -> out.compress(Bitmap.CompressFormat.PNG, 100, o) }
            }
            Nightstand.refresh(this)
            i.removeExtra("nightstand")
        }
        // For the emulator walk (Zibaldone): mark passages on the sample ("start-end:kind,…", kind 0
        // highlight, 1 underline), as the reader would, and copy them into the book
        i.getStringExtra("mark")?.let { spec ->
            i.removeExtra("mark")
            Store.get(this, "sample")?.let { a ->
                for (m in spec.split(",")) runCatching {
                    val (r, k) = m.split(":"); val (st, en) = r.split("-").map { it.trim().toInt() }
                    a.notes += Note(st, en, k.trim().toInt())
                }
                a.notes.sortBy { it.start }
                Store.put(this, a); Zibaldone.sync(this, a)
            }
        }
        // For the emulator walk: take the sample off the shelf (its passages stay in Zibaldone)
        if (i.getStringExtra("remove") == "sample") { i.removeExtra("remove"); Store.remove(this, "sample"); fill() }
        // For the emulator walk: the commonplace book, or one of its passages opened at its line
        if (i.getStringExtra("open") == "zibaldone") {
            i.removeExtra("open")
            val n = i.getIntExtra("passage", 0); i.removeExtra("passage")
            val p = if (n > 0) Zibaldone.book(this).passages.getOrNull(n - 1) else null
            val book = Intent(this, ReaderActivity::class.java).putExtra(ReaderActivity.EXTRA_ID, Zibaldone.ID)
            // A passage: opened from the book, as a tap on it does, so Back returns to the book
            if (p != null && !p.gone) startActivities(arrayOf(book, Intent(this, ReaderActivity::class.java).putExtra(ReaderActivity.EXTRA_ID, p.read)
                .putExtra(ReaderActivity.EXTRA_AT, p.start).putExtra(ReaderActivity.EXTRA_END, p.end).putExtra(ReaderActivity.EXTRA_FROM_BOOK, true)))
            else startActivity(book)
            return
        }
        // For the emulator walk: a sign-in page, by site
        i.getStringExtra("signin")?.let { SignInActivity.open(this, site = it); i.removeExtra("signin"); return }
        // For the emulator walk: open the sample alone in a task of its own, as the widget does
        if (i.getStringExtra("lone") == "sample") Store.all(this).firstOrNull { it.url == SAMPLE_URL }?.let { a ->
            i.removeExtra("lone")
            startActivity(Intent(this, ReaderActivity::class.java).putExtra(ReaderActivity.EXTRA_ID, a.id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK))
            finish(); return
        }
        // For the emulator walk: open the sample straight into the reader
        if (i.getStringExtra("open") == "sample") Store.all(this).firstOrNull { it.url == SAMPLE_URL }?.let { a ->
            i.getStringExtra("at")?.toIntOrNull()?.let { a.offset = it; Store.put(this, a) }
            val plate = i.getStringExtra("plate")?.toIntOrNull()
            if (plate != null) startActivity(Intent(this, ReaderActivity::class.java).putExtra(ReaderActivity.EXTRA_ID, a.id).putExtra("plate", plate - 1))
            else ReaderActivity.open(this, a.id)
        }
    }

    /** The sample read, so the shelf is never empty on first open. */
    private fun seedOnce() {
        val p = getSharedPreferences("dorso", MODE_PRIVATE)
        if (p.getInt("sampleV", 0) >= SAMPLE_V) return
        // The sample's plates (Tavole, 12 Dec 2026): two drawings, kept like any read's
        val dir = Plates.dir(this, "sample").apply { mkdirs() }
        for (n in listOf("plate-1.jpg", "plate-2.jpg")) runCatching { assets.open(n).use { i -> java.io.File(dir, n).outputStream().use { i.copyTo(it) } } }
        val fresh = sample()
        // Already on the shelf: the new text and plates, keeping where you are and what you marked
        // (plates add no text, so places and marks stay true)
        val had = if (p.getBoolean("seeded", false)) Store.get(this, "sample") else null
        Store.put(this, had?.let { fresh.copy(offset = it.offset, progress = it.progress, openedAt = it.openedAt, marks = it.marks, cover = it.cover, notes = it.notes) } ?: fresh)
        p.edit().putBoolean("seeded", true).putInt("sampleV", SAMPLE_V).apply()
    }

    private fun sample(): Article {
        val raw = assets.open("sample.txt").bufferedReader().readText()
        var title = "The spine"; var byline = ""
        val blocks = ArrayList<Block>()
        raw.split("\n").map { it.trim() }.filter { it.isNotEmpty() }.forEachIndexed { i, l ->
            when {
                l.startsWith("# ") -> title = l.removePrefix("# ")
                l.startsWith("@plate ") -> l.removePrefix("@plate ").split(" | ", limit = 2).let { blocks += Block(Block.PLATE, it.getOrElse(1) { "" }, it[0].trim()) }
                i == 1 && l.startsWith("## ") -> byline = l.removePrefix("## ")
                l.startsWith("## ") -> blocks += Block(Block.HEAD, l.removePrefix("## "))
                else -> blocks += Block(Block.PARA, l)
            }
        }
        return Article("sample", SAMPLE_URL, title, byline, "Dorso", blocks, 0L)
    }

    private fun save(shared: String) {
        val url = Fetch.linkIn(shared) ?: run { say("That doesn't look like a link."); return }
        val had = Store.byUrl(this, url)
        // Already on the shelf whole: open it. Only a preview: fetch again (perhaps you've signed in since)
        if (had != null && (had.words >= 350 || !url.startsWith("http"))) { ReaderActivity.open(this, had.id); return }
        fetch(url, had)
    }

    private fun fetch(url: String, had: Article?) {
        if (busy) return
        busy = true
        say("Fetching the page…")
        val app = applicationContext
        fetcher.execute {
            val r = Fetch.article(app, url)
            // A second fetch replaces the preview, keeping its place on the shelf
            val got = r.article?.let { a -> if (had != null) a.copy(id = had.id, savedAt = had.savedAt) else a }
            val worse = got != null && had != null && r.teaser && had.words >= got.words
            // Tavole: the pictures come with the read, fetched once as plates into its own folder
            val withPlates = if (got != null && !worse && got.blocks.any { it.kind == Block.PLATE }) {
                main.post { if (here) say("Fetching the pictures…") }
                Plates.fetch(app, got, url)
            } else got
            main.post {
                busy = false
                val a = r.article
                if (a == null || withPlates == null) { if (here) say(r.problem ?: "Couldn't read that page."); return@post }
                val kept = withPlates
                if (worse) { if (here) say(teaserNote(url, had!!.words)); return@post }
                // Kept even if you've left the shelf meanwhile: a shared read is never lost
                Store.put(app, kept)
                // A read shared again: what Zibaldone kept from it goes back onto its pages
                val back = runCatching { Zibaldone.welcomeBack(app, kept) }.getOrDefault(0)
                Nightstand.refresh(app)
                if (!here) return@post
                say(when {
                    r.teaser -> teaserNote(url, a.words)
                    back > 0 -> "Saved: ${a.title}. Its $back passage${if (back == 1) "" else "s"} from Zibaldone ${if (back == 1) "is" else "are"} back on its pages."
                    else -> "Saved: ${a.title}."
                })
                fill()
                if (!r.teaser) ReaderActivity.open(this, kept.id)
            }
        }
    }

    /** One fetch at a time. A fetch under way when the shelf closes is let finish, so its read is kept. */
    private val fetcher = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val here get() = !isFinishing && !isDestroyed

    override fun onDestroy() { fetcher.shutdown(); super.onDestroy() }

    /** The jackets side by side (emulator walk), into files/jackets-<which>.png. */
    private fun jacketSheets() {
        val a = Store.all(this).firstOrNull { it.url == SAMPLE_URL } ?: return
        val long = a.copy(title = "The quiet engineering behind the longest tunnel under the Alps", byline = "By Francesca Bianchi", site = "The Athletic", progress = .4f)
        val bare = a.copy(title = "On rain", byline = "", site = "", progress = 0f)
        val was = Kit.dark
        for ((name, read, night) in listOf(Triple("day", a, false), Triple("long", long, true), Triple("bare", bare, false))) {
            Kit.dark = night
            val w = 720; val h = 1680; val k = .5f; val cols = 6; val rows = (Jacket.names.size + cols - 1) / cols
            val b = Bitmap.createBitmap((w * k * cols).toInt(), (h * k * rows).toInt(), Bitmap.Config.ARGB_8888)
            val one = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(b).apply { scale(k, k) }
            for (s in Jacket.names.indices) {
                Jacket.draw(Canvas(one), w, h, read, this, s)
                c.drawBitmap(one, (s % cols) * w.toFloat(), (s / cols) * h.toFloat(), Paint(Paint.FILTER_BITMAP_FLAG))
            }
            java.io.File(filesDir, "jackets-$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        Kit.dark = was
    }

    private fun teaserNote(url: String, words: Int): String {
        val site = Accounts.siteFor(url)
        return when {
            site != null && !Accounts.signedIn(site) -> "Saved, but only $words words came through: ${site.name.substringBefore(" ·")} shows the rest to subscribers. Sign in below, then tap the read on the shelf."
            Accounts.signedInFor(this, url) -> "Saved, but only $words words came through even signed in: this one may need a subscription the account doesn't have."
            else -> "Saved, but only $words words came through: the site shows the rest to subscribers. If you have one, sign in below (Another site), then tap the read on the shelf."
        }
    }

    private fun fillAccounts() {
        accounts.removeAllViews()
        val card = Card(this)
        for (s in Accounts.sites) {
            val on = Accounts.signedIn(s)
            card.row(Row(this, s.name, if (on) "Signed in · hold to sign out" else "${s.note} · tap to sign in", null) {
                SignInActivity.open(this, site = s.key)
            }.apply {
                setOnLongClickListener {
                    if (on) Sheet.show(this@MainActivity, s.name, action = "Sign out" to { sh: Sheet -> Accounts.signOut(s); sh.dismiss(); fillAccounts() }) { sh ->
                        sh.body.addView(text("Sign out of ${s.name.substringBefore(" ·")} in Dorso? Reads already on the shelf stay.", 14.5f, Kit.MUTED))
                    }
                    true
                }
            })
        }
        for (h in Accounts.others(this).sorted()) {
            card.row(Row(this, h, "Signed in · hold to sign out", null) { SignInActivity.open(this, url = "https://$h/") }.apply {
                setOnLongClickListener {
                    Sheet.show(this@MainActivity, h, action = "Sign out" to { sh: Sheet -> Accounts.signOutOther(this@MainActivity, h); sh.dismiss(); fillAccounts() }) { sh ->
                        sh.body.addView(text("Sign out of $h in Dorso?", 14.5f, Kit.MUTED))
                    }
                    true
                }
            })
        }
        card.row(Row(this, "Another site", "Any site you subscribe to", null) { SignInActivity.open(this) })
        accounts.addView(card)
    }

    /** Reading (type size, tap to turn) and The page (paper, sound): the book reads them as it opens. */
    private fun fillOptions() {
        Stock.load(this)
        reading.removeAllViews()
        val r = Card(this)
        r.row(Row(this, "Type size", Options.typeLabel(Options.typeStep(this)) + " · A− and A+ on the trim too", Options.stepper(this) { d ->
            Options.setTypeStep(this, Options.typeStep(this) + d); fillOptions()
        }))
        r.row(Row(this, "Tap to turn", Options.TAP_TURN_NOTE, Toggle(this, Options.tapTurns(this)) { on -> Options.setTapTurns(this, on) }))
        reading.addView(r)

        page.removeAllViews()
        val p = Card(this)
        p.row(Row(this, "Paper", Stock.tone.title + " · " + Stock.tone.detail, null) { Options.paper(this) { fillOptions() } })
        p.row(Row(this, "Sound of the pages", Options.SOUND_NOTE, Toggle(this, Options.sound(this)) { on -> Options.setSound(this, on) }))
        page.addView(p)
    }

    private fun say(s: String) { note.text = s; note.visibility = View.VISIBLE }

    private fun fill() {
        shelf.removeAllViews()
        val reads = Store.all(this)
        val card = Card(this)
        // Zibaldone (17 Dec 2026): the commonplace book stands first on the shelf, always
        card.row(Row(this, Zibaldone.TITLE, Zibaldone.summary(this), Zibaldone.Spine(this)) { ReaderActivity.open(this, Zibaldone.ID) }.apply {
            contentDescription = "Zibaldone, your commonplace book. " + Zibaldone.summary(this@MainActivity)
        })
        if (reads.isEmpty()) {
            shelf.addView(card)
            shelf.addView(text("No reads yet.", 14f, Kit.MUTED).apply { setPadding(px(4), px(10), 0, px(6)) })
            return
        }
        for (a in reads) {
            val preview = a.url.startsWith("http") && a.words < 350
            val where = when {
                preview -> if (Accounts.signedInFor(this, a.url)) "preview · tap to fetch in full" else "preview only"
                a.progress >= .99f -> "finished"
                a.progress > 0f -> "${(a.progress * 100).toInt()}% read"
                else -> "not started"
            }
            val sub = listOf(a.site, "${a.minutes} min", where).filter { it.isNotBlank() }.joinToString(" · ")
            card.row(Row(this, a.title, sub, null) {
                if (preview && Accounts.signedInFor(this, a.url)) fetch(a.url, a) else ReaderActivity.open(this, a.id)
            }.apply {
                setOnLongClickListener { remove(a); true }
            })
        }
        shelf.addView(card)
    }

    private fun remove(a: Article) {
        Sheet.show(this, a.title, action = "Remove" to { s: Sheet -> Store.remove(this, a.id); s.dismiss(); fill() }) { s ->
            // Its marked passages stay in Zibaldone (17 Dec 2026)
            runCatching { Zibaldone.sync(this, a) }
            val n = Zibaldone.all(this).count { it.read == a.id && !it.gone }
            s.body.addView(text(if (n == 0) "Take this read off the shelf? Your place in it goes too."
                else "Take this read off the shelf? Your place in it goes, but its $n marked passage${if (n == 1) " stays" else "s stay"} in Zibaldone.", 14.5f, Kit.MUTED))
        }
    }

    companion object {
        const val SAMPLE_URL = "dorso://sample"
        /** What a read's id may look like: it names a file, and can arrive from another app. */
        private val VALID_ID = Regex("^[A-Za-z0-9_-]{1,64}$")
        /** The sample's edition: a higher number replaces the copy on the shelf (2: with plates). */
        const val SAMPLE_V = 2
        val DOCTRINE_NOTES = listOf(
            "One sheet" to "The spread is one sheet folded at the spine: a turn carries both pages together, and the arriving page follows the leaving one a little behind.",
            "Turning fast" to "Turn quickly and the running heads and page numbers fall away, leaving only the text; they return when you stop.",
            "No toolbar" to "No toolbar. Pull the ribbon at the head of the spine, or tap the top of a page, for type size, paper, marks and settings; tap the spine to close the book.",
            "Zibaldone" to "Every passage you highlight or underline is copied into Zibaldone, the commonplace book first on the shelf, with where it came from. Tap a passage there to open it at its line, share it with its source, or take it out. Taking a read off the shelf keeps its passages; share the link again and they go back onto its pages.",
            "Every shape" to "One page on the upright cover; two short pages on the turned cover; one page each side of the crease when open, the gutter wider than the crease and the camera hole kept clear.",
        )
    }
}

/** How it works (30 Nov 2026): a folded card of plain notes, near the top of the page. */
fun android.content.Context.howItWorks(sub: String, notes: List<Pair<String, String>>): android.view.View =
    com.cerniera.kit.Fold(this, "How it works", sub).apply {
        val ctx = this@howItWorks
        notes.forEachIndexed { i, (name, words) ->
            body.addView(ctx.text(name, 15f, Kit.INK, 500), android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.px(if (i == 0) 2 else 14) })
            body.addView(ctx.text(words, 13.5f, Kit.MUTED, 400), android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.px(3) })
        }
    }
