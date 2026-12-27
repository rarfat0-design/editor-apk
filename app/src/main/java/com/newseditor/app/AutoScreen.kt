package com.newseditor.app

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.launch

/** অটো নিউজ ভিডিও: ফুটেজ/স্পিচ/ছবি ক্রমে দিন + ক্যাপশন + ভয়েস → অ্যাপ সাজিয়ে এডিটে পাঠায় */
@UnstableApi
@Composable
fun AutoScreen(vm: MainViewModel, onBack: () -> Unit, onDone: () -> Unit) {
    val footagePick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { vm.autoAdd(0, it) }
    val speechPick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { vm.autoAdd(1, it) }
    val imagePick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { vm.autoAdd(2, it) }
    val voicePick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { vm.autoSetRecorded(it) }
    val busy = vm.autoBusy != null
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var trimTarget by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<Pair<Long, Clip>?>(null) }
    trimTarget?.let { (id, tc) ->
        ClipTrimDialog(
            tc,
            onApply = { s0, e0 ->
                vm.autoUpdate(id) { x -> if (s0 <= 0L && e0 >= tc.durationUs) x.copy(trimStartUs = 0L, trimEndUs = -1L) else x.copy(trimStartUs = s0, trimEndUs = e0) }
                trimTarget = null
            },
            onDismiss = { trimTarget = null },
        )
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        TopTitle("অটো নিউজ ভিডিও", onBack)
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                "ক্রম অনুযায়ী ফুটেজ, স্পিচ ও ছবি দিন, ক্যাপশন ও ভয়েস দিন। অ্যাপ সব সাজিয়ে এডিটে পাঠাবে, সেখানে বদলে এক্সপোর্ট করতে পারবেন।",
                color = Color.Gray, fontSize = 13.sp,
            )

            if (vm.presets.isNotEmpty()) {
                Text("প্রিসেট", fontWeight = FontWeight.Bold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(vm.presets.size) { i ->
                        val p = vm.presets[i]
                        FilterChip(
                            selected = vm.selectedPreset?.id == p.id,
                            onClick = { vm.selectedPresetId = p.id },
                            label = { Text((if (p.textBox != null) "▭ " else "🖼 ") + p.name) },
                        )
                    }
                }
            }

            // ---------- ১. ফুটেজ ----------
            Text("১. ফুটেজ ক্রমে সাজান", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = !busy, onClick = { footagePick.launch(arrayOf("video/*")) }) { Text("➕ ফুটেজ") }
                OutlinedButton(enabled = !busy, onClick = { speechPick.launch(arrayOf("video/*")) }) { Text("🎤 স্পিচ ফুটেজ") }
                OutlinedButton(enabled = !busy, onClick = { imagePick.launch(arrayOf("image/*")) }) { Text("🖼 ছবি") }
            }
            if (vm.autoItems.isEmpty()) {
                Text("এখনো কিছু যোগ হয়নি। একটা বাটনে অনেকগুলো ফাইল একসাথে বাছা যায়।", color = Color.Gray, fontSize = 12.sp)
            }
            vm.autoItems.forEachIndexed { i, it ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "${(i + 1).bn()}. " + when (it.kind) {
                                    0 -> "ফুটেজ • "
                                    1 -> "🎤 স্পিচ • "
                                    else -> "🖼 ছবি ×${it.uris.size.bn()} • "
                                } + it.label,
                                modifier = Modifier.weight(1f), fontSize = 14.sp, maxLines = 2,
                            )
                            TextButton(enabled = i > 0 && !busy, onClick = { vm.autoMove(i, -1) }) { Text("↑") }
                            TextButton(enabled = i < vm.autoItems.lastIndex && !busy, onClick = { vm.autoMove(i, 1) }) { Text("↓") }
                            TextButton(enabled = !busy, onClick = { vm.autoRemove(i) }) { Text("✕", color = Accent) }
                        }
                        if (it.kind != 2) {
                            val hasTrim = it.trimEndUs > it.trimStartUs
                            OutlinedButton(enabled = !busy, onClick = {
                                scope.launch {
                                    val pc = vm.probeClip(it.uris.first())
                                    if (pc != null) trimTarget = it.id to (if (hasTrim) pc.copy(trimStartUs = it.trimStartUs, trimEndUs = it.trimEndUs) else pc)
                                }
                            }) {
                                Text(if (hasTrim) "✂ ছাঁটা: ${formatDuration(it.trimEndUs - it.trimStartUs)} (বদলান)" else "✂ লেন্থ ছাঁটুন")
                            }
                        }
                        if (it.kind == 1) {
                            OutlinedTextField(
                                value = it.name,
                                onValueChange = { v -> vm.autoUpdate(it.id) { x -> x.copy(name = v) } },
                                label = { Text("নাম (ফাঁকা থাকলে লোয়ার-থার্ড আসবে না)") },
                                singleLine = true, modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = it.role,
                                onValueChange = { v -> vm.autoUpdate(it.id) { x -> x.copy(role = v) } },
                                label = { Text("পদবি (ঐচ্ছিক)") },
                                singleLine = true, modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (it.kind == 2) {
                            Text("প্রতি ছবি ${"%.1f".format(it.imageSec)} সেকেন্ড", fontSize = 12.sp)
                            Slider(
                                value = it.imageSec,
                                onValueChange = { v -> vm.autoUpdate(it.id) { x -> x.copy(imageSec = v) } },
                                valueRange = 2f..10f,
                            )
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(IMAGE_ANIM_NAMES.size) { a ->
                                    FilterChip(
                                        selected = it.anim == a,
                                        onClick = { vm.autoUpdate(it.id) { x -> x.copy(anim = a) } },
                                        label = { Text(IMAGE_ANIM_NAMES[a]) },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // ---------- ২. ক্যাপশন ----------
            Text("২. ক্যাপশন / হেডিং", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            OutlinedTextField(
                value = vm.autoCaptions,
                onValueChange = { vm.autoCaptions = it },
                label = { Text("প্রতি লাইনে একটা (সর্বোচ্চ ১০টা)") },
                minLines = 3, maxLines = 10, modifier = Modifier.fillMaxWidth(), enabled = !busy,
            )

            // ---------- ৩. ভয়েস ----------
            Text("৩. নিউজ ভয়েস", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = vm.autoVoiceMode == 0, onClick = { vm.autoVoiceMode = 0 }, label = { Text("স্ক্রিপ্ট থেকে") })
                FilterChip(selected = vm.autoVoiceMode == 1, onClick = { vm.autoVoiceMode = 1 }, label = { Text("রেকর্ড করা ভয়েস") })
                FilterChip(selected = vm.autoVoiceMode == 2, onClick = { vm.autoVoiceMode = 2 }, label = { Text("ভয়েস ছাড়া") })
            }
            if (vm.autoVoiceMode == 0) {
                KikiSelector(vm.tts)
                OutlinedTextField(
                    value = vm.autoScript,
                    onValueChange = { vm.autoScript = it },
                    label = { Text("নিউজ স্ক্রিপ্ট (প্রতি লাইনে একটা ভয়েস ক্লিপ)") },
                    minLines = 4, maxLines = 12, modifier = Modifier.fillMaxWidth(), enabled = !busy,
                )
                Text("উপরে বাছা ইঞ্জিনের ভয়েস ব্যবহার হবে। ফোনের TTS-এর ভয়েস, গতি, পিচ এডিটের 🎙 ভয়েস এ ঠিক করা যায়।", color = Color.Gray, fontSize = 11.sp)
            }
            if (vm.autoVoiceMode == 1) {
                Button(enabled = !busy, onClick = { voicePick.launch(arrayOf("audio/*", "video/*")) }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (vm.autoRecordedName == null) "📁 রেকর্ড করা ভয়েস বাছুন" else "বদলান: ${vm.autoRecordedName}")
                }
                Text("ভয়েস শুরু থেকে বসবে। স্পিচ ফুটেজের সময় ভয়েস নিজে মিউট হবে, তাই রেকর্ডিংয়ে স্পিচের জায়গায় ফাঁক রাখুন।", color = Color.Gray, fontSize = 11.sp)
            }

            vm.autoError?.let { Text(it, color = Accent, fontSize = 13.sp) }
            if (vm.autoBuilt && vm.clips.isNotEmpty()) {
                Button(enabled = !busy, onClick = onDone, modifier = Modifier.fillMaxWidth()) { Text("↩ আগের এডিট রেখে এডিটে ফিরুন") }
            }
            var confirmRebuild by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
            if (confirmRebuild) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { confirmRebuild = false },
                    title = { Text("আবার সাজাবেন?") },
                    text = { Text("নতুন করে সাজালে এডিট/ইমপোর্ট স্ক্রিনের সব বদল মুছে নতুন প্রজেক্ট হবে। (এডিটে আনডু দিয়ে ফেরানো যাবে)। শুধু ছবির সময় বদলাতে হলে ভিডিও ইমপোর্ট স্ক্রিনে ছবির নিচের স্লাইডার ব্যবহার করুন।") },
                    confirmButton = { TextButton(onClick = { confirmRebuild = false; vm.buildAuto(onDone) }) { Text("হ্যাঁ, আবার সাজান") } },
                    dismissButton = { TextButton(onClick = { confirmRebuild = false }) { Text("না") } },
                )
            }
            Button(
                enabled = !busy && vm.autoItems.isNotEmpty(),
                onClick = { if (vm.autoBuilt && vm.clips.isNotEmpty()) confirmRebuild = true else vm.buildAuto(onDone) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(vm.autoBusy ?: if (vm.autoBuilt) "🤖 নতুন করে সাজান (এডিট মুছবে)" else "🤖 অটো সাজিয়ে এডিটে যান") }
            Text(
                "অটো সাজানো ফুটেজের বিষয়বস্তু বোঝে না। আপনার দেওয়া ক্রম আর সময় ধরে সাজায়, ভয়েস স্পিচ এড়িয়ে বসে। তারপর এডিটে নিজে ঠিক করে নিন। সাজানোর সময় আগের এডিট প্রজেক্ট বদলে যায়।",
                color = Color.Gray, fontSize = 11.sp,
            )
            Text("এক্সপোর্ট: এডিট থেকে পেছনে গিয়ে ভিডিও ইমপোর্ট পেজের এক্সপোর্ট বাটন।", color = Color.Gray, fontSize = 11.sp,
                modifier = Modifier.padding(bottom = 32.dp))
        }
    }
}
