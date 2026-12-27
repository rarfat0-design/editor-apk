package com.newseditor.app

import android.graphics.Bitmap
import android.view.TextureView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** ফুটেজের ছোট থাম্বনেইল (ট্রিম শুরুর ফ্রেম) */
@Composable
fun ClipThumb(clip: Clip, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val bmp by produceState<Bitmap?>(null, clip.uri, clip.trimStartUs) {
        value = withContext(Dispatchers.IO) {
            loadFrame(ctx, clip.uri, clip.trimStartUs)?.let {
                val w = 240
                if (it.width > w) Bitmap.createScaledBitmap(it, w, (it.height * w.toFloat() / it.width).toInt().coerceAtLeast(1), true) else it
            }
        }
    }
    Box(modifier.background(Color(0xFF222228)), contentAlignment = Alignment.Center) {
        bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop) }
            ?: Text("▶", color = Color.Gray)
    }
}

/** ফুটেজ চালিয়ে দেখার ডায়ালগ (ট্রিম করা অংশটুকুই চলে) */
@Composable
fun ClipPreviewDialog(clip: Clip, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val player = remember {
        ExoPlayer.Builder(ctx).build().apply {
            val item = if (clip.isTrimmed) {
                MediaItem.Builder().setUri(clip.uri).setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(clip.trimStartUs / 1000).setEndPositionMs(clip.trimEndUs / 1000).build(),
                ).build()
            } else MediaItem.fromUri(clip.uri)
            setMediaItem(item)
            repeatMode = Player.REPEAT_MODE_ONE
            volume = clip.volume.coerceIn(0f, 1f)
            prepare()
            playWhenReady = true
        }
    }
    DisposableEffect(Unit) { onDispose { player.release() } }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color.Black).padding(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(clip.name, color = Color.White, fontSize = 14.sp, maxLines = 1, modifier = Modifier.weight(1f).padding(start = 8.dp))
                TextButton(onClick = onDismiss) { Text("✕ বন্ধ", color = Color.White) }
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                val ar = if (clip.w > 0 && clip.h > 0) clip.w.toFloat() / clip.h else 16f / 9f
                AndroidView(
                    factory = { c -> TextureView(c).also { player.setVideoTextureView(it) } },
                    modifier = Modifier.fillMaxWidth().aspectRatio(ar),
                    onRelease = { player.clearVideoTextureView(it) },
                )
            }
            Row(Modifier.fillMaxWidth().padding(8.dp)) {
                Button(onClick = { if (player.isPlaying) player.pause() else player.play() }) { Text("⏯ চালান / থামান") }
            }
        }
    }
}

/** ফুটেজের দৈর্ঘ্য ছাঁটার ডায়ালগ: দুই মাথার স্লাইডার টেনে শুরু-শেষ ঠিক করুন, ফ্রেম দেখুন, চালিয়ে দেখুন */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ClipTrimDialog(clip: Clip, onApply: (Long, Long) -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val total = clip.durationUs.coerceAtLeast(1_000_000L)
    var range by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf(clip.trimStartUs.toFloat()..clip.trimEndUs.toFloat())
    }
    var playing by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val player = remember {
        ExoPlayer.Builder(ctx).build().apply {
            setMediaItem(MediaItem.fromUri(clip.uri))
            volume = clip.volume.coerceIn(0f, 1f)
            prepare()
            seekTo(clip.trimStartUs / 1000)
            playWhenReady = false
        }
    }
    DisposableEffect(Unit) { onDispose { player.release() } }
    // চালানোর সময় শেষ প্রান্তে পৌঁছালে থামে
    androidx.compose.runtime.LaunchedEffect(playing) {
        while (playing) {
            if (player.currentPosition * 1000 >= range.endInclusive) {
                player.pause(); playing = false
            }
            kotlinx.coroutines.delay(60)
        }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color.Black).padding(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("✂ ছাঁটুন: " + clip.name, color = Color.White, fontSize = 14.sp, maxLines = 1, modifier = Modifier.weight(1f).padding(start = 8.dp))
                TextButton(onClick = onDismiss) { Text("✕ বাতিল", color = Color.White) }
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                val ar = if (clip.w > 0 && clip.h > 0) clip.w.toFloat() / clip.h else 16f / 9f
                AndroidView(
                    factory = { c -> TextureView(c).also { player.setVideoTextureView(it) } },
                    modifier = Modifier.fillMaxWidth().aspectRatio(ar),
                    onRelease = { player.clearVideoTextureView(it) },
                )
            }
            val s = range.start
            val e = range.endInclusive
            Text(
                "শুরু %.1f সে • শেষ %.1f সে • দৈর্ঘ্য %.1f সে (মোট %.1f সে)".format(s / 1e6f, e / 1e6f, (e - s) / 1e6f, total / 1e6f),
                color = Color.White, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 8.dp),
            )
            androidx.compose.material3.RangeSlider(
                value = range,
                onValueChange = { nv ->
                    val minLen = 300_000f
                    val ns = nv.start.coerceAtMost(nv.endInclusive - minLen).coerceAtLeast(0f)
                    val ne = nv.endInclusive.coerceAtLeast(ns + minLen).coerceAtMost(total.toFloat())
                    // যে মাথা সরেছে সেই ফ্রেমে গিয়ে দেখায়
                    if (ns != range.start) player.seekTo((ns / 1000).toLong()) else if (ne != range.endInclusive) player.seekTo((ne / 1000).toLong())
                    range = ns..ne
                },
                valueRange = 0f..total.toFloat(),
                modifier = Modifier.padding(horizontal = 8.dp),
            )
            Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                androidx.compose.material3.OutlinedButton(onClick = {
                    if (playing) { player.pause(); playing = false }
                    else { player.seekTo((range.start / 1000).toLong()); player.play(); playing = true }
                }) { Text(if (playing) "⏸ থামান" else "▶ ছাঁটা অংশ চালান") }
                Button(onClick = {
                    player.pause()
                    onApply(range.start.toLong(), range.endInclusive.toLong())
                }) { Text("✓ ঠিক আছে") }
            }
        }
    }
}
