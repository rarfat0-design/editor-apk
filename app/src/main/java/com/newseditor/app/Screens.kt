package com.newseditor.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AColor
import android.graphics.Paint
import android.graphics.RectF
import android.media.MediaMetadataRetriever
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as CSize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.media3.common.util.UnstableApi
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

internal val Accent = Color(0xFFE53935)

@Composable
internal fun TopTitle(title: String, onBack: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) TextButton(onClick = onBack) { Text("← পেছনে") } else Spacer(Modifier.size(16.dp))
        Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    }
}

// =============================== হোম ===============================

@Composable
fun HomeScreen(onPreset: () -> Unit, onImport: () -> Unit, onAuto: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("নিউজ ভিডিও এডিটর", fontSize = 28.sp, fontWeight = FontWeight.Black)
        Text("অফলাইন • ১০৮০p • যেকোনো সাইজ", color = Color.Gray, modifier = Modifier.padding(top = 4.dp, bottom = 32.dp))
        BigCard("১. প্রিসেট", "ট্রান্সপারেন্ট ছবি দিন, হেডিংয়ের জায়গা, পজিশন ও ফন্ট সেটিং একবারই ঠিক করুন", onPreset)
        Spacer(Modifier.height(16.dp))
        BigCard("২. ভিডিও ইমপোর্ট", "ভিডিও + স্ক্রিপ্ট দিন, সাইজ বেছে এক্সপোর্ট করুন", onImport)
        Spacer(Modifier.height(16.dp))
        BigCard("৩. অটো নিউজ ভিডিও", "ফুটেজ, স্পিচ, ছবি, ক্যাপশন ও ভয়েস দিন, অ্যাপ সাজিয়ে দেবে", onAuto)
    }
}

@Composable
private fun BigCard(title: String, sub: String, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        shape = RoundedCornerShape(20.dp),
    ) {
        Column(Modifier.padding(22.dp)) {
            Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(sub, color = Color.LightGray, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

// =============================== প্রিসেট তালিকা ===============================

@UnstableApi
@Composable
fun PresetListScreen(vm: MainViewModel, onBack: () -> Unit, onNew: () -> Unit, onEdit: (Preset) -> Unit) {
    Column(Modifier.fillMaxSize()) {
        TopTitle("প্রিসেট", onBack)
        Button(onClick = onNew, modifier = Modifier.fillMaxWidth().padding(16.dp)) { Text("+ নতুন প্রিসেট") }
        if (vm.presets.isEmpty()) {
            Text("এখনো কোনো প্রিসেট নেই", color = Color.Gray, modifier = Modifier.padding(16.dp))
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
            items(vm.presets, key = { it.id }) { p ->
                val first = p.wide ?: p.square
                Card(
                    Modifier.fillMaxWidth().padding(bottom = 12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        val thumb by produceState<Bitmap?>(null, first?.imagePath) {
                            value = if (first == null) null else withContext(Dispatchers.IO) {
                                val o = android.graphics.BitmapFactory.Options().apply { inSampleSize = max(1, first.imgW / 300) }
                                android.graphics.BitmapFactory.decodeFile(first.imagePath, o)
                            }
                        }
                        Box(Modifier.size(width = 110.dp, height = 70.dp).background(Color(0xFF3A3A3A))) {
                            thumb?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize()) }
                            if (p.textBox != null && first == null) Text("▭ টেক্সট বক্স", color = Color.White, fontSize = 12.sp, modifier = Modifier.align(Alignment.Center))
                        }
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(p.name.ifBlank { "নামহীন" }, fontWeight = FontWeight.Bold)
                            val sizes = listOfNotNull(if (p.wide != null) "১৬:৯" else null, if (p.square != null) "১:১" else null)
                            Text(
                                (if (sizes.isNotEmpty()) "🖼 মেইন: ${sizes.joinToString(" + ")} • ${first?.anim?.label ?: ""}" else "") +
                                    (if (p.textBox != null) (if (sizes.isNotEmpty()) "\n" else "") + "▭ টেক্সট বক্স হেডিংও আছে" else ""),
                                color = Color.Gray,
                            )
                        }
                        TextButton(onClick = { onEdit(p) }) { Text("এডিট") }
                        TextButton(onClick = { vm.deletePreset(p) }) { Text("মুছুন", color = Accent) }
                    }
                }
            }
        }
    }
}

// =============================== প্রিসেট এডিটর ===============================

private val colorChoices = listOf(
    "সাদা" to 0xFFFFFFFF.toInt(),
    "কালো" to 0xFF111111.toInt(),
    "হলুদ" to 0xFFFFD60A.toInt(),
    "লাল" to 0xFFE53935.toInt(),
)

private const val SAMPLE_TEXT = "এটি একটি নমুনা শিরোনাম, যা ভিডিওর ওপর এভাবে দেখা যাবে"

@UnstableApi
@Composable
fun PresetEditorScreen(vm: MainViewModel, existing: Preset?, onClose: () -> Unit) {
    var wide by remember { mutableStateOf(existing?.wide) }
    var square by remember { mutableStateOf(existing?.square) }
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var tb by remember { mutableStateOf(existing?.textBox ?: TextBoxStyle()) }
    var useBox by remember { mutableStateOf(existing != null && existing.wide == null && existing.square == null && existing.textBox != null) }
    var hasBox by remember { mutableStateOf(existing?.textBox != null) }
    var boxWide by remember { mutableStateOf(existing?.boxWide) }
    var boxSquare by remember { mutableStateOf(existing?.boxSquare) }
    var tab by remember { mutableIntStateOf(0) }
    val ctxEd = LocalContext.current
    val scopeEd = rememberCoroutineScope()
    var outroPath by remember { mutableStateOf(existing?.outroPath) }
    var outroName by remember { mutableStateOf(existing?.outroName ?: "") }
    var outroDur by remember { mutableStateOf(existing?.outroDurUs ?: 0L) }
    var outroBusy by remember { mutableStateOf(false) }
    var outroErr by remember { mutableStateOf<String?>(null) }
    var savedOk by remember { mutableStateOf(false) }
    val pickOutro = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scopeEd.launch {
            outroBusy = true
            outroErr = null
            val r = withContext(Dispatchers.IO) { vm.store.importOutro(uri) }
            if (r == null) outroErr = "এই ভিডিও নেওয়া যায়নি"
            else {
                // আগে বাছা কিন্তু সেভ না করা আউট্রো মুছে ফেলি
                if (outroPath != null && outroPath != existing?.outroPath) java.io.File(outroPath!!).delete()
                outroPath = r.first; outroName = r.second; outroDur = r.third
            }
            outroBusy = false
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            wide?.let { vm.store.discardImage(it) }
            square?.let { vm.store.discardImage(it) }
            boxWide?.let { vm.store.discardImage(it) }
            boxSquare?.let { vm.store.discardImage(it) }
            if (!savedOk && outroPath != null && outroPath != existing?.outroPath) java.io.File(outroPath!!).delete()
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        TopTitle(if (existing == null) "নতুন প্রিসেট" else "প্রিসেট এডিট", onClose)
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            OutlinedTextField(
                value = name, onValueChange = { name = it },
                label = { Text("প্রিসেটের নাম") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            Text("একটা প্রিসেটে দুই ধরনের হেডিং রাখা যায়, প্রতিটার ফ্রেম আলাদা। এক্সপোর্টের সময় প্রিসেট বাছার তালিকায় দুটোই আলাদা চিপে আসবে (🖼 মেইন, ▭ টেক্সট)। একাধিক হেডিং একটার পর একটা আগের মতোই আসবে।", color = Color.Gray, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !useBox, onClick = { useBox = false }, label = { Text("🖼 মেইন") })
                FilterChip(selected = useBox, onClick = { useBox = true }, label = { Text("▭ টেক্সট বক্স ${if (hasBox) "✓" else ""}") })
            }
            if (useBox) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("এই প্রিসেটে টেক্সট বক্স স্টাইল থাকবে", Modifier.weight(1f))
                    Switch(checked = hasBox, onCheckedChange = { hasBox = it })
                }
                if (hasBox) {
                    TextBoxEditor(vm, tb) { tb = it }
                    Text("টেক্সট বক্সের ফ্রেম / লোগো (ঐচ্ছিক)", fontWeight = FontWeight.Bold)
                    Text(
                        "লেখা ছাড়া একটা PNG ফ্রেম বা লোগো দিন (যেমন শুধু লোগোর লাইন)। এটা ভিডিওর নিচে পুরো সময় থাকবে, হেডিং টেক্সট বক্স আলাদা বসবে। বক্স ফ্রেমের ওপরে তুলতে ওপরের \"নিচ থেকে উচ্চতা\" স্লাইডার বাড়ান। এটা মেইন ফ্রেম থেকে সম্পূর্ণ আলাদা।",
                        color = Color.Gray, fontSize = 12.sp,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = tab == 0, onClick = { tab = 0 }, label = { Text("১৬:৯ ফ্রেম ${if (boxWide != null) "✓" else ""}") })
                        FilterChip(selected = tab == 1, onClick = { tab = 1 }, label = { Text("১:১ ফ্রেম ${if (boxSquare != null) "✓" else ""}") })
                    }
                    key(tab, "box") {
                        if (tab == 0) {
                            VariantEditor(vm, if (boxWide == null) "১৬:৯ ফ্রেম (PNG) বাছুন" else "১৬:৯ ফ্রেম বদলান", boxWide, onRemove = { boxWide?.let { vm.store.discardImage(it) }; boxWide = null }, simple = true) { boxWide = it }
                        } else {
                            VariantEditor(vm, if (boxSquare == null) "১:১ ফ্রেম (PNG) বাছুন" else "১:১ ফ্রেম বদলান", boxSquare, onRemove = { boxSquare?.let { vm.store.discardImage(it) }; boxSquare = null }, simple = true) { boxSquare = it }
                        }
                    }
                }
            } else {
                Text(
                    "১৬:৯ ও ১:১ এর যেকোনো একটা বা দুইটা ছবিই দিতে পারেন। যে সাইজের ছবি নেই, সেখানে কাছাকাছি অনুপাতের ছবিটা ব্যবহার হবে। প্রতিটা ছবির হেডিং বক্স ও ফন্ট সেটিং আলাদা।",
                    color = Color.Gray,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = tab == 0, onClick = { tab = 0 }, label = { Text("১৬:৯ ${if (wide != null) "✓" else ""}") })
                    FilterChip(selected = tab == 1, onClick = { tab = 1 }, label = { Text("১:১ ${if (square != null) "✓" else ""}") })
                }
                key(tab, "main") {
                    if (tab == 0) {
                        VariantEditor(vm, if (wide == null) "১৬:৯ ছবি (PNG) বাছুন" else "১৬:৯ ছবি বদলান", wide, onRemove = { wide?.let { vm.store.discardImage(it) }; wide = null }) { wide = it }
                    } else {
                        VariantEditor(vm, if (square == null) "১:১ ছবি (PNG) বাছুন" else "১:১ ছবি বদলান", square, onRemove = { square?.let { vm.store.discardImage(it) }; square = null }) { square = it }
                    }
                }
            }
            // ---------- আউট্রো ----------
            Text("আউট্রো (ভিডিওর শেষে জুড়বে)", fontWeight = FontWeight.Bold)
            Text(
                "এই প্রিসেটে এক্সপোর্ট করলে ভিডিওর শেষে এই আউট্রো জুড়ে যাবে। আলাদা প্রিসেটে আলাদা আউট্রো দেওয়া যায়। আউট্রো না দিলে ভিডিও সাধারণভাবেই এক্সপোর্ট হবে।",
                color = Color.Gray, fontSize = 12.sp,
            )
            if (outroPath != null) {
                Text("✓ $outroName • ${formatDuration(outroDur)}")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { pickOutro.launch(arrayOf("video/*")) }, enabled = !outroBusy) {
                    Text(if (outroBusy) "আউট্রো নেওয়া হচ্ছে…" else if (outroPath == null) "🎬 আউট্রো ভিডিও বাছুন" else "🎬 আউট্রো বদলান")
                }
                if (outroPath != null) {
                    TextButton(onClick = {
                        if (outroPath != existing?.outroPath) java.io.File(outroPath!!).delete()
                        outroPath = null; outroName = ""; outroDur = 0L
                    }) { Text("আউট্রো সরান", color = Accent) }
                }
            }
            outroErr?.let { Text(it, color = Accent, fontSize = 12.sp) }
            Button(
                onClick = {
                    val w = wide
                    val sq = square
                    if (hasBox || w != null || sq != null) {
                        val oldOutro = existing?.outroPath
                        vm.savePreset(
                            Preset(
                                existing?.id ?: java.util.UUID.randomUUID().toString().take(8),
                                name.ifBlank { "প্রিসেট" }, w, sq,
                                existing?.createdAt ?: System.currentTimeMillis(),
                                outroPath, outroName, outroDur,
                                if (hasBox) tb else null,
                                if (hasBox) boxWide else null, if (hasBox) boxSquare else null,
                            ),
                        )
                        savedOk = true
                        if (oldOutro != null && oldOutro != outroPath) java.io.File(oldOutro).delete()
                        onClose()
                    }
                },
                enabled = hasBox || wide != null || square != null,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("প্রিসেট সেভ করুন") }
            if (!hasBox && wide == null && square == null) {
                Text("সেভ করতে অন্তত একটা ছবি লাগবে", color = Color.Gray, fontSize = 12.sp)
            }
        }
    }
}

@UnstableApi
@Composable
private fun VariantEditor(
    vm: MainViewModel,
    pickLabel: String,
    value: Variant?,
    onRemove: () -> Unit,
    simple: Boolean = false,
    onChange: (Variant) -> Unit,
) {
    val ctx = LocalContext.current
    var dragA by remember { mutableStateOf<Offset?>(null) }
    var dragB by remember { mutableStateOf<Offset?>(null) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var playing by remember { mutableStateOf(false) }
    var tUs by remember { mutableLongStateOf(3_000_000L) }
    var step by remember { mutableFloatStateOf(0.02f) }
    val current by rememberUpdatedState(value)

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val old = current
            val v = vm.store.importImage(uri)
            if (v != null) {
                onChange(v)
                if (old != null) vm.store.discardImage(old)
            }
        }
    }

    LaunchedEffect(playing) {
        if (playing) {
            val start = withFrameNanos { it }
            while (true) {
                val now = withFrameNanos { it }
                tUs = ((now - start) / 1000L) % 6_000_000L
            }
        } else {
            tUs = 3_000_000L
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Button(onClick = { pick.launch(arrayOf("image/*")) }, modifier = Modifier.fillMaxWidth()) { Text(pickLabel) }
        val d = value
        if (d != null) {
            TextButton(onClick = onRemove) { Text("এই সাইজের ছবি সরান", color = Accent) }
            if (simple) {
                val thumb by produceState<Bitmap?>(null, d.imagePath) {
                    this.value = withContext(Dispatchers.IO) {
                        val o = android.graphics.BitmapFactory.Options().apply { inSampleSize = max(1, d.imgW / 900) }
                        android.graphics.BitmapFactory.decodeFile(d.imagePath, o)
                    }
                }
                Box(Modifier.fillMaxWidth().aspectRatio(d.imgW.toFloat() / d.imgH).background(Color(0xFF4A4A4A))) {
                    thumb?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize()) }
                }
                Text("এই ছবি ভিডিওর নিচে ফ্রেম হিসেবে বসবে। এতে হেডিংয়ের লেখার ঘর লাগে না, লেখা টেক্সট বক্স থেকে আসবে।", color = Color.Gray, fontSize = 12.sp)
                return@Column
            }
            Text("হেডিং বক্সের কোণা বা পাশের সাদা হ্যান্ডেল টেনে সাইজ ঠিক করুন, ভেতরে টেনে সরান", color = Color.Gray)

            val renderW = 960
            val renderH = (renderW.toFloat() * d.imgH / d.imgW).toInt().coerceAtLeast(1)
            val seg = remember { listOf(Segment(0, 6_000_000, SAMPLE_TEXT)) }
            val overlay = remember(d) { HeadingOverlay(ctx, renderW, renderH, seg, d) }
            val bmp = remember(overlay, tUs) { overlay.getBitmap(tUs) }

            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(d.imgW.toFloat() / d.imgH)
                    .background(Color(0xFF4A4A4A))
            ) {
                Image(bmp.asImageBitmap(), null, Modifier.fillMaxSize())
                RectEditor(
                    rect = Crop(
                        (d.left + d.offX).coerceIn(0f, 1f), (d.top + d.offY).coerceIn(0f, 1f),
                        (d.right + d.offX).coerceIn(0f, 1f), (d.bottom + d.offY).coerceIn(0f, 1f),
                    ),
                    aspectLock = null,
                    onChange = { r ->
                        current?.let { onChange(it.copy(left = r.l, top = r.t, right = r.r, bottom = r.b, offX = 0f, offY = 0f)) }
                    },
                    minSize = 0.04f,
                )
            }

            OutlinedButton(onClick = { playing = !playing }, modifier = Modifier.fillMaxWidth()) {
                Text(if (playing) "■ থামান" else "▶ অ্যানিমেশন দেখুন")
            }

            // ---------- পজিশন ----------
            Text("পজিশন (বক্স সরান)", fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = step == 0.005f, onClick = { step = 0.005f }, label = { Text("সূক্ষ্ম") })
                FilterChip(selected = step == 0.02f, onClick = { step = 0.02f }, label = { Text("মাঝারি") })
                FilterChip(selected = step == 0.06f, onClick = { step = 0.06f }, label = { Text("বড়") })
            }
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                OutlinedButton(onClick = { onChange(d.copy(offY = (d.offY - step).coerceIn(-1f, 1f))) }) { Text("▲ ওপরে") }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = { onChange(d.copy(offX = (d.offX - step).coerceIn(-1f, 1f))) }) { Text("◀ বামে") }
                    OutlinedButton(onClick = { onChange(d.copy(offX = (d.offX + step).coerceIn(-1f, 1f))) }) { Text("ডানে ▶") }
                }
                OutlinedButton(onClick = { onChange(d.copy(offY = (d.offY + step).coerceIn(-1f, 1f))) }) { Text("▼ নিচে") }
                TextButton(onClick = { onChange(d.copy(offX = 0f, offY = 0f)) }) { Text("পজিশন রিসেট") }
            }

            // ---------- লেখার এলাইন ----------
            Text("লেখার এলাইন", fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = d.align == ALIGN_LEFT, onClick = { onChange(d.copy(align = ALIGN_LEFT)) }, label = { Text("বাম") })
                FilterChip(selected = d.align == ALIGN_CENTER, onClick = { onChange(d.copy(align = ALIGN_CENTER)) }, label = { Text("মাঝখানে") })
                FilterChip(selected = d.align == ALIGN_RIGHT, onClick = { onChange(d.copy(align = ALIGN_RIGHT)) }, label = { Text("ডান") })
            }

            Text("অ্যানিমেশন", fontWeight = FontWeight.Bold)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(HeadingAnim.values().toList()) { a ->
                    FilterChip(selected = d.anim == a, onClick = { onChange(d.copy(anim = a)) }, label = { Text(a.label) })
                }
            }

            Text("লেখার রং", fontWeight = FontWeight.Bold)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(colorChoices) { (label, c) ->
                    FilterChip(selected = d.textColor == c, onClick = { onChange(d.copy(textColor = c)) }, label = { Text(label) })
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("লেখার শ্যাডো", Modifier.weight(1f))
                Switch(checked = d.shadow, onCheckedChange = { onChange(d.copy(shadow = it)) })
            }
        }
    }
}

// =============================== ভিডিও ইমপোর্ট ===============================

@UnstableApi
@Composable
fun ImportScreen(vm: MainViewModel, onBack: () -> Unit, onEdit: () -> Unit) {
    val ctx = LocalContext.current
    val pickVideos = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.addClips(uris)
    }
    var previewIdx by remember { mutableIntStateOf(-1) }
    var cropIdx by remember { mutableIntStateOf(-1) }
    var trimIdx by remember { mutableIntStateOf(-1) }
    val cropClip = vm.clips.getOrNull(cropIdx)
    androidx.activity.compose.BackHandler(enabled = cropClip != null) { cropIdx = -1 }
    if (cropClip != null) {
        CropScreen(
            clip = cropClip, atUs = 0L,
            onCancel = { cropIdx = -1 },
            onApply = { vm.setCrop(cropIdx, it); cropIdx = -1 },
        )
        return
    }
    vm.clips.getOrNull(previewIdx)?.let { ClipPreviewDialog(it) { previewIdx = -1 } }
    vm.clips.getOrNull(trimIdx)?.let { tc ->
        ClipTrimDialog(tc, onApply = { s, e -> vm.setTrim(trimIdx, s, e); trimIdx = -1 }, onDismiss = { trimIdx = -1 })
    }
    val st = vm.exportState
    val running = st is ExportUi.Running
    LocalView.current.keepScreenOn = running

    val preset = vm.selectedPreset
    val total = vm.totalUs
    val lineSnapshot = vm.lines.toList()
    val segs = remember(total, lineSnapshot) { ScriptPlanner.plan(total, lineSnapshot) }
    val targets = vm.activeTargets()
    val jobs = vm.exportJobs()
    val multiPreset = vm.exportPresets().size > 1
    val canExport = preset != null && vm.clips.isNotEmpty() && segs.isNotEmpty() && jobs.isNotEmpty() && !running

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { TopTitle("ভিডিও ইমপোর্ট", onBack) }

        // প্রিসেট বাছাই
        item {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Text("প্রিসেট", fontWeight = FontWeight.Bold)
                if (vm.styled.isEmpty()) {
                    Text("আগে ‘প্রিসেট’ অপশন থেকে একটা প্রিসেট বানান", color = Accent)
                } else {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                        items(vm.styled, key = { it.id }) { p ->
                            FilterChip(
                                selected = vm.exportPresets().any { it.id == p.id } || (vm.exportPresets().isEmpty() && preset?.id == p.id),
                                onClick = { vm.togglePreset(p.id) },
                                label = { Text((if (p.textBox != null) "▭ " else "🖼 ") + p.name.ifBlank { "নামহীন" }) },
                            )
                        }
                    }
                    Text(
                        "যে প্রিসেটগুলোতে টিক আছে, একই এডিট থেকে প্রতিটা প্রিসেটে আলাদা ভিডিও এক্সপোর্ট হবে (ডিফল্ট প্রথম দুইটা)। প্রিভিউ শেষ বাছা প্রিসেটে দেখায়।",
                        color = Color.Gray, fontSize = 11.sp,
                    )
                }
            }
        }

        // ভিডিও তালিকা
        item {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Text("ভিডিও", fontWeight = FontWeight.Bold)
                OutlinedButton(
                    onClick = { pickVideos.launch(arrayOf("video/*", "image/*")) },
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    enabled = !running,
                ) { Text("+ ভিডিও / ছবি যোগ করুন (একাধিক হতে পারে)") }
                vm.addBusy?.let { Text(it, color = Color.Gray, fontSize = 12.sp) }
                Button(
                    onClick = onEdit,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    enabled = vm.clips.isNotEmpty() && !running,
                ) { Text("✂ এডিট (প্রিভিউ, ট্রিম, ক্রপ, হেডিং পজিশন)") }
            }
        }
        itemsIndexed(vm.clips) { i, c ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                    .clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ClipThumb(
                    c,
                    Modifier.padding(end = 10.dp).width(84.dp).height(52.dp).clip(RoundedCornerShape(6.dp))
                        .clickable { previewIdx = i },
                )
                Column(Modifier.weight(1f)) {
                    Text("${(i + 1).bn()}. ${c.name}", maxLines = 1)
                    Text(
                        formatDuration(c.effectiveUs) +
                            (if (c.isTrimmed) " • ট্রিম করা" else "") +
                            (if (!c.crop.isFull) " • ক্রপ করা" else ""),
                        color = Color.Gray, fontSize = 12.sp,
                    )
                    if (c.imgUri != null) {
                        var secUi by remember(c.id, c.imgSec) { mutableStateOf(c.imgSec) }
                        Text("ছবি ${"%.1f".format(secUi)} সেকেন্ড", fontSize = 12.sp)
                        Slider(
                            value = secUi, onValueChange = { secUi = it },
                            onValueChangeFinished = { vm.regenImage(i, secUi, c.imgAnim) },
                            valueRange = 2f..12f, enabled = !running && vm.addBusy == null,
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(IMAGE_ANIM_NAMES.size) { a ->
                                FilterChip(
                                    selected = c.imgAnim == a,
                                    onClick = { vm.regenImage(i, c.imgSec, a) },
                                    enabled = !running && vm.addBusy == null,
                                    label = { Text(IMAGE_ANIM_NAMES[a], fontSize = 11.sp) },
                                )
                            }
                        }
                    }
                }
                TextButton(onClick = { trimIdx = i }, enabled = !running) { Text("✂") }
                TextButton(onClick = { cropIdx = i }, enabled = !running) { Text("▣") }
                TextButton(onClick = { vm.moveClip(i, -1) }, enabled = !running) { Text("↑") }
                TextButton(onClick = { vm.moveClip(i, 1) }, enabled = !running) { Text("↓") }
                TextButton(onClick = { vm.removeClip(i) }, enabled = !running) { Text("✕", color = Accent) }
            }
        }

        // স্ক্রিপ্ট
        item {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("হেডিং", fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = vm.headingText,
                    onValueChange = { vm.applyHeadingText(it) },
                    label = { Text("সব হেডিং এখানে দিন (প্রতি লাইনে একটা)") },
                    minLines = 4, maxLines = 12, enabled = !running,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    if (vm.lines.isEmpty()) "লাইন ধরে হেডিং আলাদা হবে। ১টা লিখলে ১টা হেডিংই পুরো ভিডিওতে থাকবে।"
                    else "${vm.lines.size.bn()}টি হেডিং পাওয়া গেছে",
                    color = Color.Gray, fontSize = 12.sp,
                )
            }
        }

        // এক্সপোর্ট সাইজ
        item {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Text("ভিডিও কোয়ালিটি", fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    vm.qualities.forEach { q ->
                        FilterChip(
                            selected = vm.quality == q,
                            onClick = { vm.updateQuality(q) },
                            enabled = !running,
                            label = { Text("${q.bn()}p" + if (q == 1080) " (সেরা)" else if (q == 480) " (ছোট ফাইল)" else "") },
                        )
                    }
                }
                Text(
                    "আউটপুট: " + (targets.joinToString(", ") { it.label.substringAfter("• ") }.ifEmpty { "—" }) +
                        "  (কাস্টম সাইজে কোয়ালিটি প্রযোজ্য নয়, ওটা আপনার দেওয়া মাপেই হয়)",
                    color = Color.Gray, fontSize = 12.sp,
                )
                Spacer(Modifier.height(8.dp))
                Text("এক্সপোর্ট সাইজ (প্রতিটা প্রিসেটের জন্য আলাদা টিক দিন)", fontWeight = FontWeight.Bold)
                val sizePresets = vm.exportPresets().ifEmpty { listOfNotNull(preset) }
                sizePresets.forEachIndexed { pi, p ->
                    Text(
                        "p${(pi + 1).bn()} • " + (if (p.textBox != null) "▭ " else "🖼 ") + p.name.ifBlank { "নামহীন" },
                        color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    val mySizes = vm.sizesFor(p.id)
                    vm.allSizes.forEach { s ->
                        Row(
                            Modifier.fillMaxWidth().clickable(enabled = !running) { vm.toggleSizeFor(p.id, s.suffix) },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = s.suffix in mySizes, onCheckedChange = { vm.toggleSizeFor(p.id, s.suffix) }, enabled = !running)
                            Text(vm.scaled(s).label)
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().clickable(enabled = !running) { vm.toggleSizeFor(p.id, "custom") },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = "custom" in mySizes, onCheckedChange = { vm.toggleSizeFor(p.id, "custom") }, enabled = !running)
                        Text("কাস্টম (${vm.customW.bn()}×${vm.customH.bn()})")
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("কাস্টম মাপ:")
                    Spacer(Modifier.width(8.dp))
                    OutlinedTextField(
                        value = vm.customW.toString(),
                        onValueChange = { vm.setCustom(vm.customOn, it.filter { ch -> ch.isDigit() }.take(4).toIntOrNull() ?: 0, vm.customH) },
                        modifier = Modifier.width(90.dp), singleLine = true, enabled = !running,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                    Text(" × ")
                    OutlinedTextField(
                        value = vm.customH.toString(),
                        onValueChange = { vm.setCustom(vm.customOn, vm.customW, it.filter { ch -> ch.isDigit() }.take(4).toIntOrNull() ?: 0) },
                        modifier = Modifier.width(90.dp), singleLine = true, enabled = !running,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                }
                if (jobs.isEmpty()) Text("প্রতিটা প্রিসেটে অন্তত একটা সাইজে টিক দিন", color = Accent, fontSize = 12.sp)
            }
        }

        // সারাংশ + ব্লার + প্রিভিউ
        item {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (segs.isNotEmpty()) {
                    val each = (segs.first().endUs - segs.first().startUs) / 1_000_000f
                    Text(
                        "মোট ${formatDuration(total)} • ${segs.size.bn()}টি হেডিং • প্রতিটি প্রায় ${"%.1f".format(each)} সেকেন্ড",
                        color = Color.LightGray,
                    )
                }
                Text("ব্যাকগ্রাউন্ড ব্লার", fontWeight = FontWeight.Bold)
                Text("ঝাপসা মাত্রা", color = Color.Gray, fontSize = 12.sp)
                Slider(
                    value = vm.blurAmount, onValueChange = { vm.updateBlur(it) },
                    valueRange = 0.02f..0.15f, enabled = !running,
                )
                Text("গাঢ়তা", color = Color.Gray, fontSize = 12.sp)
                Slider(
                    value = vm.darkness, onValueChange = { vm.updateDarkness(it) },
                    valueRange = 0f..0.8f, enabled = !running,
                )
                if (vm.clips.isNotEmpty() && jobs.isNotEmpty()) {
                    val thumb = vm.thumb
                    val firstCrop = vm.clips.firstOrNull()?.crop ?: Crop()
                    val headText = segs.firstOrNull()?.text
                    val previews by produceState(
                        emptyList<Triple<Preset, ExportTarget, Bitmap>>(),
                        jobs, thumb, headText, vm.blurAmount, vm.darkness, firstCrop,
                        vm.headAlign, vm.headDx, vm.headDy,
                    ) {
                        value = withContext(Dispatchers.Default) {
                            jobs.map { (jp, t) ->
                                val sc = 480f / max(t.w, t.h)
                                Triple(
                                    jp, t,
                                    makePreview(
                                        ctx, thumb, vm.variantFor(jp, t.w, t.h), headText,
                                        (t.w * sc).toInt().coerceAtLeast(2), (t.h * sc).toInt().coerceAtLeast(2),
                                        vm.blurAmount, vm.darkness, firstCrop,
                                    ),
                                )
                            }
                        }
                    }
                    Text("প্রিভিউ (${previews.size.bn()}টি ভিডিও হবে)", fontWeight = FontWeight.Bold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(previews) { (jp, t, bmp) ->
                            Column {
                                Image(bmp.asImageBitmap(), t.label, Modifier.height(120.dp).aspectRatio(t.w.toFloat() / t.h))
                                Text(
                                    (if (multiPreset) jp.name.ifBlank { "নামহীন" } + " • " else "") + t.label.substringBefore(" •"),
                                    color = Color.Gray, fontSize = 11.sp,
                                )
                            }
                        }
                    }
                }
            }
        }

        // এক্সপোর্ট
        item {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = { vm.startExport() },
                    enabled = canExport,
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                ) { Text("এক্সপোর্ট (${jobs.size.bn()}টি ভিডিও)", fontSize = 17.sp) }

                when (st) {
                    is ExportUi.Running -> {
                        Text("${st.stage} এক্সপোর্ট হচ্ছে… ${(st.progress * 100).toInt().bn()}%")
                        LinearProgressIndicator(progress = { st.progress }, modifier = Modifier.fillMaxWidth())
                        Text("স্ক্রিন চালু রাখুন, অ্যাপ থেকে বের হবেন না", color = Color.Gray, fontSize = 12.sp)
                        OutlinedButton(onClick = { vm.cancelExport() }) { Text("বাতিল") }
                    }
                    is ExportUi.Done -> {
                        Text("হয়ে গেছে! গ্যালারির Movies/NewsEditor ফোল্ডারে ${st.names.size.bn()}টি ভিডিও সেভ হয়েছে:", color = Color(0xFF66BB6A))
                        st.names.forEach { Text("• $it", fontSize = 12.sp) }
                        TextButton(onClick = { vm.dismissExportMessage() }) { Text("ঠিক আছে") }
                    }
                    is ExportUi.Failed -> {
                        Text("এক্সপোর্ট ব্যর্থ: ${st.message}", color = Accent)
                        TextButton(onClick = { vm.dismissExportMessage() }) { Text("ঠিক আছে") }
                    }
                    ExportUi.Idle -> {}
                }
            }
        }
    }
}


/** টেক্সট বক্স হেডিংয়ের সেটিং + টেনে সরানো/ছোট-বড় করার নমুনা প্রিভিউ */
@UnstableApi
@Composable
private fun TextBoxEditor(vm: MainViewModel, tb: TextBoxStyle, onChange: (TextBoxStyle) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var aspect by remember { mutableIntStateOf(0) } // ০ = ১৬:৯, ১ = ৯:১৬, ২ = ১:১
    var tUs by remember { mutableLongStateOf(3_000_000L) }
    var playing by remember { mutableStateOf(false) }
    var fontErr by remember { mutableStateOf(false) }
    val tbNow by rememberUpdatedState(tb)
    val aspNow by rememberUpdatedState(aspect)
    val g = tb.geo(aspect)
    fun setGeo(ng: TbGeo) = onChange(tbNow.withGeo(aspNow, ng))
    val (pw, ph) = when (aspect) { 0 -> 640 to 360; 1 -> 360 to 640; else -> 480 to 480 }
    val sampleText = "কাশ্মির, মনিপুর, খালিস্তান\nভারত হবে খান খান\nআজকের বিশেষ খবর"
    val bmp = remember(tb, aspect, tUs) {
        val out = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(out)
        c.drawColor(0xFF4A5560.toInt())
        val pr = Preset("tmp", "", null, null, 0L, textBox = tb)
        val v = pr.variantFor(pw, ph)!!
        val ov = HeadingOverlay(ctx, pw, ph, listOf(Segment(0, 6_000_000, sampleText.replace("\n", " "))), v)
        c.drawBitmap(ov.getBitmap(tUs), 0f, 0f, null)
        out
    }
    LaunchedEffect(playing) {
        if (playing) {
            val start = withFrameNanos { it }
            while (true) {
                val now = withFrameNanos { it }
                tUs = ((now - start) / 1000L) % 6_000_000L
            }
        } else tUs = 3_000_000L
    }
    val pickFont = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val path = withContext(Dispatchers.IO) { vm.store.importFont(uri) }
            if (path == null) fontErr = true else { fontErr = false; onChange(tbNow.copy(font = 3, fontPath = path)) }
        }
    }
    Text("প্রতিটা সাইজের পজিশন/সাইজ আলাদা। নিচে সাইজ বেছে তার প্রিভিউতে আঙুলে টেনে বক্স সরান, দুই আঙুলে চিমটি দিয়ে ছোট-বড় করুন। (৯:১৬ এর সেটিং ৪:৫ এও লাগে)", color = Color.Gray, fontSize = 12.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = aspect == 0, onClick = { aspect = 0 }, label = { Text("১৬:৯") })
        FilterChip(selected = aspect == 2, onClick = { aspect = 2 }, label = { Text("১:১") })
        FilterChip(selected = aspect == 1, onClick = { aspect = 1 }, label = { Text("৯:১৬") })
    }
    var boxPx by remember { mutableStateOf(IntSize.Zero) }
    Image(
        bmp.asImageBitmap(), null,
        Modifier
            .fillMaxWidth(if (aspect == 1) 0.6f else 1f)
            .aspectRatio(pw.toFloat() / ph)
            .onSizeChanged { boxPx = it }
            .pointerInput(aspect) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val c = tbNow.geo(aspNow)
                    val w = boxPx.width.coerceAtLeast(1)
                    val h = boxPx.height.coerceAtLeast(1)
                    setGeo(
                        c.copy(
                            offX = (c.offX + pan.x / w).coerceIn(-0.5f, 0.5f),
                            bottomShift = (c.bottomShift - pan.y / h).coerceIn(-0.1f, 0.8f),
                            sizeMul = (c.sizeMul * zoom).coerceIn(0.4f, 2.2f),
                            widthMul = (c.widthMul * zoom).coerceIn(0.4f, 1.6f),
                        ),
                    )
                }
            },
    )
    OutlinedButton(onClick = { playing = !playing }, modifier = Modifier.fillMaxWidth()) {
        Text(if (playing) "■ থামান" else "▶ অ্যানিমেশন দেখুন")
    }
    val an = when (aspect) { 0 -> "১৬:৯"; 1 -> "৯:১৬"; else -> "১:১" }
    Text("$an — লেখার সাইজ ${(g.sizeMul * 100).toInt().bn()}%", fontSize = 13.sp)
    Slider(value = g.sizeMul, onValueChange = { setGeo(g.copy(sizeMul = it)) }, valueRange = 0.4f..2.2f)
    Text("$an — বক্সের সর্বোচ্চ চওড়া ${(g.widthMul * 100).toInt().bn()}%", fontSize = 13.sp)
    Slider(value = g.widthMul, onValueChange = { setGeo(g.copy(widthMul = it)) }, valueRange = 0.4f..1.6f)
    Text("$an — নিচ থেকে উচ্চতা", fontSize = 13.sp)
    Slider(value = g.bottomShift, onValueChange = { setGeo(g.copy(bottomShift = it)) }, valueRange = -0.1f..0.8f)
    Text("$an — ডানে-বামে সরানো", fontSize = 13.sp)
    Slider(value = g.offX, onValueChange = { setGeo(g.copy(offX = it)) }, valueRange = -0.5f..0.5f)
    TextButton(onClick = { setGeo(TbGeo()) }) { Text("এই সাইজের পজিশন ও সাইজ রিসেট") }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("লাইন অনুযায়ী রং")
            Text("১ম লাইন কালো, ২য় লাল (সাদা লেখা), ৩য় সাদা (কালো লেখা)", color = Color.Gray, fontSize = 11.sp)
        }
        Switch(checked = tb.multiColor, onCheckedChange = { onChange(tb.copy(multiColor = it)) })
    }
    if (!tb.multiColor) {
        Text("বক্স স্বচ্ছতা: ${(tb.bgAlpha * 100).toInt().bn()}% গাঢ়", fontSize = 13.sp)
        Slider(value = tb.bgAlpha, onValueChange = { onChange(tb.copy(bgAlpha = it)) }, valueRange = 0.2f..1f)
        Text("বক্সের রং", fontWeight = FontWeight.Bold)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(listOf("কালো" to 0xFF000000.toInt(), "গাঢ় নীল" to 0xFF0B2545.toInt(), "লাল" to 0xFFB71C1C.toInt(), "সাদা" to 0xFFFFFFFF.toInt())) { (l, col) ->
                FilterChip(selected = tb.bgColor == col, onClick = { onChange(tb.copy(bgColor = col)) }, label = { Text(l) })
            }
        }
        Text("লেখার রং", fontWeight = FontWeight.Bold)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(colorChoices) { (l, col) ->
                FilterChip(selected = tb.textColor == col, onClick = { onChange(tb.copy(textColor = col)) }, label = { Text(l) })
            }
        }
    }

    Text("অ্যানিমেশন", fontWeight = FontWeight.Bold)
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(HeadingAnim.values().toList()) { a ->
            FilterChip(
                selected = tb.anim == a, onClick = { onChange(tb.copy(anim = a)) },
                label = { Text(if (a == HeadingAnim.SLIDE_LEFT) "বাম থেকে ঢুকে বামে যাবে" else a.label) },
            )
        }
    }

    Text("ফন্ট", fontWeight = FontWeight.Bold)
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(listOf(1 to "হিন্দ সিলিগুড়ি বোল্ড", 2 to "নোটো সেরিফ ব্ল্যাক", 0 to "ফোনের সাধারণ")) { (id, l) ->
            FilterChip(selected = tb.font == id, onClick = { onChange(tb.copy(font = id)) }, label = { Text(l) })
        }
        if (tb.fontPath != null) item {
            FilterChip(selected = tb.font == 3, onClick = { onChange(tb.copy(font = 3)) }, label = { Text("আমার ফন্ট") })
        }
    }
    OutlinedButton(onClick = { pickFont.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth()) {
        Text("🔤 নিজের ফন্ট ফাইল দিন (.ttf / .otf, যেমন রূপসী বাংলা)")
    }
    if (fontErr) Text("এই ফাইলটা ফন্ট হিসেবে নেওয়া যায়নি", color = Accent, fontSize = 12.sp)
    Text("বক্সের জায়গা / লেখার এলাইন", fontWeight = FontWeight.Bold)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = tb.align == ALIGN_LEFT, onClick = { onChange(tb.copy(align = ALIGN_LEFT)) }, label = { Text("বাম") })
        FilterChip(selected = tb.align == ALIGN_CENTER, onClick = { onChange(tb.copy(align = ALIGN_CENTER)) }, label = { Text("মাঝখানে") })
        FilterChip(selected = tb.align == ALIGN_RIGHT, onClick = { onChange(tb.copy(align = ALIGN_RIGHT)) }, label = { Text("ডান") })
    }
}
