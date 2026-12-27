package com.newseditor.app

import android.content.Context
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.offset
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AColor
import android.graphics.Paint
import android.graphics.RectF
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.graphics.ColorMatrixColorFilter
import android.view.TextureView
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.runtime.mutableLongStateOf
import android.view.SurfaceView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as CSize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** ফ্রেমে ক্রপ ও রং-সমন্বয় বসিয়ে নতুন ছবি */
internal fun editedFrame(frame: Bitmap, crop: Crop, adj: Adjust): Bitmap {
    val x = (crop.l * frame.width).toInt().coerceIn(0, frame.width - 2)
    val y = (crop.t * frame.height).toInt().coerceIn(0, frame.height - 2)
    val w = ((crop.r - crop.l) * frame.width).toInt().coerceIn(2, frame.width - x)
    val h = ((crop.b - crop.t) * frame.height).toInt().coerceIn(2, frame.height - y)
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    if (!adj.isDefault) paint.colorFilter = android.graphics.ColorMatrixColorFilter(adj.toColorMatrix())
    Canvas(out).drawBitmap(frame, android.graphics.Rect(x, y, x + w, y + h), android.graphics.Rect(0, 0, w, h), paint)
    return out
}

/** গ্যালারির Pictures/NewsEditor ফোল্ডারে JPEG সেভ */
internal fun saveImage(ctx: Context, bmp: Bitmap, name: String): Boolean {
    val cv = android.content.ContentValues().apply {
        put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name)
        put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/NewsEditor")
        put(android.provider.MediaStore.Images.Media.IS_PENDING, 1)
    }
    val uri = ctx.contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv) ?: return false
    return try {
        ctx.contentResolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        cv.clear()
        cv.put(android.provider.MediaStore.Images.Media.IS_PENDING, 0)
        ctx.contentResolver.update(uri, cv, null, null)
        true
    } catch (e: Exception) {
        runCatching { ctx.contentResolver.delete(uri, null, null) }
        false
    }
}

internal fun loadFrame(ctx: Context, uri: Uri, timeUs: Long, exact: Boolean = false): Bitmap? {
    val mmr = MediaMetadataRetriever()
    return try {
        mmr.setDataSource(ctx, uri)
        mmr.getFrameAtTime(timeUs, if (exact) MediaMetadataRetriever.OPTION_CLOSEST else MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
    } catch (e: Exception) {
        null
    } finally {
        mmr.release()
    }
}

private fun fmt(us: Long): String {
    val s = us / 1_000_000f
    val m = (s / 60).toInt()
    val r = s - m * 60
    return "${m.bn()}:${"%04.1f".format(r)}"
}

/** প্রিভিউ ছবি: ক্রপ করা ভিডিও (ফাঁকায় ব্লার) + প্রিসেট ছবি/হেডিং (থাকলে) */
@UnstableApi
internal fun makePreview(
    ctx: Context,
    thumb: Bitmap?,
    preset: Variant?,
    text: String?,
    w: Int,
    h: Int,
    blur: Float,
    darkness: Float,
    crop: Crop,
    adj: Adjust = Adjust(),
    lower: Pair<String, String>? = null,
    transparentBg: Boolean = false,
): Bitmap {
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = Canvas(out)
    if (!transparentBg) c.drawColor(AColor.BLACK)
    val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    if (!adj.isDefault) paint.colorFilter = android.graphics.ColorMatrixColorFilter(adj.toColorMatrix())
    if (thumb != null) {
        val src = if (crop.isFull) thumb else {
            val x = (crop.l * thumb.width).toInt().coerceIn(0, thumb.width - 2)
            val y = (crop.t * thumb.height).toInt().coerceIn(0, thumb.height - 2)
            val cw = ((crop.r - crop.l) * thumb.width).toInt().coerceIn(2, thumb.width - x)
            val ch = ((crop.b - crop.t) * thumb.height).toInt().coerceIn(2, thumb.height - y)
            Bitmap.createBitmap(thumb, x, y, cw, ch)
        }
        val tw = src.width.toFloat()
        val th = src.height.toFloat()
        val coverScale = max(w / tw, h / th)
        val cw = tw * coverScale
        val ch = th * coverScale
        val smallW = (1f / blur).toInt().coerceIn(6, 50)
        val small = Bitmap.createScaledBitmap(src, smallW, max(1, (smallW * th / tw).toInt()), true)
        c.drawBitmap(small, null, RectF((w - cw) / 2, (h - ch) / 2, (w + cw) / 2, (h + ch) / 2), paint)
        c.drawColor(AColor.argb((darkness * 255).toInt().coerceIn(0, 255), 0, 0, 0))
        val fitScale = min(w / tw, h / th)
        val fw = tw * fitScale
        val fh = th * fitScale
        c.drawBitmap(src, null, RectF((w - fw) / 2, (h - fh) / 2, (w + fw) / 2, (h + fh) / 2), paint)
    }
    if (preset != null) {
        val segs = if (text != null) listOf(Segment(0, 6_000_000, text)) else emptyList()
        val overlay = HeadingOverlay(ctx, w, h, segs, preset)
        c.drawBitmap(overlay.getBitmap(3_000_000L), 0f, 0f, null)
    }
    if (lower != null) LowerThirdDraw.draw(ctx, c, w, h, lower.first, lower.second, 1f)
    return out
}

// =============================== এডিট স্ক্রিন ===============================

@UnstableApi
@Composable
fun EditScreen(vm: MainViewModel, onBack: () -> Unit, onEditPreset: () -> Unit) {
    val ctx = LocalContext.current
    var sel by rememberSaveable { mutableIntStateOf(0) }
    var tIdx by rememberSaveable { mutableIntStateOf(0) }
    var tool by rememberSaveable { mutableStateOf("") }
    var cropping by rememberSaveable { mutableStateOf(false) }
    var head by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(false) }
    var step by remember { mutableFloatStateOf(0.02f) }
    var shotMsg by remember { mutableStateOf<String?>(null) }
    val shotScope = androidx.compose.runtime.rememberCoroutineScope()

    val player = remember { ExoPlayer.Builder(ctx).build() }
    val vplayer = remember { ExoPlayer.Builder(ctx).build() }
    var selVoice by rememberSaveable { mutableIntStateOf(-1) }
    var selExtra by rememberSaveable { mutableIntStateOf(-1) }
    var selOv by rememberSaveable { mutableIntStateOf(-1) }
    var clipSel by rememberSaveable { mutableStateOf(true) }
    var trimDlg by rememberSaveable { mutableIntStateOf(-1) }
    vm.clips.getOrNull(trimDlg)?.let { tc ->
        ClipTrimDialog(tc, onApply = { s, e -> vm.setTrim(trimDlg, s, e); trimDlg = -1 }, onDismiss = { trimDlg = -1 })
    }
    // একসাথে একটাই সিলেক্ট থাকে (ফুটেজ / ভয়েস / অডিও / ওভারলে); খালি জায়গায় ট্যাপ করলে সব সিলেক্ট সরে
    fun selectOnly(kind: String, idx: Int = -1) {
        clipSel = kind == "clip"
        selVoice = if (kind == "voice") idx else -1
        selExtra = if (kind == "extra") idx else -1
        selOv = if (kind == "overlay") idx else -1
    }
    DisposableEffect(Unit) { onDispose { player.release(); vplayer.release() } }

    val clips = vm.clips
    val selIdx = sel.coerceIn(0, max(0, clips.size - 1))
    val clip = clips.getOrNull(selIdx)
    val total = clips.sumOf { it.effectiveUs }
    fun offsetOf(i: Int): Long = vm.clips.take(i).sumOf { it.effectiveUs }

    fun seekGlobal(us: Long) {
        val list = vm.clips
        if (list.isEmpty()) return
        val t = us.coerceIn(0L, list.sumOf { it.effectiveUs })
        var idx = 0
        var acc = 0L
        for (i in list.indices) {
            if (t >= acc) idx = i
            acc += list[i].effectiveUs
        }
        val local = (t - offsetOf(idx)).coerceIn(0L, list[idx].effectiveUs)
        player.seekTo(idx, (local * list[idx].speed / 1000).toLong())
        vplayer.seekTo(t / 1000)
        head = t
        sel = idx
    }

    fun pauseAll() {
        player.pause()
        vplayer.pause()
        playing = false
    }

    // ক্লিপ-তালিকা বদলালে প্লেয়ারের প্লেলিস্ট নতুন করে সাজানো (একটু দেরিতে, টানার সময় বারবার না)
    val sig = clips.map { Triple(it.id, it.trimStartUs, it.trimEndUs) }
    LaunchedEffect(sig) {
        delay(200)
        player.setMediaItems(
            vm.clips.map { c ->
                MediaItem.Builder().setUri(c.uri).setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(c.trimStartUs / 1000)
                        .setEndPositionMs(c.trimEndUs / 1000)
                        .build(),
                ).build()
            },
        )
        player.prepare()
        pauseAll()
        if (vm.clips.isNotEmpty()) {
            val i = selIdx.coerceIn(0, vm.clips.lastIndex)
            val local = (head - offsetOf(i)).coerceIn(0L, vm.clips[i].effectiveUs)
            head = offsetOf(i) + local
            player.seekTo(i, (local * vm.clips[i].speed / 1000).toLong())
        } else {
            head = 0L
        }
    }

    // ভয়েস ক্লিপগুলো এক ফাইলে মিশিয়ে প্রিভিউ প্লেয়ারে দেওয়া (এক্সপোর্টেও একই মিক্স)
    val vsig = (vm.voices + vm.extras).map { listOf(it.id, it.startUs, it.trimStartUs, it.trimEndUs, (it.volume * 1000).toLong(), it.lane.toLong()) }
    val speechSig = vm.speechRanges()
    val duckSig = vm.duckIntervals()
    val duckLv = vm.duckLevel
    LaunchedEffect(vsig, total, speechSig, duckSig, duckLv) {
        delay(300)
        val vs = vm.voices.toList() + vm.extras.toList()
        if (vs.isEmpty() || total <= 0) {
            vplayer.stop()
            vplayer.clearMediaItems()
        } else {
            val mixKey = listOf(vsig, total, speechSig, duckSig, duckLv)
            val cachedF = vm.lastMixFile
            val reuse = cachedF != null && vm.lastMixKey == mixKey && cachedF.exists()
            val f = if (reuse) cachedF!! else File(ctx.cacheDir, "voice_preview_${System.nanoTime()}.wav")
            val ok = reuse || withContext(Dispatchers.Default) { VoiceMixer.render(vs, total, f, vm.speechRanges(), duckSig, duckLv) }
            if (ok && !reuse) { vm.lastMixKey = mixKey; vm.lastMixFile = f }
            if (ok) {
                val wasPlaying = playing
                vplayer.setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(f)))
                vplayer.prepare()
                vplayer.seekTo(head / 1000)
                if (wasPlaying) vplayer.play() else vplayer.pause()
            }
            ctx.cacheDir.listFiles { x -> x.name.startsWith("voice_preview_") && x != f }?.forEach { it.delete() }
        }
    }

    LaunchedEffect(clips.map { it.uri }.distinct()) { clips.forEach { vm.ensureStrip(it) } }

    LaunchedEffect(playing) {
        while (playing) {
            val list = vm.clips
            val idx = player.currentMediaItemIndex
            if (idx in list.indices) {
                head = offsetOf(idx) + (player.currentPosition * 1000 / list[idx].speed).toLong()
                sel = idx
                player.setPlaybackSpeed(list[idx].speed)
                val inDuck = vm.duckIntervals().any { head >= it.first && head < it.second }
                player.volume = (list[idx].volume * (if (inDuck) vm.duckLevel else 1f)).coerceIn(0f, 1f)
            }
            if (player.playbackState == Player.STATE_ENDED) {
                pauseAll()
                head = list.sumOf { it.effectiveUs }
                break
            }
            delay(60)
        }
    }

    val pickAudio = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.addExtra(uri, head)
    }
    val pickFootage = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.addClips(uris)
    }
    val pickOvImage = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { vm.addOverlay(uri, true, head); selectOnly("overlay", vm.overlays.size); tool = "overlay" }
    }
    val pickOvVideo = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { vm.addOverlay(uri, false, head); selectOnly("overlay", vm.overlays.size); tool = "overlay" }
    }

    BackHandler(enabled = cropping) { cropping = false }

    if (cropping && clip != null) {
        CropScreen(
            clip = clip,
            atUs = ((head - offsetOf(selIdx)).coerceIn(0L, clip.effectiveUs) * clip.speed).toLong(),
            onCancel = { cropping = false },
            onApply = { vm.setCrop(selIdx, it); cropping = false },
        )
        return
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        TopTitle("এডিট", onBack)
        vm.addBusy?.let { Text(it, color = Color.Gray, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp)) }

        if (clip == null) {
            Text("আগে ভিডিও যোগ করুন", color = Color.Gray, modifier = Modifier.padding(16.dp))
            return@Column
        }
        val targets = vm.activeTargets().ifEmpty { listOf(vm.scaled(vm.allSizes[0])) }
        val target = targets[tIdx.coerceIn(0, targets.lastIndex)]
        val headText = vm.lines.firstOrNull { it.isNotBlank() }

        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // ---------- প্রিভিউ ----------
            if (vm.presets.size > 1) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(vm.presets.size) { i ->
                        val pr = vm.presets[i]
                        FilterChip(
                            selected = vm.selectedPreset?.id == pr.id,
                            onClick = { vm.selectedPresetId = pr.id },
                            label = { Text("প্রিসেট: " + (if (pr.textBox != null) "▭ " else "🖼 ") + pr.name.ifBlank { "নামহীন" }) },
                        )
                    }
                }
            }
            if (targets.size > 1) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(targets.size) { i ->
                        FilterChip(
                            selected = targets[i] == target,
                            onClick = { tIdx = i },
                            label = { Text(targets[i].label.substringBefore(" •")) },
                        )
                    }
                }
            }
            val localUs = (head - offsetOf(selIdx)).coerceIn(0L, clip.effectiveUs)
            val srcUs = clip.trimStartUs + (localUs * clip.speed).toLong()
            val bmp by produceState<Bitmap?>(
                null,
                clip.uri, clip.crop, clip.adj, srcUs, target, vm.selectedPreset, vm.headAlign, vm.headDx, vm.headDy,
                vm.blurAmount, vm.darkness, headText, clip.isSpeech, clip.lowerName, clip.lowerRole,
            ) {
                delay(150)
                value = withContext(Dispatchers.Default) {
                    val frame = loadFrame(ctx, clip.uri, srcUs, exact = true)
                    val sc = 560f / max(target.w, target.h)
                    makePreview(
                        ctx, frame, vm.variantForTarget(target.w, target.h), headText,
                        (target.w * sc).toInt().coerceAtLeast(2), (target.h * sc).toInt().coerceAtLeast(2),
                        vm.blurAmount, vm.darkness, clip.crop, clip.adj,
                        if (clip.isSpeech) clip.lowerName to clip.lowerRole else null,
                    )
                }
            }
            if (playing) {
                val paint = android.graphics.Paint().apply {
                    colorFilter = ColorMatrixColorFilter(clip.adj.toColorMatrix())
                }
                // ক্রপ করা থাকলে শুধু ক্রপ করা অংশটাই দেখায় (ভিডিওটা বড় করে ক্রপ-বক্স ফ্রেমে বসানো)
                val cr = clip.crop
                val cw = (cr.r - cr.l).coerceAtLeast(0.05f)
                val ch = (cr.b - cr.t).coerceAtLeast(0.05f)
                val vw = if (clip.w > 0) clip.w.toFloat() else 16f
                val vh = if (clip.h > 0) clip.h.toFloat() else 9f
                val vr = (cw * vw) / (ch * vh)
                val tr = target.w.toFloat() / target.h
                // শুধু হেডিং/লোয়ার-থার্ড ওভারলে (স্বচ্ছ ব্যাকগ্রাউন্ড), ভিডিওর ওপরে বসে
                val overlayBmp by produceState<Bitmap?>(
                    null, target, vm.selectedPreset, vm.headAlign, vm.headDx, vm.headDy, headText, clip.isSpeech, clip.lowerName, clip.lowerRole,
                ) {
                    value = withContext(Dispatchers.Default) {
                        val sc = 560f / max(target.w, target.h)
                        makePreview(
                            ctx, null, vm.variantForTarget(target.w, target.h), headText,
                            (target.w * sc).toInt().coerceAtLeast(2), (target.h * sc).toInt().coerceAtLeast(2),
                            vm.blurAmount, vm.darkness, Crop(), Adjust(),
                            if (clip.isSpeech) clip.lowerName to clip.lowerRole else null,
                            transparentBg = true,
                        )
                    }
                }
                // আপনার বাছা আউটপুট অনুপাতের ফ্রেম (১৬:৯, ১:১ ইত্যাদি), ভিডিও তার ভেতরে ফিট হয়ে মাঝে বসে
                Box(
                    Modifier.fillMaxWidth().aspectRatio(tr).background(Color.Black).clipToBounds(),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        (if (vr > tr) Modifier.fillMaxWidth() else Modifier.fillMaxHeight()).aspectRatio(vr).clipToBounds(),
                    ) {
                        AndroidView(
                            factory = { c -> TextureView(c).also { player.setVideoTextureView(it) } },
                            update = { tv -> tv.setLayerType(View.LAYER_TYPE_HARDWARE, paint) },
                            onRelease = { player.clearVideoTextureView(it) },
                            modifier = Modifier.layout { measurable, constraints ->
                                val iw = (constraints.maxWidth / cw).roundToInt().coerceAtLeast(1)
                                val ih = (constraints.maxHeight / ch).roundToInt().coerceAtLeast(1)
                                val p = measurable.measure(androidx.compose.ui.unit.Constraints.fixed(iw, ih))
                                layout(constraints.maxWidth, constraints.maxHeight) {
                                    p.place(-(iw * cr.l).roundToInt(), -(ih * cr.t).roundToInt())
                                }
                            },
                        )
                    }
                    overlayBmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize()) }
                    OverlayPreview(ctx, vm.overlays, head, true, Modifier.fillMaxSize(), ((vm.variantForTarget(target.w, target.h)?.let { it.top + it.offY } ?: 0.8f) - 0.04f).coerceIn(0.25f, 0.92f), selId = if (selOv >= 0) (vm.overlays.getOrNull(selOv)?.id ?: -1L) else -1L,
                        onPick = { id -> val ix = vm.overlays.indexOfFirst { it.id == id }; if (ix >= 0) { selectOnly("overlay", ix); tool = if (vm.overlays[ix].isLower) "lower" else "overlay" } },
                        onGeom = { id, cx, cy, sz -> val ix = vm.overlays.indexOfFirst { it.id == id }; if (ix >= 0) vm.setOverlayGeom(ix, cx, cy, sz) })
                }
            } else {
                Box(
                    Modifier.fillMaxWidth().aspectRatio(target.w.toFloat() / target.h).background(Color.Black),
                    contentAlignment = Alignment.Center,
                ) {
                    bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize()) }
                        ?: Text("প্রিভিউ লোড হচ্ছে…", color = Color.Gray)
                    OverlayPreview(ctx, vm.overlays, head, false, Modifier.fillMaxSize(), ((vm.variantForTarget(target.w, target.h)?.let { it.top + it.offY } ?: 0.8f) - 0.04f).coerceIn(0.25f, 0.92f), selId = if (selOv >= 0) (vm.overlays.getOrNull(selOv)?.id ?: -1L) else -1L,
                        onPick = { id -> val ix = vm.overlays.indexOfFirst { it.id == id }; if (ix >= 0) { selectOnly("overlay", ix); tool = if (vm.overlays[ix].isLower) "lower" else "overlay" } },
                        onGeom = { id, cx, cy, sz -> val ix = vm.overlays.indexOfFirst { it.id == id }; if (ix >= 0) vm.setOverlayGeom(ix, cx, cy, sz) })
                }
            }

            // ---------- প্লে ও টাইম ----------
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = {
                    if (playing) {
                        pauseAll()
                    } else {
                        if (head >= total - 100_000L) seekGlobal(0L)
                        player.play()
                        if (vm.voices.isNotEmpty() || vm.extras.isNotEmpty()) { vplayer.seekTo(head / 1000); vplayer.play() }
                        playing = true
                    }
                }) { Text(if (playing) "⏸" else "▶", fontSize = 18.sp) }
                Text("${fmt(head)} / ${fmt(total)}", color = Color.Gray, fontSize = 13.sp)
                androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                OutlinedButton(enabled = vm.canUndo, onClick = { pauseAll(); vm.undo() }) { Text("↶ আনডু") }
                OutlinedButton(enabled = vm.canRedo, onClick = { pauseAll(); vm.redo() }) { Text("↷ রিডু") }
            }
            Slider(
                value = if (total > 0) (head.toFloat() / total).coerceIn(0f, 1f) else 0f,
                onValueChange = { seekGlobal((it * total).toLong()) },
            )

            // ---------- টাইমলাইন ----------
            Timeline(
                clips = clips,
                sel = if (clipSel) selIdx else -1,
                headUs = head,
                playing = playing,
                strips = vm.strips,
                onSeekGlobal = { seekGlobal(it) },
                onSelect = { sel = it; selectOnly("clip") },
                onTrim = { i, s, e -> vm.setTrim(i, s, e) },
                onMove = { i, d ->
                    vm.moveClip(i, d)
                    sel = (i + d).coerceIn(0, vm.clips.lastIndex)
                    head = offsetOf(sel)
                },
                voices = vm.voices,
                selVoice = selVoice,
                onSelectVoice = { selectOnly("voice", it) },
                onVoiceMove = { i, s -> vm.moveVoice(i, s) },
                onVoiceTrim = { i, dl, dr -> vm.trimVoice(i, dl, dr) },
                extras = vm.extras,
                selExtra = selExtra,
                onSelectExtra = { selectOnly("extra", it); tool = "audio" },
                onExtraMove = { i, st -> vm.moveExtra(i, st) },
                onExtraTrim = { i, dl, dr -> vm.trimExtra(i, dl, dr) },
                overlays = vm.overlays,
                selOverlay = selOv,
                onSelectOverlay = { selectOnly("overlay", it); tool = if (vm.overlays.getOrNull(it)?.isLower == true) "lower" else "overlay" },
                onAddLower = { pauseAll(); vm.addLower(head); selectOnly("overlay", vm.overlays.size - 1); tool = "lower" },
                onCropClip = { i -> pauseAll(); sel = i; selectOnly("clip"); cropping = true },
                onTrimDialog = { i -> pauseAll(); sel = i; selectOnly("clip"); trimDlg = i },
                onClearSelection = { selectOnly("") },
                onOverlayMove = { i, st -> vm.moveOverlay(i, st) },
                onOverlayTrim = { i, dl, dr -> vm.trimOverlay(i, dl, dr) },
                onAddFootage = { pauseAll(); pickFootage.launch(arrayOf("video/*", "image/*")) },
                onAddOverlayImage = { pauseAll(); pickOvImage.launch(arrayOf("image/*")) },
                onAddOverlayVideo = { pauseAll(); pickOvVideo.launch(arrayOf("video/*")) },
                onAddVoice = { tool = "voice" },
                onAddExtra = { pauseAll(); pickAudio.launch(arrayOf("audio/*")) },
            )
            Text(
                "অংশ ${(selIdx + 1).bn()}/${clips.size.bn()} • দৈর্ঘ্য ${fmt(clip.effectiveUs)}" +
                    "  |  সিলেক্ট করা অংশের দুই পাশের তীর টেনে ট্রিম, অংশে চেপে ধরে টেনে আগে-পিছে করুন",
                color = Color.Gray, fontSize = 11.sp,
            )

            // ---------- টুলবার ----------
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(onClick = {
                    pauseAll()
                    val vi = if (selVoice in vm.voices.indices) selVoice
                    else if (!clipSel && selExtra < 0 && selOv < 0) vm.voices.indexOfFirst { head > it.startUs && head < it.endUs }
                    else -1
                    if (vi >= 0) {
                        shotMsg = if (vm.splitVoice(vi, head)) null else "প্লেহেড ভয়েসের ভেতরে (কিনারা থেকে একটু দূরে) নিয়ে আবার চাপুন"
                    } else if (selExtra in vm.extras.indices) {
                        shotMsg = if (vm.splitExtra(selExtra, head)) null else "প্লেহেড অডিওর ভেতরে (কিনারা থেকে একটু দূরে) নিয়ে আবার চাপুন"
                    } else {
                        val at = clip.trimStartUs + ((head - offsetOf(selIdx)).coerceIn(0L, clip.effectiveUs) * clip.speed).toLong()
                        vm.splitClip(selIdx, at)
                    }
                }) { Text(if (selVoice >= 0) "✂ ভয়েস স্প্লিট" else if (selExtra >= 0) "✂ অডিও স্প্লিট" else "✂ স্প্লিট") }
                OutlinedButton(
                    enabled = vm.voices.any { it.endUs > offsetOf(selIdx) && it.startUs < offsetOf(selIdx) + clip.effectiveUs },
                    onClick = { pauseAll(); vm.cutVoicesRange(offsetOf(selIdx), offsetOf(selIdx) + clip.effectiveUs) },
                ) { Text("🎙✂ এই ফুটেজের ভয়েস কাটুন") }
                OutlinedButton(onClick = {
                    pauseAll()
                    if (selVoice in vm.voices.indices) vm.duplicateVoice(selVoice)
                    else if (selExtra in vm.extras.indices) vm.duplicateExtra(selExtra)
                    else if (selOv in vm.overlays.indices) vm.duplicateOverlay(selOv)
                    else {
                        vm.duplicateClip(selIdx)
                        sel = selIdx + 1
                        head = offsetOf(sel)
                    }
                }) { Text("⧉ ডুপ্লিকেট") }
                OutlinedButton(
                    enabled = selVoice in vm.voices.indices || selExtra in vm.extras.indices || selOv in vm.overlays.indices || clips.size > 1,
                    onClick = {
                        pauseAll()
                        if (selVoice in vm.voices.indices) { vm.removeVoice(selVoice); selectOnly("") }
                        else if (selExtra in vm.extras.indices) { vm.removeExtra(selExtra); selectOnly("") }
                        else if (selOv in vm.overlays.indices) { vm.removeOverlay(selOv); selectOnly("") }
                        else {
                            val ns = (selIdx - 1).coerceAtLeast(0)
                            vm.removeClip(selIdx)
                            sel = ns
                            head = offsetOf(ns)
                        }
                    },
                ) { Text("🗑 ডিলিট") }
                OutlinedButton(enabled = selIdx > 0, onClick = {
                    vm.moveClip(selIdx, -1); sel = selIdx - 1; head = offsetOf(sel)
                }) { Text("◀ আগে") }
                OutlinedButton(enabled = selIdx < clips.lastIndex, onClick = {
                    vm.moveClip(selIdx, 1); sel = selIdx + 1; head = offsetOf(sel)
                }) { Text("পরে ▶") }
                OutlinedButton(onClick = { pauseAll(); cropping = true }) { Text("▣ ক্রপ") }
                OutlinedButton(onClick = {
                    pauseAll()
                    val c = clip
                    val t = c.trimStartUs + ((head - offsetOf(selIdx)).coerceIn(0L, c.effectiveUs) * c.speed).toLong()
                    shotScope.launch {
                        val ok = withContext(Dispatchers.IO) {
                            val f = loadFrame(ctx, c.uri, t, exact = true)
                            f != null && saveImage(ctx, editedFrame(f, c.crop, c.adj), "footage_${System.currentTimeMillis()}.jpg")
                        }
                        shotMsg = if (ok) "✓ স্ক্রিনশট সেভ হয়েছে: গ্যালারি > Pictures/NewsEditor" else "স্ক্রিনশট নেওয়া যায়নি"
                    }
                }) { Text("📷 স্ক্রিনশট") }
                OutlinedButton(onClick = {
                    pauseAll()
                    val c = clip
                    val t = c.trimStartUs + ((head - offsetOf(selIdx)).coerceIn(0L, c.effectiveUs) * c.speed).toLong()
                    shotScope.launch {
                        val ok = withContext(Dispatchers.Default) {
                            val f = loadFrame(ctx, c.uri, t, exact = true)
                            f != null && saveImage(
                                ctx,
                                makePreview(
                                    ctx, f, vm.variantForTarget(target.w, target.h), headText, target.w, target.h,
                                    vm.blurAmount, vm.darkness, c.crop, c.adj,
                                    if (c.isSpeech) c.lowerName to c.lowerRole else null,
                                ),
                                "frame_${System.currentTimeMillis()}.jpg",
                            )
                        }
                        shotMsg = if (ok) "✓ হেডিংসহ ছবি সেভ হয়েছে: গ্যালারি > Pictures/NewsEditor" else "ছবি সেভ হয়নি"
                    }
                }) { Text("📷 হেডিংসহ") }
                FilterChip(selected = tool == "audio", onClick = { tool = if (tool == "audio") "" else "audio" }, label = { Text("🎵 অডিও") })
                FilterChip(selected = tool == "overlay", onClick = { tool = if (tool == "overlay") "" else "overlay" }, label = { Text("🖼 ওভারলে") })
                FilterChip(selected = tool == "lower", onClick = { tool = if (tool == "lower") "" else "lower" }, label = { Text("🏷 লোয়ার থার্ড") })
                FilterChip(selected = clip.isSpeech || tool == "speech", onClick = { tool = if (tool == "speech") "" else "speech" }, label = { Text("🎤 স্পিচ") })
                FilterChip(selected = tool == "voice", onClick = { tool = if (tool == "voice") "" else "voice" }, label = { Text("🎙 ভয়েস") })
                FilterChip(selected = tool == "speed", onClick = { tool = if (tool == "speed") "" else "speed" }, label = { Text("⏩ স্পিড") })
                FilterChip(selected = tool == "volume", onClick = { tool = if (tool == "volume") "" else "volume" }, label = { Text("🔊 ভলিউম") })
                FilterChip(selected = tool == "filter", onClick = { tool = if (tool == "filter") "" else "filter" }, label = { Text("🎨 ফিল্টার") })
                FilterChip(selected = tool == "head", onClick = { tool = if (tool == "head") "" else "head" }, label = { Text("🔤 হেডিং") })
                FilterChip(selected = tool == "trans", onClick = { tool = if (tool == "trans") "" else "trans" }, label = { Text("✨ ট্রানজিশন") })
            }
            shotMsg?.let { Text(it, color = MaterialTheme.colorScheme.primary, fontSize = 12.sp) }
            Text(
                "স্প্লিট করলে ভিডিও শুধু দুই ভাগ হয়, কিছু মোছে না। যে ভাগ লাগবে না সেটা সিলেক্ট করে 🗑 ডিলিট চাপুন।",
                color = Color.Gray, fontSize = 11.sp,
            )

            // ---------- এক্সট্রা অডিও ----------
            if (tool == "audio") {
                Text("মিউজিক / এক্সট্রা অডিও", fontWeight = FontWeight.Bold)
                Button(onClick = { pauseAll(); pickAudio.launch(arrayOf("audio/*")) }, enabled = !vm.extraBusy, modifier = Modifier.fillMaxWidth()) {
                    Text(if (vm.extraBusy) "অডিও ডিকোড হচ্ছে…" else "🎵 প্লেহেডের জায়গায় অডিও যোগ করুন")
                }
                vm.extraError?.let { Text(it, color = Accent, fontSize = 12.sp) }
                if (vm.extras.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(vm.extras.size) { i ->
                            FilterChip(selected = i == selExtra, onClick = { selectOnly("extra", i) }, label = { Text("${(i + 1).bn()}. " + vm.extras[i].text.take(10)) })
                        }
                    }
                }
                val ev = vm.extras.getOrNull(selExtra)
                if (ev != null) {
                    Text("${ev.text} • ${fmt(ev.lenUs)} • লেন ${ev.lane.bn()}", color = Color.Gray, fontSize = 12.sp)
                    Text("ভলিউম: ${(ev.volume * 100).toInt().bn()}%")
                    Slider(value = ev.volume, onValueChange = { vm.setExtraVolume(selExtra, it) }, valueRange = 0f..2f)
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { pauseAll(); vm.splitExtra(selExtra, head) }) { Text("✂ স্প্লিট (প্লেহেডে)") }
                        OutlinedButton(onClick = { pauseAll(); vm.repeatExtraToEnd(selExtra) }) { Text("🔁 ভিডিওর শেষ পর্যন্ত রিপিট") }
                        OutlinedButton(onClick = { pauseAll(); vm.removeExtra(selExtra); selExtra = -1 }) { Text("🗑 ডিলিট", color = Accent) }
                    }
                }
                Text(
                    "অডিও একটার ওপর আরেকটা বসালে নিজে থেকে নতুন লেনে চলে যায়। টেনে সরান, তীর টেনে ছাঁটুন। এই অডিও ভয়েস/স্পিচে কমে না। প্রিভিউয়ে ১০০% এর বেশি শোনা যায় না, এক্সপোর্টে কাজ করবে।",
                    color = Color.Gray, fontSize = 11.sp,
                )
            }

            // ---------- ওভারলে ও লোয়ার থার্ড ----------
            if (tool == "overlay" || tool == "lower") {
                val lowerMode = tool == "lower"
                Text(if (lowerMode) "লোয়ার থার্ড (প্রতিবেদক / চিত্রগ্রাহকের নাম)" else "ওভারলে (ছবি / ভিডিও)", fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (lowerMode) {
                        Button(onClick = { pauseAll(); vm.addLower(head); selectOnly("overlay", vm.overlays.size - 1) }) { Text("🏷 প্লেহেডে লোয়ার থার্ড যোগ করুন") }
                    } else {
                        Button(onClick = { pauseAll(); pickOvImage.launch(arrayOf("image/*")) }) { Text("🖼 ছবি") }
                        Button(onClick = { pauseAll(); pickOvVideo.launch(arrayOf("video/*")) }) { Text("🎞 ভিডিও") }
                    }
                }
                val shown = vm.overlays.indices.filter { vm.overlays[it].isLower == lowerMode }
                if (shown.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(shown.size) { k ->
                            val i = shown[k]
                            FilterChip(
                                selected = i == selOv, onClick = { selectOnly("overlay", i) },
                                label = { Text("${(k + 1).bn()}. " + (if (lowerMode) vm.overlays[i].text1.ifBlank { "খালি" } else vm.overlays[i].name).take(10)) },
                            )
                        }
                    }
                }
                val ov = vm.overlays.getOrNull(selOv)?.takeIf { it.isLower == lowerMode }
                if (ov != null) {
                    if (ov.isLower) {
                        androidx.compose.material3.OutlinedTextField(
                            value = ov.text1, onValueChange = { vm.setLowerText(selOv, it, ov.text2) },
                            label = { Text("বড় ঘর (নাম, যেমন: রহিম উদ্দিন)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        )
                        androidx.compose.material3.OutlinedTextField(
                            value = ov.text2, onValueChange = { vm.setLowerText(selOv, ov.text1, it) },
                            label = { Text("ছোট ঘর (পদ, যেমন: প্রতিবেদক / চিত্রগ্রাহক)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        )
                        Text("যে ঘর ফাঁকা থাকবে সেটা আসবে না। দুটোই ফাঁকা হলে কিছুই দেখাবে না।", color = Color.Gray, fontSize = 11.sp)
                        Text("আকার: ${(ov.size * 100).toInt().bn()}%")
                        Slider(value = ov.size, onValueChange = { vm.setOverlayGeom(selOv, ov.cx, ov.cy, it) }, valueRange = 0.5f..2f)
                        Text("ডান-বাম (বাম কিনারা)")
                        Slider(value = ov.cx, onValueChange = { vm.setOverlayGeom(selOv, it, ov.cy, ov.size) }, valueRange = 0f..0.9f)
                        Text(if (ov.cy < 0f) "ওপর-নিচ: অটো (হেডিং বারের ঠিক ওপরে)" else "ওপর-নিচ (নিচের কিনারা)")
                        Slider(value = if (ov.cy < 0f) 0.76f else ov.cy, onValueChange = { vm.setOverlayGeom(selOv, ov.cx, it, ov.size) }, valueRange = 0.1f..0.97f)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { vm.setOverlayGeom(selOv, 0.05f, -1f, 1f) }) { Text("↺ ডিফল্ট জায়গা ও আকার") }
                            OutlinedButton(onClick = { pauseAll(); vm.duplicateOverlay(selOv) }) { Text("⧉ ডুপ্লিকেট") }
                        }
                    } else {
                        Text("${ov.name} • ${fmt(ov.lenUs)}", color = Color.Gray, fontSize = 12.sp)
                        Text("আকার: ${(ov.size * 100).toInt().bn()}%")
                        Slider(value = ov.size, onValueChange = { vm.setOverlayGeom(selOv, ov.cx, ov.cy, it) }, valueRange = 0.1f..1f)
                        Text("ডান-বাম অবস্থান")
                        Slider(value = ov.cx, onValueChange = { vm.setOverlayGeom(selOv, it, ov.cy, ov.size) }, valueRange = 0f..1f)
                        Text("ওপর-নিচ অবস্থান")
                        Slider(value = ov.cy, onValueChange = { vm.setOverlayGeom(selOv, ov.cx, it, ov.size) }, valueRange = 0f..1f)
                        OutlinedButton(onClick = { pauseAll(); vm.duplicateOverlay(selOv) }) { Text("⧉ ডুপ্লিকেট") }
                    }
                    OutlinedButton(onClick = { pauseAll(); vm.removeOverlay(selOv); selOv = -1 }) { Text("🗑 ডিলিট", color = Accent) }
                }
                Text(
                    if (lowerMode) "লোয়ার থার্ড হেডিং বারের ওপরে নিজে বসে (সব সাইজেই)। সময় বদলাতে টাইমলাইনে টেনে সরান, তীর টেনে দৈর্ঘ্য ঠিক করুন। প্রিভিউয়ে নাম দেখা যায়।"
                    else "ওভারলে ছবি/ভিডিও মূল ফুটেজের ওপরে বসে (সাদা বর্ডারসহ)। টাইমলাইনে টেনে সময় বদলান, তীর টেনে দৈর্ঘ্য ঠিক করুন। ভিডিও ওভারলের শব্দ নেওয়া হয় না। প্রিভিউয়ে প্লে চলার সময় ভিডিও ওভারলে শুধু স্থির ফ্রেম দেখায়, এক্সপোর্টে চলমান হবে।",
                    color = Color.Gray, fontSize = 11.sp,
                )
            }

            // ---------- স্পিচ (অন্য কারো কথা) ----------
            if (tool == "speech") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    androidx.compose.material3.Switch(checked = clip.isSpeech, onCheckedChange = { vm.setSpeech(selIdx, it) })
                    Text("এই অংশটা স্পিচ (অন্য কেউ কথা বলছেন)", fontWeight = FontWeight.Bold)
                }
                if (clip.isSpeech) {
                    Text("লোয়ার-থার্ড (নাম ও পদবি)", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    androidx.compose.material3.OutlinedTextField(
                        value = clip.lowerName,
                        onValueChange = { vm.setLower(selIdx, it, clip.lowerRole) },
                        label = { Text("নাম") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    androidx.compose.material3.OutlinedTextField(
                        value = clip.lowerRole,
                        onValueChange = { vm.setLower(selIdx, clip.lowerName, it) },
                        label = { Text("পদবি (না লিখলে বাদ)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "নাম ও পদবি দুটোই ফাঁকা রাখলে লোয়ার-থার্ড আসবে না। এই অংশে ফুটেজের নিজের শব্দ পুরো ভলিউমে বাজবে (ভলিউম টুলে বদলানো যায়), নিউজ ভয়েস এখানে থেমে থাকবে। নাম ক্লিপ শুরুর আধ সেকেন্ড পর থেকে সর্বোচ্চ ৬ সেকেন্ড দেখায়।",
                        color = Color.Gray, fontSize = 11.sp,
                    )
                }
            }

            // ---------- ভলিউম ----------
            if (tool == "volume") {
                val sv = vm.voices.getOrNull(selVoice)
                val se = vm.extras.getOrNull(selExtra)
                if (sv != null) {
                    Text("সিলেক্ট করা ভয়েসের ভলিউম: ${(sv.volume * 100).toInt().bn()}%", fontWeight = FontWeight.Bold)
                    Slider(value = sv.volume, onValueChange = { vm.setVoiceVolume(selVoice, it) }, valueRange = 0f..2f)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { vm.setVoiceVolume(selVoice, 1f) }) { Text("১০০%") }
                        OutlinedButton(onClick = { vm.setVoiceVolume(selVoice, 1.5f) }) { Text("১৫০%") }
                    }
                } else if (se != null) {
                    Text("সিলেক্ট করা অডিওর ভলিউম: ${(se.volume * 100).toInt().bn()}%", fontWeight = FontWeight.Bold)
                    Slider(value = se.volume, onValueChange = { vm.setExtraVolume(selExtra, it) }, valueRange = 0f..2f)
                } else {
                    Text("সিলেক্ট করা ফুটেজের ভলিউম: ${(clip.volume * 100).toInt().bn()}%", fontWeight = FontWeight.Bold)
                    Slider(value = clip.volume, onValueChange = { vm.setVolume(selIdx, it) }, valueRange = 0f..2f)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { vm.setVolume(selIdx, 0f) }) { Text("মিউট") }
                        OutlinedButton(onClick = { vm.setVolume(selIdx, 1f) }) { Text("১০০%") }
                        OutlinedButton(onClick = { vm.setVolume(selIdx, clip.volume, all = true) }) { Text("সব ফুটেজে") }
                    }
                }
                Text(
                    "টাইমলাইনে যেটা সিলেক্ট (ফুটেজ, ভয়েস বা অডিও) শুধু সেটারই ভলিউম বদলাবে। ভয়েস চলার সময় ফুটেজ আর মিউজিক নিজে কমে যায় (ভয়েস ট্যাবে কমার মাত্রা ঠিক করা যায়)। প্রিভিউয়ে ১০০% এর বেশি শোনা যায় না, এক্সপোর্টে কাজ করবে।",
                    color = Color.Gray, fontSize = 11.sp,
                )
            }

            // ---------- ফিল্টার ও রং ----------
            if (tool == "filter") {
                val adj = clip.adj
                Text("ফিল্টার", fontWeight = FontWeight.Bold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(FILTER_NAMES.size) { i ->
                        FilterChip(
                            selected = adj.filter == i,
                            onClick = { vm.setAdjust(selIdx, adj.copy(filter = i)) },
                            label = { Text(FILTER_NAMES[i]) },
                        )
                    }
                }
                Text("ব্রাইটনেস: ${(adj.brightness * 100).toInt().bn()}")
                Slider(value = adj.brightness, onValueChange = { vm.setAdjust(selIdx, adj.copy(brightness = it)) }, valueRange = -1f..1f)
                Text("কনট্রাস্ট: ${(adj.contrast * 100).toInt().bn()}")
                Slider(value = adj.contrast, onValueChange = { vm.setAdjust(selIdx, adj.copy(contrast = it)) }, valueRange = -1f..1f)
                Text("স্যাচুরেশন: ${(adj.saturation * 100).toInt().bn()}%")
                Slider(value = adj.saturation, onValueChange = { vm.setAdjust(selIdx, adj.copy(saturation = it)) }, valueRange = 0f..2f)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.setAdjust(selIdx, Adjust()) }) { Text("রিসেট") }
                    OutlinedButton(onClick = { vm.setAdjust(selIdx, adj, all = true) }) { Text("সব অংশে প্রয়োগ") }
                }
            }

            // ---------- হেডিং পজিশন ----------
            if (tool == "head") {
                Text("হেডিং পজিশন ও এলাইন (শুধু এই প্রজেক্টে)", fontWeight = FontWeight.Bold)
                Text("প্রিসেট অপরিবর্তিত থাকে। স্থায়ী বদল করতে প্রিসেট অপশনে এডিট করুন।", color = Color.Gray, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = vm.headAlign == null, onClick = { vm.updateHeadAlign(null) }, label = { Text("প্রিসেট অনুযায়ী") })
                    FilterChip(selected = vm.headAlign == ALIGN_LEFT, onClick = { vm.updateHeadAlign(ALIGN_LEFT) }, label = { Text("বাম") })
                    FilterChip(selected = vm.headAlign == ALIGN_CENTER, onClick = { vm.updateHeadAlign(ALIGN_CENTER) }, label = { Text("মাঝ") })
                    FilterChip(selected = vm.headAlign == ALIGN_RIGHT, onClick = { vm.updateHeadAlign(ALIGN_RIGHT) }, label = { Text("ডান") })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = step == 0.005f, onClick = { step = 0.005f }, label = { Text("সূক্ষ্ম") })
                    FilterChip(selected = step == 0.02f, onClick = { step = 0.02f }, label = { Text("মাঝারি") })
                    FilterChip(selected = step == 0.06f, onClick = { step = 0.06f }, label = { Text("বড়") })
                }
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    OutlinedButton(onClick = { vm.nudgeHead(0f, -step) }) { Text("▲ ওপরে") }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(onClick = { vm.nudgeHead(-step, 0f) }) { Text("◀ বামে") }
                        OutlinedButton(onClick = { vm.nudgeHead(step, 0f) }) { Text("ডানে ▶") }
                    }
                    OutlinedButton(onClick = { vm.nudgeHead(0f, step) }) { Text("▼ নিচে") }
                    TextButton(onClick = { vm.resetHeadTweak() }) { Text("রিসেট") }
                }
                OutlinedButton(onClick = onEditPreset, modifier = Modifier.fillMaxWidth()) { Text("প্রিসেট এডিট করতে যান") }
                if (headText == null || vm.selectedPreset == null) {
                    Text("হেডিং দেখতে প্রিসেট বাছুন ও স্ক্রিপ্টে লাইন লিখুন।", color = Color.Gray, fontSize = 12.sp)
                }
            }

            Button(onClick = onBack, modifier = Modifier.fillMaxWidth().padding(bottom = 32.dp)) { Text("ঠিক আছে, ফিরে যান") }
        }
    }
}


/** প্রিভিউ ফ্রেমের ওপর ওভারলে ছবি/ভিডিও-ফ্রেম বসায় (আউটপুট ফ্রেমের অনুপাতের বাক্সের ভেতরে) */
@Composable
private fun OverlayPreview(
    ctx: Context, items: List<OverlayClip>, head: Long, playing: Boolean, modifier: Modifier, autoBottom: Float = 0.76f,
    selId: Long = -1L, onPick: (Long) -> Unit = {}, onGeom: (Long, Float, Float, Float) -> Unit = { _, _, _, _ -> },
) {
    val active = items.filter { head >= it.startUs && head < it.endUs }
    if (active.isEmpty()) return
    androidx.compose.foundation.layout.BoxWithConstraints(modifier) {
        val mw = maxWidth
        val mh = maxHeight
        val pxW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val pxH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        for (o in active) {
            val cur by androidx.compose.runtime.rememberUpdatedState(o)
            if (o.isLower) {
                val wPx = with(androidx.compose.ui.platform.LocalDensity.current) { mw.roundToPx() }.coerceAtLeast(2)
                val hPx = with(androidx.compose.ui.platform.LocalDensity.current) { mh.roundToPx() }.coerceAtLeast(2)
                val sc = 720f / wPx
                val lowerBmp = remember(o.text1, o.text2, o.cx, o.cy, o.size, autoBottom, wPx, hPx) {
                    val bw = 720
                    val bh = (hPx * sc).toInt().coerceAtLeast(2)
                    Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888).also {
                        LowerThirdDraw.draw(ctx, android.graphics.Canvas(it), bw, bh, o.text1, o.text2, 1f, o.cx, if (o.cy < 0f) autoBottom else o.cy, o.size)
                    }
                }
                Image(
                    lowerBmp.asImageBitmap(), null,
                    Modifier.fillMaxSize().then(
                        if (selId == o.id) Modifier.pointerInput(o.id) {
                            detectDragGestures { change, drag ->
                                change.consume()
                                val c = cur
                                val by = (if (c.cy < 0f) autoBottom else c.cy) + drag.y / pxH
                                onGeom(c.id, (c.cx + drag.x / pxW).coerceIn(0f, 0.9f), by.coerceIn(0.1f, 1f), c.size)
                            }
                        } else Modifier,
                    ),
                    contentScale = androidx.compose.ui.layout.ContentScale.FillBounds,
                )
                continue
            }
            val bucket = if (playing || o.isImage) 0L else (head - o.startUs) / 150_000L
            val bmp by produceState<Bitmap?>(null, o.id, o.uri, bucket, o.trimStartUs) {
                value = withContext(Dispatchers.Default) {
                    loadOverlayBitmap(ctx, o, o.trimStartUs + (head - o.startUs).coerceAtLeast(0L), 480)
                }
            }
            val f = bmp
            if (f != null) {
                val wDp = mw * o.size
                val hDp = wDp * f.height / f.width
                Image(
                    f.asImageBitmap(), null,
                    Modifier
                        .align(Alignment.TopStart)
                        .offset(x = mw * o.cx - wDp / 2, y = mh * o.cy - hDp / 2)
                        .width(wDp)
                        .pointerInput(o.id) {
                            detectTapGestures { onPick(cur.id) }
                        }
                        .pointerInput(o.id) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                val c = cur
                                if (selId != c.id) onPick(c.id)
                                onGeom(
                                    c.id,
                                    (c.cx + pan.x / pxW).coerceIn(0f, 1f),
                                    (c.cy + pan.y / pxH).coerceIn(0f, 1f),
                                    (c.size * zoom).coerceIn(0.05f, 2.5f),
                                )
                            }
                        },
                )
            }
        }
    }
}
