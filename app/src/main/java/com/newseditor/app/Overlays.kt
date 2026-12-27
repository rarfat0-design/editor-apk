package com.newseditor.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.media.MediaMetadataRetriever
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlaySettings

/** ওভারলের ছবি/ভিডিও-ফ্রেম লোড (maxW পিক্সেল প্রস্থে ছোট করে)। ভিডিওর জন্য timeUs = ফাইলের ভেতরের সময় */
internal fun loadOverlayBitmap(ctx: Context, ov: OverlayClip, srcTimeUs: Long, maxW: Int): Bitmap? {
    return try {
        if (ov.isImage) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(ov.uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= maxW && bounds.outWidth > 0) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            ctx.contentResolver.openInputStream(ov.uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        } else {
            val mmr = MediaMetadataRetriever()
            try {
                mmr.setDataSource(ctx, ov.uri)
                val f = mmr.getFrameAtTime(srcTimeUs.coerceAtLeast(0L), MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                if (f != null && f.width > maxW) {
                    Bitmap.createScaledBitmap(f, maxW, (f.height * maxW.toFloat() / f.width).toInt().coerceAtLeast(1), true)
                } else f
            } finally {
                mmr.release()
            }
        }
    } catch (e: Throwable) {
        null
    }
}

/** এক্সপোর্টে সব ওভারলে (ছবি/ভিডিও) এক স্তরে বসায়। ভিডিও ওভারলে প্রায় ১৫ ফ্রেম/সেকেন্ডে ফ্রেম তোলে, অডিও বাদ। */
@UnstableApi
class OverlayLayer(
    private val ctx: Context,
    private val w: Int,
    private val h: Int,
    private val items: List<OverlayClip>,
    private val autoBottom: Float = 0.76f,
) : BitmapOverlay() {
    private val a = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    private val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    private var last: Bitmap? = null
    private var lastKey = Long.MIN_VALUE
    private val settings = OverlaySettings.Builder().build()
    private val stills = HashMap<Long, Bitmap?>()
    private val retrievers = HashMap<Long, MediaMetadataRetriever?>()
    private val frameCache = HashMap<Long, Pair<Long, Bitmap?>>()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings = settings

    private fun frameFor(ov: OverlayClip, t: Long): Bitmap? {
        val maxW = (ov.size * w).toInt().coerceIn(32, w)
        if (ov.isImage) {
            return stills.getOrPut(ov.id) { loadOverlayBitmap(ctx, ov, 0L, maxW) }
        }
        val bucket = (t - ov.startUs) / 66_666L
        val c = frameCache[ov.id]
        if (c != null && c.first == bucket) return c.second
        val r = retrievers.getOrPut(ov.id) {
            try { MediaMetadataRetriever().also { it.setDataSource(ctx, ov.uri) } } catch (e: Throwable) { null }
        }
        val srcT = (ov.trimStartUs + (t - ov.startUs)).coerceAtLeast(0L)
        val raw = try { r?.getFrameAtTime(srcT, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) } catch (e: Throwable) { null }
        val fixed = raw?.let {
            if (it.width > maxW) Bitmap.createScaledBitmap(it, maxW, (it.height * maxW.toFloat() / it.width).toInt().coerceAtLeast(1), true) else it
        }
        frameCache[ov.id] = bucket to fixed
        return fixed
    }

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val t = presentationTimeUs
        val active = items.filter { t >= it.startUs && t < it.endUs }
        var key = -2L
        if (active.isNotEmpty()) {
            key = 0L
            for (o in active) {
                val rel = t - o.startUs
                val part = when {
                    o.isLower -> if (rel < 450_000L || rel > o.lenUs - 350_000L) rel / 33_333L + 1 else 0L
                    o.isImage -> 0L
                    else -> rel / 66_666L
                }
                key = key * 31 + o.id + part
            }
            key = key and Long.MAX_VALUE
        }
        val cached = last
        if (cached != null && key == lastKey) return cached
        val target = if (cached === a) b else a
        target.eraseColor(Color.TRANSPARENT)
        if (active.isNotEmpty()) {
            val cv = Canvas(target)
            for (o in active.sortedBy { it.lane }) {
                if (o.isLower) {
                    val rel = t - o.startUs
                    LowerThirdDraw.draw(
                        ctx, cv, w, h, o.text1, o.text2, LowerThirdDraw.progress(rel, o.lenUs),
                        o.cx, if (o.cy < 0f) autoBottom else o.cy, o.size,
                    )
                    continue
                }
                val f = frameFor(o, t) ?: continue
                val dw = (o.size * w).coerceIn(8f, w.toFloat())
                val dh = dw * f.height / f.width
                val cx = o.cx * w
                val cy = o.cy * h
                val r = RectF(cx - dw / 2, cy - dh / 2, cx + dw / 2, cy + dh / 2)
                cv.drawBitmap(f, null, r, paint)
            }
        }
        last = target
        lastKey = key
        return target
    }

    fun closeRetrievers() {
        retrievers.values.forEach { runCatching { it?.release() } }
        retrievers.clear()
    }
}
