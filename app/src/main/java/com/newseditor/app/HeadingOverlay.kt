package com.newseditor.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.res.ResourcesCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlaySettings
import kotlin.math.max
import kotlin.math.min

private object DesignCache {
    private var path: String? = null
    private var bmp: Bitmap? = null
    private var cachedTargetW = 0

    @Synchronized
    fun get(p: String, targetW: Int): Bitmap? {
        if (p == path && bmp != null && cachedTargetW >= targetW) return bmp
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(p, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= targetW) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        bmp = BitmapFactory.decodeFile(p, opts)
        path = p
        cachedTargetW = targetW
        return bmp
    }
}

internal fun tbSize(w: Int, h: Int, tb: TextBoxStyle): Float =
    (if (w > h) h * 0.9f else w.toFloat()) * 0.072f * tb.sizeMul
internal fun tbBottomFrac(w: Int, h: Int): Float = if (w > h * 1.2f) 0.085f else if (w >= h * 0.9f) 0.09f else 0.165f
internal fun tbMaxW(w: Int, h: Int, tb: TextBoxStyle): Float =
    (w * (if (w > h * 1.2f) 0.56f else 0.83f) * tb.widthMul).coerceIn(w * 0.2f, w * 0.96f)

private fun clamp01(v: Float) = max(0f, min(1f, v))
private fun easeOut(p: Float): Float { val q = 1f - clamp01(p); return 1f - q * q * q }
private fun easeOutBack(p: Float): Float {
    val q = clamp01(p) - 1f
    return 1f + 2.70158f * q * q * q + 1.70158f * q * q
}

/**
 * প্রিসেট ছবি + অ্যানিমেটেড হেডিং, ভিডিওর ওপর বসানোর ট্রান্সপারেন্ট ওভারলে।
 * ওভারলের মাপ = আউটপুট ফ্রেমের মাপ। ছবি ফ্রেমের নিচে-মাঝে বসে (প্রস্থ অনুযায়ী ফিট)।
 */
@UnstableApi
class HeadingOverlay(
    ctx: Context,
    private val w: Int,
    private val h: Int,
    private val segs: List<Segment>,
    private val preset: Variant,
    /** এর পর (যেমন আউট্রোর সময়) প্রিসেটের ছবি/হেডিং কিছুই দেখায় না */
    private val endUs: Long = Long.MAX_VALUE,
) : BitmapOverlay() {

    private val bmpA = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    private val bmpB = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    private var last: Bitmap? = null
    private var lastKey = Long.MIN_VALUE

    private val design: Bitmap? = if (preset.imagePath.isEmpty()) null else DesignCache.get(preset.imagePath, w)
    private val typeface: Typeface =
        ResourcesCompat.getFont(ctx, R.font.notoserifbengali_black) ?: Typeface.DEFAULT_BOLD
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val dst = RectF()
    private val box = RectF()
    private val layoutCache = HashMap<String, StaticLayout>()
    private val settings = OverlaySettings.Builder().build()
    private val blank = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)

    init {
        var scale = w.toFloat() / preset.imgW
        if (preset.imgH * scale > h) scale = h.toFloat() / preset.imgH
        val dw = preset.imgW * scale
        val dh = preset.imgH * scale
        val l = (w - dw) / 2f
        dst.set(l, h - dh, l + dw, h.toFloat())
        box.set(
            dst.left + (preset.left + preset.offX) * dst.width(),
            dst.top + (preset.top + preset.offY) * dst.height(),
            dst.left + (preset.right + preset.offX) * dst.width(),
            dst.top + (preset.bottom + preset.offY) * dst.height(),
        )
    }

    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings = settings

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val t = presentationTimeUs
        if (t >= endUs) return blank
        val idx = segs.indexOfFirst { t >= it.startUs && t < it.endUs }
        val seg = if (idx >= 0) segs[idx] else null
        var rel = 0L
        val key: Long
        if (seg == null) {
            key = -2L
        } else {
            rel = t - seg.startUs
            val len = seg.endUs - seg.startUs
            val animating = rel < introDur(seg.text.length, len) || rel > len - outroDur(len)
            key = idx * 100_000L + if (animating) rel / 33_333L + 1 else 0L
        }
        val cached = last
        if (cached != null && key == lastKey) return cached
        val target = if (cached === bmpA) bmpB else bmpA
        drawFrame(Canvas(target), seg, rel)
        last = target
        lastKey = key
        return target
    }

    private fun introDur(chars: Int, len: Long): Long =
        if (preset.anim == HeadingAnim.TYPEWRITER)
            (chars * 55_000L).coerceIn(700_000L, max(700_000L, len / 2))
        else min(600_000L, len / 4)

    private fun outroDur(len: Long): Long = min(450_000L, len / 5)

    private fun buildLayout(text: String, size: Float, bw: Int): StaticLayout {
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = this@HeadingOverlay.typeface
            color = preset.textColor
            textSize = size
            if (preset.shadow) setShadowLayer(size * 0.06f, 0f, size * 0.04f, 0xCC000000.toInt())
        }
        return StaticLayout.Builder.obtain(text, 0, text.length, tp, bw)
            .setAlignment(
                when (preset.align) {
                    ALIGN_LEFT -> Layout.Alignment.ALIGN_NORMAL
                    ALIGN_RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
                    else -> Layout.Alignment.ALIGN_CENTER
                },
            )
            .setLineSpacing(0f, 1.08f)
            .setIncludePad(false)
            .build()
    }

    /** একটা লেখা বক্সে পুরোটা ধরে এমন সর্বোচ্চ ফন্ট সাইজ */
    private fun fitSize(text: String): Float {
        val bw = box.width().toInt().coerceAtLeast(10)
        val bh = box.height().toInt().coerceAtLeast(10)
        var size = bh * 0.8f
        while (size > 12f) {
            if (buildLayout(text, size, bw).height <= bh) break
            size *= 0.93f
        }
        return size
    }

    /** সব হেডিংয়ে একই ফন্ট সাইজ: সবচেয়ে লম্বা হেডিং যে সাইজে মানায় সেটাই সবার সাইজ */
    private val commonSize: Float by lazy {
        val texts = segs.map { it.text }.filter { it.isNotBlank() }.distinct()
        if (texts.isEmpty()) box.height() * 0.8f else texts.minOf { fitSize(it) }
    }

    private fun layoutFor(text: String): StaticLayout {
        layoutCache[text]?.let { return it }
        val layout = buildLayout(text, commonSize, box.width().toInt().coerceAtLeast(10))
        layoutCache[text] = layout
        return layout
    }

    private fun drawFrame(c: Canvas, seg: Segment?, rel: Long) {
        c.drawColor(0, PorterDuff.Mode.CLEAR)
        preset.tb?.let {
            design?.let { d -> c.drawBitmap(d, null, dst, paint) }
            drawTextBox(c, it, seg, rel)
            return
        }
        design?.let { c.drawBitmap(it, null, dst, paint) }
        if (seg == null) return

        val len = seg.endUs - seg.startUs
        val inD = introDur(seg.text.length, len).coerceAtLeast(1)
        val outD = outroDur(len).coerceAtLeast(1)
        val p = clamp01(rel.toFloat() / inD)
        val o = clamp01((len - rel).toFloat() / outD)
        val layout = layoutFor(seg.text)
        val bw = box.width()
        val bh = box.height()
        val oy = box.top + (bh - layout.height) / 2f
        val pad = 40f

        var alpha = 1f
        var tx = 0f
        var ty = 0f
        var scale = 1f
        var reveal = 1f

        val save = c.save()
        when (preset.anim) {
            HeadingAnim.FADE -> alpha = min(easeOut(p), o)
            HeadingAnim.SLIDE_UP -> {
                c.clipRect(box.left - pad, box.top, box.right + pad, box.bottom)
                ty = (1f - easeOut(p)) * bh * 0.9f + (1f - o) * bh * 0.6f
                alpha = min(1f, p * 2f) * min(1f, o * 2f)
            }
            HeadingAnim.SLIDE_LEFT -> {
                c.clipRect(box.left, box.top - pad, box.right, box.bottom + pad)
                tx = -(1f - easeOut(p)) * bw - (1f - o) * bw
            }
            HeadingAnim.TYPEWRITER -> {
                reveal = p
                alpha = o
            }
            HeadingAnim.POP -> {
                scale = easeOutBack(p) * (0.9f + 0.1f * o)
                alpha = min(1f, p * 3f) * o
            }
            HeadingAnim.WIPE -> {
                val l = box.left + bw * (1f - o)
                val r = box.left + bw * easeOut(p)
                c.clipRect(l, box.top - pad, max(l, r), box.bottom + pad)
            }
        }
        if (alpha < 0.999f) {
            c.saveLayerAlpha(
                box.left - pad, box.top - pad, box.right + pad, box.bottom + pad,
                (clamp01(alpha) * 255).toInt(),
            )
        }
        if (scale != 1f) c.scale(scale, scale, box.centerX(), box.centerY())
        c.translate(box.left + tx, oy + ty)

        if (preset.anim == HeadingAnim.TYPEWRITER && reveal < 0.999f) {
            val total = layout.getLineEnd(layout.lineCount - 1).coerceAtLeast(1)
            val target = reveal * total
            for (i in 0 until layout.lineCount) {
                val ls = layout.getLineStart(i)
                val le = layout.getLineEnd(i)
                val frac = clamp01((target - ls) / max(1, le - ls))
                if (frac <= 0f) break
                val left = layout.getLineLeft(i)
                val right = layout.getLineRight(i)
                val clipR = if (frac >= 1f) bw + pad else left + (right - left) * frac
                val s2 = c.save()
                c.clipRect(left - pad, layout.getLineTop(i).toFloat() - pad, clipR, layout.getLineBottom(i).toFloat() + pad)
                layout.draw(c)
                c.restoreToCount(s2)
            }
        } else {
            layout.draw(c)
        }
        c.restoreToCount(save)
    }

    // ---------- টেক্সট বক্স স্টাইল ----------
    private val tbPaintCache = HashMap<String, StaticLayout>()

    private fun drawTextBox(c: Canvas, tb: TextBoxStyle, seg: Segment?, rel: Long) {
        if (seg == null || seg.text.isBlank()) return
        val len = seg.endUs - seg.startUs
        val p = clamp01(rel.toFloat() / introDur(seg.text.length, len).coerceAtLeast(1))
        val o = clamp01((len - rel).toFloat() / outroDur(len).coerceAtLeast(1))
        val alpha = min(easeOut(p), o)
        if (alpha <= 0.01f) return
        var size = tbSize(w, h, tb)
        val maxW = tbMaxW(w, h, tb)
        var padX = size * 0.55f
        var padY = size * 0.38f
        var layout = tbLayout(seg.text, size, (maxW - 2 * padX).toInt().coerceAtLeast(10), tb)
        // বেশি লম্বা লেখায় বক্স ফ্রেমের ৪০% এর বেশি হলে লেখা ছোট করি
        var guard = 0
        while (layout.height + 2 * padY > h * 0.4f && size > 14f && guard++ < 12) {
            size *= 0.92f; padX = size * 0.55f; padY = size * 0.38f
            layout = tbLayout(seg.text, size, (maxW - 2 * padX).toInt().coerceAtLeast(10), tb)
        }
        var widest = 0f
        for (i in 0 until layout.lineCount) widest = max(widest, layout.getLineRight(i) - layout.getLineLeft(i))
        val bw = min(maxW, widest + 2 * padX)
        val bh = layout.height + 2 * padY
        val margin = w * (if (w > h * 1.2f) 0.04f else 0.047f)
        val left = when (preset.align) {
            ALIGN_CENTER -> (w - bw) / 2f
            ALIGN_RIGHT -> w - margin - bw
            else -> margin
        } + preset.offX * w
        val bottom = h * (1f - tbBottomFrac(w, h) - tb.bottomShift) + preset.offY * h
        val top = bottom - bh
        val save = if (alpha < 0.999f) c.saveLayerAlpha(0f, 0f, w.toFloat(), h.toFloat(), (alpha * 255).toInt()) else c.save()
        val bg = Paint().apply {
            color = tb.bgColor
            this.alpha = (tb.bgAlpha.coerceIn(0f, 1f) * 255).toInt()
        }
        c.drawRect(left, top, left + bw, bottom, bg)
        c.translate(left + padX, top + padY)
        layout.draw(c)
        c.restoreToCount(save)
    }

    private fun tbLayout(text: String, size: Float, width: Int, tb: TextBoxStyle): StaticLayout {
        val key = "$size|$width|$text"
        tbPaintCache[key]?.let { return it }
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = if (tb.bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            color = tb.textColor
            textSize = size
        }
        val l = StaticLayout.Builder.obtain(text, 0, text.length, tp, width)
            .setAlignment(
                when (preset.align) {
                    ALIGN_CENTER -> Layout.Alignment.ALIGN_CENTER
                    ALIGN_RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
                    else -> Layout.Alignment.ALIGN_NORMAL
                },
            )
            .setLineSpacing(0f, 1.18f)
            .setIncludePad(false)
            .build()
        if (tbPaintCache.size > 40) tbPaintCache.clear()
        tbPaintCache[key] = l
        return l
    }
}
