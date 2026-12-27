package com.newseditor.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlaySettings
import kotlin.math.max
import kotlin.math.min

/** স্পিচ ফুটেজে বক্তার নাম/পদবি (লোয়ার-থার্ড) দেখানোর সময়সীমা। startUs/endUs = পুরো ভিডিওর সময় */
data class LowerThirdSeg(val startUs: Long, val endUs: Long, val name: String, val role: String)

private fun easeOut(p: Float): Float {
    val q = 1f - max(0f, min(1f, p))
    return 1f - q * q * q
}

object LowerThirdDraw {
    private const val INTRO = 450_000L
    private const val OUTRO = 350_000L

    /** relUs = এই লোয়ার-থার্ড শুরুর পর কত সময় গেছে, lenUs = মোট সময় */
    fun progress(relUs: Long, lenUs: Long): Float = when {
        relUs < INTRO -> relUs / INTRO.toFloat()
        relUs > lenUs - OUTRO -> max(0f, (lenUs - relUs) / OUTRO.toFloat())
        else -> 1f
    }

    fun draw(
        ctx: Context, c: Canvas, w: Int, h: Int, name: String, role: String, p: Float,
        leftFrac: Float = 0.05f, bottomFrac: Float = 0.80f, scale: Float = 1f,
    ) {
        val n = name.trim()
        val r = role.trim()
        if (n.isEmpty() && r.isEmpty()) return
        val tf = ResourcesCompat.getFont(ctx, R.font.notoserifbengali_black) ?: Typeface.DEFAULT_BOLD
        val sc = scale.coerceIn(0.4f, 2.5f)
        val left = w * leftFrac.coerceIn(0f, 0.95f)
        val bottom = h * bottomFrac.coerceIn(0.1f, 0.98f)
        val nameH = h * 0.085f * sc
        val roleH = h * 0.055f * sc
        val pad = h * 0.025f * sc
        val maxW = (w * 0.97f - left).coerceAtLeast(w * 0.2f)

        val namePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = tf; color = Color.WHITE; textSize = nameH * 0.62f }
        val rolePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = tf; color = 0xFF14213D.toInt(); textSize = roleH * 0.62f }
        while (n.isNotEmpty() && namePaint.measureText(n) + pad * 2 > maxW && namePaint.textSize > 10f) namePaint.textSize *= 0.93f
        while (r.isNotEmpty() && rolePaint.measureText(r) + pad * 2 > maxW && rolePaint.textSize > 8f) rolePaint.textSize *= 0.93f

        val nw = if (n.isNotEmpty()) namePaint.measureText(n) + pad * 2 else 0f
        val rw = if (r.isNotEmpty()) rolePaint.measureText(r) + pad * 2 else 0f
        val barW = max(max(nw, rw), w * 0.22f)

        val slide = -(1f - easeOut(p)) * (barW + left + pad)
        c.save()
        c.translate(slide, 0f)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        var y = bottom
        if (r.isNotEmpty()) {
            val top = y - roleH
            fill.color = 0xF2F1F3F6.toInt()
            c.drawRect(RectF(left, top, left + barW, y), fill)
            c.drawText(r, left + pad, top + roleH / 2f - (rolePaint.ascent() + rolePaint.descent()) / 2f, rolePaint)
            y = top
        }
        if (n.isNotEmpty()) {
            val top = y - nameH
            fill.color = 0xF20B2545.toInt()
            c.drawRect(RectF(left, top, left + barW, y), fill)
            fill.color = 0xFFF2B705.toInt()
            c.drawRect(RectF(left, top, left + h * 0.010f * sc, y), fill)
            c.drawText(n, left + pad, top + nameH / 2f - (namePaint.ascent() + namePaint.descent()) / 2f, namePaint)
        }
        c.restore()
    }
}

/** স্পিচ ফুটেজের ওপর অ্যানিমেটেড নাম/পদবি বার */
@UnstableApi
class LowerThirdOverlay(
    private val ctx: Context,
    private val w: Int,
    private val h: Int,
    private val segs: List<LowerThirdSeg>,
) : BitmapOverlay() {
    private val a = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    private val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    private var last: Bitmap? = null
    private var lastKey = Long.MIN_VALUE
    private val settings = OverlaySettings.Builder().build()

    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings = settings

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val idx = segs.indexOfFirst { presentationTimeUs >= it.startUs && presentationTimeUs < it.endUs }
        val key: Long
        var rel = 0L
        var len = 0L
        if (idx < 0) {
            key = -2L
        } else {
            val s = segs[idx]
            rel = presentationTimeUs - s.startUs
            len = s.endUs - s.startUs
            val animating = rel < 450_000L || rel > len - 350_000L
            key = idx * 100_000L + if (animating) rel / 33_333L + 1 else 0L
        }
        val cached = last
        if (cached != null && key == lastKey) return cached
        val target = if (cached === a) b else a
        target.eraseColor(Color.TRANSPARENT)
        if (idx >= 0) {
            val s = segs[idx]
            LowerThirdDraw.draw(ctx, Canvas(target), w, h, s.name, s.role, LowerThirdDraw.progress(rel, len))
        }
        last = target
        lastKey = key
        return target
    }
}
