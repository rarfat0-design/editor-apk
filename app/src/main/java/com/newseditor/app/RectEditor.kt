package com.newseditor.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

private enum class Grab { NONE, MOVE, TL, TR, BL, BR, L, R, T, B }

/**
 * ছবির ওপর বসানো বক্স: কোণা/পাশের হ্যান্ডেল টেনে সাইজ বদলানো যায়, ভেতরে টেনে সরানো যায়।
 * rect = 0..1 ভগ্নাংশ। aspectLock != null হলে (প্রস্থ÷উচ্চতা, আসল পিক্সেলে) শুধু কোণা দিয়ে অনুপাত ঠিক রেখে সাইজ বদলায়।
 * [fullAspect] = যে জায়গার ওপর বসেছে তার আসল পিক্সেল অনুপাত (প্রস্থ÷উচ্চতা); না দিলে বক্সের মাপ থেকেই ধরা হয়।
 */
@Composable
internal fun RectEditor(
    rect: Crop,
    aspectLock: Float?,
    onChange: (Crop) -> Unit,
    modifier: Modifier = Modifier,
    fullAspect: Float? = null,
    minSize: Float = 0.05f,
) {
    val density = LocalDensity.current
    val hit = with(density) { 30.dp.toPx() }
    val hr = with(density) { 7.dp.toPx() }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val rectNow by rememberUpdatedState(rect)
    val lockNow by rememberUpdatedState(aspectLock)
    val cb by rememberUpdatedState(onChange)
    var grab by remember { mutableStateOf(Grab.NONE) }
    var cur by remember { mutableStateOf(rect) }

    fun hitTest(o: Offset, r: Crop, lock: Boolean): Grab {
        val w = size.width.toFloat()
        val h = size.height.toFloat()
        val l = r.l * w; val rr = r.r * w; val t = r.t * h; val b = r.b * h
        fun near(x: Float, y: Float) = hypot(o.x - x, o.y - y) <= hit
        when {
            near(l, t) -> return Grab.TL
            near(rr, t) -> return Grab.TR
            near(l, b) -> return Grab.BL
            near(rr, b) -> return Grab.BR
        }
        if (!lock) {
            val inY = o.y in (t - hit)..(b + hit)
            val inX = o.x in (l - hit)..(rr + hit)
            if (inY && kotlin.math.abs(o.x - l) <= hit) return Grab.L
            if (inY && kotlin.math.abs(o.x - rr) <= hit) return Grab.R
            if (inX && kotlin.math.abs(o.y - t) <= hit) return Grab.T
            if (inX && kotlin.math.abs(o.y - b) <= hit) return Grab.B
        }
        if (o.x in l..rr && o.y in t..b) return Grab.MOVE
        return Grab.NONE
    }

    fun applyDrag(g: Grab, d: Offset): Crop {
        val w = size.width.toFloat()
        val h = size.height.toFloat()
        val dx = d.x / w
        val dy = d.y / h
        val c = cur
        val lock = lockNow
        if (g == Grab.MOVE) {
            val cw = c.r - c.l
            val ch = c.b - c.t
            val l = (c.l + dx).coerceIn(0f, 1f - cw)
            val t = (c.t + dy).coerceIn(0f, 1f - ch)
            return Crop(l, t, l + cw, t + ch)
        }
        if (lock != null) {
            val fa = fullAspect ?: (w / h)
            val k = fa / lock // উচ্চতা = প্রস্থ × k  (ভগ্নাংশে)
            val sx = if (g == Grab.TL || g == Grab.BL) -1 else 1
            val sy = if (g == Grab.TL || g == Grab.TR) -1 else 1
            val ax = if (sx > 0) c.l else c.r
            val ay = if (sy > 0) c.t else c.b
            val px = (if (sx > 0) c.r else c.l) + dx
            var nw = (sx * (px - ax))
            val py = (if (sy > 0) c.b else c.t) + dy
            val nh = sy * (py - ay)
            nw = max(nw, nh / k)
            val availW = if (sx > 0) 1f - ax else ax
            val availH = if (sy > 0) 1f - ay else ay
            nw = min(nw, min(availW, availH / k)).coerceAtLeast(minSize)
            val nhh = nw * k
            val l = if (sx > 0) ax else ax - nw
            val t = if (sy > 0) ay else ay - nhh
            return Crop(l, t, l + nw, t + nhh)
        }
        var l = c.l; var t = c.t; var r = c.r; var b = c.b
        if (g == Grab.TL || g == Grab.BL || g == Grab.L) l = (l + dx).coerceIn(0f, r - minSize)
        if (g == Grab.TR || g == Grab.BR || g == Grab.R) r = (r + dx).coerceIn(l + minSize, 1f)
        if (g == Grab.TL || g == Grab.TR || g == Grab.T) t = (t + dy).coerceIn(0f, b - minSize)
        if (g == Grab.BL || g == Grab.BR || g == Grab.B) b = (b + dy).coerceIn(t + minSize, 1f)
        return Crop(l, t, r, b)
    }

    Box(
        modifier
            .fillMaxSize()
            .onSizeChanged { size = it }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { o ->
                        cur = rectNow
                        grab = hitTest(o, cur, lockNow != null)
                    },
                    onDrag = { change, d ->
                        if (grab != Grab.NONE && size.width > 0) {
                            change.consume()
                            cur = applyDrag(grab, d)
                            cb(cur)
                        }
                    },
                    onDragEnd = { grab = Grab.NONE },
                    onDragCancel = { grab = Grab.NONE },
                )
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = this.size.width
            val h = this.size.height
            val l = rect.l * w; val r = rect.r * w; val t = rect.t * h; val b = rect.b * h
            val dim = Color(0x99000000)
            drawRect(dim, Offset(0f, 0f), Size(w, t))
            drawRect(dim, Offset(0f, b), Size(w, h - b))
            drawRect(dim, Offset(0f, t), Size(l, b - t))
            drawRect(dim, Offset(r, t), Size(w - r, b - t))
            // তিন ভাগের গ্রিড
            val grid = Color(0x88FFFFFF)
            for (i in 1..2) {
                drawLine(grid, Offset(l + (r - l) * i / 3f, t), Offset(l + (r - l) * i / 3f, b), 1.5f)
                drawLine(grid, Offset(l, t + (b - t) * i / 3f), Offset(r, t + (b - t) * i / 3f), 1.5f)
            }
            drawRect(Color(0xFF00E5FF), Offset(l, t), Size(r - l, b - t), style = Stroke(width = 3f))
            // হ্যান্ডেল
            fun knob(x: Float, y: Float, big: Boolean) {
                val s = if (big) hr else hr * 0.75f
                drawRect(Color.White, Offset(x - s, y - s), Size(s * 2, s * 2))
                drawRect(Color(0xFF00E5FF), Offset(x - s, y - s), Size(s * 2, s * 2), style = Stroke(width = 2f))
            }
            knob(l, t, true); knob(r, t, true); knob(l, b, true); knob(r, b, true)
            if (aspectLock == null) {
                knob((l + r) / 2, t, false); knob((l + r) / 2, b, false)
                knob(l, (t + b) / 2, false); knob(r, (t + b) / 2, false)
            }
        }
    }
}
