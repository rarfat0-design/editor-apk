package com.newseditor.app

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val MIN_DP_PER_SEC = 1.2f
private const val MAX_DP_PER_SEC = 400f

private val TICK_STEPS = floatArrayOf(0.1f, 0.25f, 0.5f, 1f, 2f, 5f, 10f, 15f, 30f, 60f, 120f, 300f, 600f, 1800f)

private fun tickLabel(sec: Float, step: Float): String {
    val m = (sec / 60).toInt()
    val s = sec - m * 60
    return if (step < 1f) "%d:%04.1f".format(m, s) else "%d:%02d".format(m, s.roundToInt())
}

/**
 * টাইমলাইন: দুই আঙুলে চিমটি কেটে জুম (মিনিট থেকে ০.১ সেকেন্ড পর্যন্ত), ওপরে সময়ের স্কেল (স্কেলে টেনে স্ক্রাব),
 * মাঝে ভিডিও ক্লিপ (সিলেক্ট করা ক্লিপ সরাসরি টেনে আগে-পিছে, দুই পাশের তীর টেনে ট্রিম),
 * নিচে ভয়েস লেন (ভয়েস টেনে সরানো, তীর টেনে ক্রপ)।
 */
@Composable
internal fun Timeline(
    clips: List<Clip>,
    sel: Int,
    headUs: Long,
    playing: Boolean,
    strips: Map<Uri, List<Bitmap>>,
    voices: List<VoiceClip>,
    selVoice: Int,
    onSeekGlobal: (Long) -> Unit,
    onSelect: (Int) -> Unit,
    onTrim: (Int, Long, Long) -> Unit,
    onMove: (Int, Int) -> Unit,
    onSelectVoice: (Int) -> Unit,
    onVoiceMove: (Int, Long) -> Unit,
    onVoiceTrim: (Int, Long, Long) -> Unit,
    extras: List<VoiceClip> = emptyList(),
    selExtra: Int = -1,
    onSelectExtra: (Int) -> Unit = {},
    onExtraMove: (Int, Long) -> Unit = { _, _ -> },
    onExtraTrim: (Int, Long, Long) -> Unit = { _, _, _ -> },
    overlays: List<OverlayClip> = emptyList(),
    selOverlay: Int = -1,
    onSelectOverlay: (Int) -> Unit = {},
    onOverlayMove: (Int, Long) -> Unit = { _, _ -> },
    onOverlayTrim: (Int, Long, Long) -> Unit = { _, _, _ -> },
    onAddFootage: () -> Unit = {},
    onAddOverlayImage: () -> Unit = {},
    onAddOverlayVideo: () -> Unit = {},
    onAddVoice: () -> Unit = {},
    onAddExtra: () -> Unit = {},
    onClearSelection: () -> Unit = {},
    onAddLower: () -> Unit = {},
    onCropClip: (Int) -> Unit = {},
    onTrimDialog: (Int) -> Unit = {},
) {
    val density = LocalDensity.current
    var dpPerSec by rememberSaveable { mutableFloatStateOf(26f) }
    val pxPerUs = with(density) { dpPerSec.dp.toPx() } / 1_000_000f
    val padPx = with(density) { 16.dp.toPx() }
    val scroll = rememberScrollState()
    var viewW by remember { mutableIntStateOf(0) }
    var pending by remember { mutableStateOf<Float?>(null) }

    val totalUs = clips.sumOf { it.effectiveUs }
    val voiceEnd = voices.maxOfOrNull { it.endUs } ?: 0L
    val extraEnd = extras.maxOfOrNull { it.endUs } ?: 0L
    val overlayEnd = overlays.maxOfOrNull { it.endUs } ?: 0L
    val spanUs = max(max(totalUs, voiceEnd), max(extraEnd, overlayEnd))
    val nOv = (overlays.maxOfOrNull { it.lane } ?: 0).plus(1).coerceIn(1, 3)
    val nEx = (extras.maxOfOrNull { it.lane } ?: 1).coerceIn(1, 3)
    val laneH = 36
    val ovTop = 20
    val vidTop = ovTop + nOv * laneH + 2
    val voiceTop = vidTop + 64 + 4
    val exTop = voiceTop + laneH + 2
    val boxH = exTop + nEx * laneH + 4

    // জুম: মাঝের সময়-বিন্দু স্থির রেখে
    fun setZoom(newDp: Float) {
        val nd = newDp.coerceIn(MIN_DP_PER_SEC, MAX_DP_PER_SEC)
        if (nd == dpPerSec) return
        val oldPx = with(density) { dpPerSec.dp.toPx() } / 1_000_000f
        val newPx = with(density) { nd.dp.toPx() } / 1_000_000f
        val centerUs = (scroll.value + viewW / 2f - padPx) / oldPx
        pending = padPx + centerUs * newPx - viewW / 2f
        dpPerSec = nd
    }
    val zoomNow by rememberUpdatedState<(Float) -> Unit>({ setZoom(it) })
    LaunchedEffect(dpPerSec) {
        pending?.let {
            withFrameNanos { }
            scroll.scrollTo(it.toInt().coerceAtLeast(0))
            pending = null
        }
    }
    LaunchedEffect(headUs, playing, pxPerUs) {
        if (playing) scroll.scrollTo((padPx + headUs * pxPerUs - viewW / 2f).toInt().coerceAtLeast(0))
    }

    val headX = padPx + headUs * pxPerUs
    val contentPx = padPx * 2 + spanUs * pxPerUs + viewW / 2f

    val seekNow by rememberUpdatedState(onSeekGlobal)
    val clearNow by rememberUpdatedState(onClearSelection)
    val pxNow by rememberUpdatedState(pxPerUs)

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("টাইমলাইন", color = Color.Gray, fontSize = 12.sp, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = { setZoom(dpPerSec / 1.6f) }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp)) { Text("−") }
            Text(
                if (dpPerSec >= 60f) "সেকেন্ড" else if (dpPerSec >= 8f) "৫ সেকেন্ড" else "মিনিট",
                color = Color.Gray, fontSize = 11.sp,
            )
            OutlinedButton(onClick = { setZoom(dpPerSec * 1.6f) }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp)) { Text("+") }
            OutlinedButton(
                onClick = {
                    if (spanUs > 0 && viewW > 0) {
                        val fit = (viewW - padPx * 3) / (spanUs / 1_000_000f)
                        setZoom(with(density) { fit.toDp().value })
                    }
                },
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp),
            ) { Text("সব দেখুন", fontSize = 12.sp) }
        }

        Row(Modifier.fillMaxWidth().height(boxH.dp).background(Color(0xFF141418), RoundedCornerShape(8.dp))) {
        // বাঁ পাশের স্থির "+" বাটন কলাম
        Box(Modifier.width(30.dp).fillMaxHeight()) {
            var ovMenu by remember { mutableStateOf(false) }
            Box(Modifier.padding(top = ovTop.dp, start = 2.dp)) {
                PlusBtn("🖼") { ovMenu = true }
                androidx.compose.material3.DropdownMenu(expanded = ovMenu, onDismissRequest = { ovMenu = false }) {
                    androidx.compose.material3.DropdownMenuItem(text = { Text("🖼 ছবি ওভারলে") }, onClick = { ovMenu = false; onAddOverlayImage() })
                    androidx.compose.material3.DropdownMenuItem(text = { Text("🎞 ভিডিও ওভারলে") }, onClick = { ovMenu = false; onAddOverlayVideo() })
                    androidx.compose.material3.DropdownMenuItem(text = { Text("🏷 লোয়ার থার্ড (নাম/পদবি)") }, onClick = { ovMenu = false; onAddLower() })
                }
            }
            Box(Modifier.padding(top = (vidTop + 16).dp, start = 2.dp)) { PlusBtn("+") { onAddFootage() } }
            Box(Modifier.padding(top = voiceTop.dp, start = 2.dp)) { PlusBtn("🎙") { onAddVoice() } }
            Box(Modifier.padding(top = exTop.dp, start = 2.dp)) { PlusBtn("🎵") { onAddExtra() } }
        }
        Box(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .onSizeChanged { viewW = it.width }
                .pointerInput(Unit) {
                    // দুই আঙুলে চিমটি = জুম
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        do {
                            val ev = awaitPointerEvent(PointerEventPass.Initial)
                            if (ev.changes.size >= 2 && ev.changes.all { it.pressed }) {
                                val z = ev.calculateZoom()
                                if (z > 0f && z != 1f) zoomNow(dpPerSec * z)
                                ev.changes.forEach { it.consume() }
                            }
                        } while (ev.changes.any { it.pressed })
                    }
                }
                .horizontalScroll(scroll),
        ) {
            Box(
                Modifier.width(with(density) { contentPx.toDp() }).fillMaxHeight()
                    .pointerInput(Unit) { detectTapGestures(onTap = { clearNow() }) },
            ) {
                // ---------- সময়ের স্কেল ----------
                val step = TICK_STEPS.firstOrNull { it * dpPerSec >= 54f } ?: TICK_STEPS.last()
                Box(
                    Modifier
                        .height(18.dp)
                        .fillMaxWidth()
                        .pointerInput(Unit) {
                            detectTapGestures(onTap = { o -> seekNow(((o.x - padPx) / pxNow).toLong().coerceAtLeast(0L)) })
                        }
                        .pointerInput(Unit) {
                            detectHorizontalDragGestures { ch, _ ->
                                ch.consume()
                                seekNow(((ch.position.x - padPx) / pxNow).toLong().coerceAtLeast(0L))
                            }
                        },
                ) {
                    val count = (spanUs / 1_000_000f / step).toInt() + 2
                    for (k in 0..min(count, 600)) {
                        val sec = k * step
                        Text(
                            tickLabel(sec, step),
                            color = Color(0xFF9A9AA5),
                            fontSize = 9.sp,
                            modifier = Modifier.offset { IntOffset((padPx + sec * 1_000_000f * pxPerUs).roundToInt() + 3, 0) },
                        )
                    }
                }
                // ---------- ওভারলে লেন ----------
                for (ln in 0 until nOv) {
                    Box(Modifier.padding(top = (ovTop + ln * laneH).dp).fillMaxWidth().height(34.dp)) {
                        if (ln == 0 && overlays.isEmpty()) {
                            Text(
                                "ওভারলে লেন (বাঁয়ের 🖼 চেপে ছবি/ভিডিও বসান)",
                                color = Color(0xFF5A5A66), fontSize = 10.sp,
                                modifier = Modifier.offset { IntOffset(padPx.roundToInt(), 8) },
                            )
                        }
                        overlays.forEachIndexed { i, o ->
                            if (o.lane == ln) key(o.id) {
                                LaneBlock(
                                    startUs = o.startUs, lenUs = o.lenUs,
                                    label = if (o.isLower) "🏷 " + o.text1.ifBlank { "লোয়ার থার্ড" } else (if (o.isImage) "🖼 " else "🎞 ") + o.name,
                                    color = if (o.isLower) (if (i == selOverlay) Color(0xFF42A5F5) else Color(0xFF1565C0))
                                    else if (i == selOverlay) Color(0xFFAB47BC) else Color(0xFF7B1FA2),
                                    selected = i == selOverlay, pxPerUs = pxPerUs, padPx = padPx,
                                    onSelect = { onSelectOverlay(i) }, onMove = { st -> onOverlayMove(i, st) },
                                    onTrim = { dl, dr -> onOverlayTrim(i, dl, dr) },
                                )
                            }
                        }
                    }
                }
                // ---------- ভিডিও লেন ----------
                Row(Modifier.padding(top = vidTop.dp).offset { IntOffset(padPx.roundToInt(), 0) }) {
                    clips.forEachIndexed { i, c ->
                        key(c.id) {
                            ClipBlock(
                                index = i,
                                count = clips.size,
                                clip = c,
                                selected = i == sel,
                                widthPx = max(3f, c.effectiveUs * pxPerUs),
                                pxPerUs = pxPerUs,
                                frames = strips[c.uri],
                                neighborW = { j -> if (j in clips.indices) max(3f, clips[j].effectiveUs * pxPerUs) else 0f },
                                onTap = { x ->
                                    val start = clips.take(i).sumOf { it.effectiveUs }
                                    onSeekGlobal(start + (x / pxPerUs).toLong().coerceIn(0L, c.effectiveUs))
                                },
                                onSelect = { onSelect(i) },
                                onTrim = { s, e -> onTrim(i, s, e) },
                                onMove = { d -> onMove(i, d) },
                                onCrop = { onCropClip(i) },
                                onTrimDialog = { onTrimDialog(i) },
                            )
                        }
                    }
                }
                // ---------- ভয়েস লেন ----------
                Box(Modifier.padding(top = voiceTop.dp).fillMaxWidth().height(34.dp)) {
                    if (voices.isEmpty()) {
                        Text(
                            "ভয়েস লেন (🎙 চেপে ভয়েস বানান বা আনুন)",
                            color = Color(0xFF5A5A66), fontSize = 10.sp,
                            modifier = Modifier.offset { IntOffset(padPx.roundToInt(), 8) },
                        )
                    }
                    voices.forEachIndexed { i, v ->
                        key(v.id) {
                            LaneBlock(
                                startUs = v.startUs, lenUs = v.lenUs, label = v.text.take(40),
                                color = if (i == selVoice) Color(0xFF26A69A) else Color(0xFF1E7F75),
                                selected = i == selVoice, pxPerUs = pxPerUs, padPx = padPx,
                                onSelect = { onSelectVoice(i) }, onMove = { st -> onVoiceMove(i, st) },
                                onTrim = { dl, dr -> onVoiceTrim(i, dl, dr) },
                            )
                        }
                    }
                }
                // ---------- এক্সট্রা অডিও লেন ----------
                for (ln in 1..nEx) {
                    Box(Modifier.padding(top = (exTop + (ln - 1) * laneH).dp).fillMaxWidth().height(34.dp)) {
                        if (ln == 1 && extras.isEmpty()) {
                            Text(
                                "মিউজিক/অডিও লেন (বাঁয়ের 🎵 চেপে অডিও বসান)",
                                color = Color(0xFF5A5A66), fontSize = 10.sp,
                                modifier = Modifier.offset { IntOffset(padPx.roundToInt(), 8) },
                            )
                        }
                        extras.forEachIndexed { i, v ->
                            if (v.lane == ln) key(v.id) {
                                LaneBlock(
                                    startUs = v.startUs, lenUs = v.lenUs, label = "🎵 " + v.text.take(40),
                                    color = if (i == selExtra) Color(0xFFFFA726) else Color(0xFFE65100),
                                    selected = i == selExtra, pxPerUs = pxPerUs, padPx = padPx,
                                    onSelect = { onSelectExtra(i) }, onMove = { st -> onExtraMove(i, st) },
                                    onTrim = { dl, dr -> onExtraTrim(i, dl, dr) },
                                )
                            }
                        }
                    }
                }
                // প্লেহেড
                Box(
                    Modifier
                        .offset { IntOffset(headX.roundToInt(), 0) }
                        .width(2.dp)
                        .fillMaxHeight()
                        .background(Color.White),
                )
            }
        }
        }
    }
}

@Composable
private fun PlusBtn(label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .width(26.dp).height(30.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0xFF3A3A44))
            .pointerInput(Unit) { detectTapGestures(onTap = { onClick() }) },
        contentAlignment = Alignment.Center,
    ) { Text(label, color = Color.White, fontSize = 13.sp) }
}

@Composable
private fun LaneBlock(
    startUs: Long,
    lenUs: Long,
    label: String,
    color: Color,
    selected: Boolean,
    pxPerUs: Float,
    padPx: Float,
    onSelect: () -> Unit,
    onMove: (Long) -> Unit,
    onTrim: (Long, Long) -> Unit,
) {
    val density = LocalDensity.current
    val startNow by rememberUpdatedState(startUs)
    val pxNow by rememberUpdatedState(pxPerUs)
    val selNow by rememberUpdatedState(onSelect)
    val moveNow by rememberUpdatedState(onMove)
    val trimNow by rememberUpdatedState(onTrim)
    var dragging by remember { mutableStateOf(false) }
    val w = max(6f, lenUs * pxPerUs)
    val handleW = with(density) { min(22.dp.toPx(), w / 3f).toDp() }

    Box(
        Modifier
            .offset { IntOffset((padPx + startUs * pxPerUs).roundToInt(), 0) }
            .zIndex(if (dragging) 2f else 0f)
            .width(with(density) { w.toDp() })
            .height(34.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(color)
            .then(if (selected) Modifier.border(2.dp, Color.White, RoundedCornerShape(6.dp)) else Modifier)
            .pointerInput(Unit) { detectTapGestures(onTap = { selNow() }) }
            .pointerInput(selected) {
                var startAt = 0L
                var acc = 0f
                val onStart: (Offset) -> Unit = { dragging = true; selNow(); startAt = startNow; acc = 0f }
                val onDragFn: (PointerInputChange, Offset) -> Unit = { ch, d ->
                    ch.consume()
                    acc += d.x / pxNow
                    moveNow((startAt + acc).toLong().coerceAtLeast(0L))
                }
                val onEnd: () -> Unit = { dragging = false }
                if (selected) detectDragGestures(onDragStart = onStart, onDrag = onDragFn, onDragEnd = onEnd, onDragCancel = onEnd)
                else detectDragGesturesAfterLongPress(onDragStart = onStart, onDrag = onDragFn, onDragEnd = onEnd, onDragCancel = onEnd)
            },
    ) {
        Text(
            label,
            color = Color.White,
            fontSize = 10.sp,
            maxLines = 1,
            modifier = Modifier.align(Alignment.CenterStart).padding(start = if (selected) handleW + 2.dp else 4.dp),
        )
        if (selected) {
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .width(handleW)
                    .fillMaxHeight()
                    .background(Color.White)
                    .pointerInput(Unit) {
                        detectDragGestures { ch, d ->
                            ch.consume()
                            trimNow((d.x / pxNow).toLong(), 0L)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) { Text("◀", color = Color.Black, fontSize = 11.sp) }
            Box(
                Modifier
                    .align(Alignment.CenterEnd)
                    .width(handleW)
                    .fillMaxHeight()
                    .background(Color.White)
                    .pointerInput(Unit) {
                        detectDragGestures { ch, d ->
                            ch.consume()
                            trimNow(0L, (d.x / pxNow).toLong())
                        }
                    },
                contentAlignment = Alignment.Center,
            ) { Text("▶", color = Color.Black, fontSize = 11.sp) }
        }
    }
}

@Composable
private fun ClipBlock(
    index: Int,
    count: Int,
    clip: Clip,
    selected: Boolean,
    widthPx: Float,
    pxPerUs: Float,
    frames: List<Bitmap>?,
    neighborW: (Int) -> Float,
    onTap: (Float) -> Unit,
    onSelect: () -> Unit,
    onTrim: (Long, Long) -> Unit,
    onMove: (Int) -> Unit,
    onCrop: () -> Unit = {},
    onTrimDialog: () -> Unit = {},
) {
    val density = LocalDensity.current
    val idx by rememberUpdatedState(index)
    val cnt by rememberUpdatedState(count)
    val clipNow by rememberUpdatedState(clip)
    val tapNow by rememberUpdatedState(onTap)
    val selNow by rememberUpdatedState(onSelect)
    val trimNow by rememberUpdatedState(onTrim)
    val moveNow by rememberUpdatedState(onMove)
    val nbNow by rememberUpdatedState(neighborW)
    val pxNow by rememberUpdatedState(pxPerUs)
    var off by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    val images = remember(frames) { frames?.map { it.asImageBitmap() } }
    val handleW = with(density) { min(26.dp.toPx(), widthPx / 3f).toDp() }

    Box(
        Modifier
            .width(with(density) { widthPx.toDp() })
            .height(64.dp)
            .zIndex(if (dragging) 2f else 0f)
            .graphicsLayer { translationX = off }
            .clip(RoundedCornerShape(4.dp))
            .background(Color(0xFF2A2A30))
            .border(
                if (selected) 2.dp else 1.dp,
                if (selected) Color.White else Color(0xFF0E0E10),
                RoundedCornerShape(4.dp),
            )
            .pointerInput(Unit) { detectTapGestures(onTap = { o -> tapNow(o.x) }) }
            .pointerInput(selected) {
                val onStart: (Offset) -> Unit = { dragging = true; selNow() }
                val onDragFn: (PointerInputChange, Offset) -> Unit = { ch, d ->
                    ch.consume()
                    off += d.x
                    val i = idx
                    val nextW = nbNow(i + 1)
                    val prevW = nbNow(i - 1)
                    if (i < cnt - 1 && off > nextW / 2f) {
                        moveNow(1); off -= nextW
                    } else if (i > 0 && off < -prevW / 2f) {
                        moveNow(-1); off += prevW
                    }
                }
                val onEnd: () -> Unit = { dragging = false; off = 0f }
                if (selected) {
                    detectDragGestures(onDragStart = onStart, onDrag = onDragFn, onDragEnd = onEnd, onDragCancel = onEnd)
                } else {
                    detectDragGesturesAfterLongPress(onDragStart = onStart, onDrag = onDragFn, onDragEnd = onEnd, onDragCancel = onEnd)
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val imgs = images
            if (imgs.isNullOrEmpty()) return@Canvas
            val h = size.height
            val tileW = h * 1.1f
            val tiles = ceil(size.width / tileW).toInt().coerceAtLeast(1)
            val c = clipNow
            for (k in 0 until tiles) {
                val dx = k * tileW
                val dw = min(tileW, size.width - dx)
                if (dw <= 0f) continue
                val t = c.trimStartUs + ((dx + dw / 2f) / size.width * c.srcUs).toLong()
                val fi = (t.toFloat() / max(1L, c.durationUs) * imgs.size).toInt().coerceIn(0, imgs.lastIndex)
                val img = imgs[fi]
                val dstAspect = dw / h
                val srcAspect = img.width.toFloat() / img.height
                val srcW: Int
                val srcH: Int
                if (srcAspect > dstAspect) {
                    srcH = img.height; srcW = (img.height * dstAspect).toInt().coerceAtLeast(1)
                } else {
                    srcW = img.width; srcH = (img.width / dstAspect).toInt().coerceAtLeast(1)
                }
                drawImage(
                    img,
                    srcOffset = IntOffset((img.width - srcW) / 2, (img.height - srcH) / 2),
                    srcSize = IntSize(srcW, srcH),
                    dstOffset = IntOffset(dx.toInt(), 0),
                    dstSize = IntSize(dw.toInt() + 1, h.toInt()),
                )
            }
        }
        Text(
            (if (clip.isSpeech) "🎤 " else "") + "%.1fs".format(clip.effectiveUs / 1_000_000f) + if (clip.speed != 1f) "  ×%.2g".format(clip.speed) else "",
            color = Color.White,
            fontSize = 10.sp,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .background(Color(0x99000000))
                .padding(horizontal = 4.dp),
        )
        if (selected) {
            // নির্বাচিত ফুটেজে সরাসরি ক্রপের বাটন (এডিট প্যানেল না খুলেও)
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = handleW + 62.dp, top = 3.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color(0xCC000000))
                    .pointerInput(Unit) { detectTapGestures(onTap = { onTrimDialog() }) }
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) { Text("✂ ছাঁটুন", color = Color.White, fontSize = 10.sp) }
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = handleW + 3.dp, top = 3.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color(0xCC000000))
                    .pointerInput(Unit) { detectTapGestures(onTap = { onCrop() }) }
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) { Text(if (clip.crop.isFull) "▣ ক্রপ" else "▣ ক্রপ ✓", color = Color.White, fontSize = 10.sp) }
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .width(handleW)
                    .fillMaxHeight()
                    .background(Color.White)
                    .pointerInput(Unit) {
                        detectDragGestures { ch, d ->
                            ch.consume()
                            val c = clipNow
                            trimNow(c.trimStartUs + (d.x / pxNow * c.speed).toLong(), c.trimEndUs)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) { Text("◀", color = Color.Black, fontSize = 13.sp) }
            Box(
                Modifier
                    .align(Alignment.CenterEnd)
                    .width(handleW)
                    .fillMaxHeight()
                    .background(Color.White)
                    .pointerInput(Unit) {
                        detectDragGestures { ch, d ->
                            ch.consume()
                            val c = clipNow
                            trimNow(c.trimStartUs, c.trimEndUs + (d.x / pxNow * c.speed).toLong())
                        }
                    },
                contentAlignment = Alignment.Center,
            ) { Text("▶", color = Color.Black, fontSize = 13.sp) }
        }
    }
}
