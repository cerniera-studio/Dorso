package com.cerniera.dorso

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import kotlin.random.Random

/**
 * The sound of a page going over: real recordings of book pages (Kenney's RPG Audio, CC0; see
 * tools/sound), a full turn and a quick flip, never the same one twice running, each at a slightly
 * different pitch, so a chapter of turns doesn't tick like a metronome. A quick turn is
 * quieter and higher, as a flicked page is. Silent when the phone is on silent or vibrate, or when
 * turned off on the trim.
 */
class Paper(context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val pool = SoundPool.Builder()
        .setMaxStreams(2)
        .setAudioAttributes(AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build())
        .build()
    private val takes = listOf(R.raw.leaf_1, R.raw.leaf_2).map { pool.load(context, it, 1) }
    private var last = -1
    var on = true

    fun turn(quick: Boolean) {
        if (!on || audio?.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        var i = Random.nextInt(takes.size)
        if (i == last) i = (i + 1) % takes.size
        last = i
        val volume = if (quick) .38f else .62f
        val rate = (if (quick) 1.12f else 1f) * (0.93f + Random.nextFloat() * .14f)
        pool.play(takes[i], volume, volume, 1, 0, rate)
    }

    /** The jacket opening: the same paper, heavier and slower, as a board cover is. */
    fun cover() {
        if (!on || audio?.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        pool.play(takes[Random.nextInt(takes.size)], .7f, .7f, 1, 0, .76f + Random.nextFloat() * .06f)
    }

    /** A corner folded or smoothed out: a short, high crinkle. */
    fun fold() {
        if (!on || audio?.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        pool.play(takes[Random.nextInt(takes.size)], .3f, .3f, 1, 0, 1.55f + Random.nextFloat() * .15f)
    }

    /**
     * A tissue turned (Tavole): glassine is light and crisp, so the same paper, much quieter, quicker
     * and higher, with no body to it.
     */
    fun tissue() {
        if (!on || audio?.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        pool.play(takes[Random.nextInt(takes.size)], .2f, .2f, 1, 0, 1.4f + Random.nextFloat() * .12f)
    }

    fun release() = pool.release()
}
