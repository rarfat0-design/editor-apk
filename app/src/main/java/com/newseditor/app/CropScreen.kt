package com.newseditor.app

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max

private val RATIOS = listOf(
    "১:১" to 1f,
    "৪:৫" to 4f / 5f,
    "৫:৪" to 5f / 4f,
    "৩:৪" to 3f / 4f,
    "৪:৩" to 4f / 3f,
    "২:৩" to 2f / 3f,
    "৩:২" to 3f / 2f,
    "৯:১৬" to 9f / 16f,
    "১৬:৯" to 16f / 9f,
    "২১:৯" to 21f / 9f,
)

/** পূর্ণ স্ক্রিন ক্রপ: ফ্রেমের কোণা/পাশের হ্যান্ডেল টেনে সাইজ, নিচে অনুপাতের তালিকা, ✓ দিয়ে প্রয়োগ */
@Composable
internal fun CropScreen(clip: Clip, atUs: Long, onCancel: () -> Unit, onApply: (Crop) -> Unit) {
    val ctx = LocalContext.current
    // কোন মুহূর্তের ফ্রেমে ক্রপ ঠিক করবেন, স্লাইডার টেনে বদলানো যায়
    var at by remember { mutableStateOf(atUs.coerceIn(0L, clip.srcUs)) }
    var atSlider by remember { mutableStateOf(at.toFloat()) }
    val frame by produceState<Bitmap?>(null, clip.uri, at) {
        value = withContext(Dispatchers.IO) { loadFrame(ctx, clip.uri, clip.trimStartUs + at, exact = true) }
    }
    val fw = frame?.width ?: max(1, clip.w)
    val fh = frame?.height ?: max(1, clip.h)

    var aspect by remember { mutableStateOf<Float?>(null) }
    var rect by remember { mutableStateOf(if (clip.crop.isFull) Crop() else clip.crop) }

    fun fitAspect(a: Float): Crop {
        val vw = fw.toFloat()
        val vh = fh.toFloat()
        var cw: Float
        var ch: Float
        if (vw / vh > a) {
            ch = 1f; cw = a * vh / vw
        } else {
            cw = 1f; ch = vw / (a * vh)
        }
        val l = (1f - cw) / 2
        val t = (1f - ch) / 2
        return Crop(l, t, l + cw, t + ch)
    }

    val a = aspect
    Column(Modifier.fillMaxSize().background(Color.Black)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onCancel) { Text("✕ বাতিল", color = Color.White) }
            Text("ক্রপ", color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), fontSize = 16.sp,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Button(onClick = { onApply(if (rect.isFull) Crop() else rect) }) { Text("✓ ঠিক আছে") }
        }
        Box(
            Modifier.weight(1f).fillMaxWidth().padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.aspectRatio(fw.toFloat() / fh)) {
                frame?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize()) }
                RectEditor(rect, a, { rect = it }, fullAspect = fw.toFloat() / fh)
            }
        }
        if (clip.srcUs > 500_000L) {
            Text(
                "ফ্রেম দেখুন: %.1f সেকেন্ড".format(at / 1_000_000f),
                color = Color.Gray, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp),
            )
            androidx.compose.material3.Slider(
                value = atSlider,
                onValueChange = { atSlider = it },
                onValueChangeFinished = { at = atSlider.toLong() },
                valueRange = 0f..clip.srcUs.toFloat(),
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        // ক্রপের পর ফুটেজ যেমন দেখাবে তার ছোট প্রিভিউ
        frame?.let { fr ->
            val cw = ((rect.r - rect.l) * fr.width).toInt().coerceAtLeast(1)
            val ch = ((rect.b - rect.t) * fr.height).toInt().coerceAtLeast(1)
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("ক্রপের পর:", color = Color.Gray, fontSize = 12.sp)
                androidx.compose.foundation.Canvas(
                    Modifier.padding(start = 10.dp).height(70.dp).aspectRatio(cw.toFloat() / ch).background(Color(0xFF111111)),
                ) {
                    val img = fr.asImageBitmap()
                    drawImage(
                        img,
                        srcOffset = androidx.compose.ui.unit.IntOffset((rect.l * fr.width).toInt(), (rect.t * fr.height).toInt()),
                        srcSize = androidx.compose.ui.unit.IntSize(cw.coerceAtMost(fr.width), ch.coerceAtMost(fr.height)),
                        dstSize = androidx.compose.ui.unit.IntSize(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1)),
                    )
                }
            }
        }
        Text(
            "${((rect.r - rect.l) * fw).toInt()} × ${((rect.b - rect.t) * fh).toInt()}",
            color = Color.Gray, fontSize = 12.sp,
            modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        LazyRow(
            Modifier.padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { FilterChip(selected = a == null, onClick = { aspect = null }, label = { Text("ফ্রি") }) }
            items(RATIOS) { (label, ratio) ->
                FilterChip(
                    selected = a != null && abs(a - ratio) < 0.001f,
                    onClick = { aspect = ratio; rect = fitAspect(ratio) },
                    label = { Text(label) },
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(onClick = { aspect = null; rect = Crop() }) { Text("রিসেট") }
        }
    }
}
