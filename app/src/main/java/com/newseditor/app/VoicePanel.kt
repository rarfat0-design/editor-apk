package com.newseditor.app

import android.content.Intent
import android.speech.tts.TextToSpeech
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi

/** 🎙 ভয়েস টুল: স্ক্রিপ্ট থেকে নিউজ ভয়েস বানানো, ভলিউম, ডাকিং */
@UnstableApi
@Composable
internal fun VoicePanel(
    vm: MainViewModel,
    headUs: Long,
    selVoice: Int,
    onSelectVoice: (Int) -> Unit,
    onVoiceRemoved: () -> Unit,
) {
    val ctx = LocalContext.current
    val tts = vm.tts
    var text by rememberSaveable { mutableStateOf("") }
    var splitMsg by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { tts.init() }
    val pickVoice = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) vm.importVoice(uri, headUs) }

    Text("নিজের রেকর্ড করা ভয়েস", fontWeight = FontWeight.Bold)
    Button(
        enabled = vm.voiceGen == null,
        onClick = { pickVoice.launch(arrayOf("audio/*", "video/*")) },
        modifier = Modifier.fillMaxWidth(),
    ) { Text(if (vm.voiceGen == "ডিকোড হচ্ছে") "ডিকোড হচ্ছে…" else "📁 রেকর্ড করা ভয়েস যোগ করুন (প্লেহেডের জায়গায়)") }
    Text(
        "mp3, m4a, wav, রেকর্ডারের ফাইল চলবে। ফাইল যোগ হলে ভয়েস লেনে বসে, টেনে সরানো ও তীর টেনে কাটা যায়।",
        color = Color.Gray, fontSize = 11.sp,
    )


    Text("নিউজ ভয়েস (স্ক্রিপ্ট থেকে)", fontWeight = FontWeight.Bold)
    KikiSelector(tts)

    if (tts.error != null && !tts.offPhone) {
        Text(tts.error ?: "", color = Accent, fontSize = 12.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                runCatching {
                    ctx.startActivity(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }) { Text("বাংলা ভয়েস ডাউনলোড") }
            OutlinedButton(onClick = {
                runCatching {
                    ctx.startActivity(Intent("com.android.settings.TTS_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }) { Text("TTS সেটিংস") }
        }
        TextButton(onClick = { tts.shutdown(); tts.init() }) { Text("আবার চেষ্টা করুন") }
    } else if (!tts.ready && !tts.offPhone) {
        Text("ভয়েস ইঞ্জিন চালু হচ্ছে…", color = Color.Gray, fontSize = 12.sp)
    } else {
        if (!tts.offPhone && tts.voices.size > 1) {
            Text("ভয়েস বেছে নিন", fontSize = 12.sp, color = Color.Gray)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(tts.voices.size) { i ->
                    val v = tts.voices[i]
                    FilterChip(
                        selected = tts.voiceName == v.name,
                        onClick = { tts.select(v) },
                        label = { Text("ভয়েস ${(i + 1).bn()}" + if (v.isNetworkConnectionRequired) " (নেট)" else "") },
                    )
                }
            }
        }
        Text("গতি: ${"%.2f".format(tts.rate)}x", fontSize = 12.sp)
        Slider(value = tts.rate, onValueChange = { tts.rate = it }, valueRange = 0.6f..1.4f)
        if (!tts.offPhone) {
            Text("পিচ (কম = গম্ভীর): ${"%.2f".format(tts.pitch)}", fontSize = 12.sp)
            Slider(value = tts.pitch, onValueChange = { tts.pitch = it }, valueRange = 0.6f..1.2f)
        }

        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text("নিউজ স্ক্রিপ্ট (প্রতি লাইনে একটা ভয়েস ক্লিপ)") },
            minLines = 4,
            maxLines = 10,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                text = vm.lines.filter { it.isNotBlank() }.joinToString("\n") { it.trim() }
            }) { Text("হেডিং স্ক্রিপ্ট থেকে নিন") }
            if (!tts.offPhone) OutlinedButton(
                enabled = text.isNotBlank(),
                onClick = { tts.speak(text.lines().firstOrNull { it.isNotBlank() } ?: "") },
            ) { Text("▶ নমুনা শুনুন") }
        }
        Button(
            enabled = vm.voiceGen == null && text.isNotBlank(),
            onClick = { vm.generateVoices(text.lines(), headUs) },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(vm.voiceGen?.let { "তৈরি হচ্ছে $it …" } ?: "🎙 ভয়েস বানিয়ে প্লেহেডের জায়গা থেকে বসান")
        }
        vm.voiceError?.let { Text(it, color = Accent, fontSize = 12.sp) }
    }

    // ---------- তৈরি ভয়েসের তালিকা ----------
    if (vm.voices.isNotEmpty()) {
        Text("ভয়েস ক্লিপ (টাইমলাইনের ভয়েস লেনে টেনে সরান, তীর টেনে ক্রপ করুন)", fontWeight = FontWeight.Bold, fontSize = 13.sp)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(vm.voices.size) { i ->
                FilterChip(
                    selected = i == selVoice,
                    onClick = { onSelectVoice(i) },
                    label = { Text("${(i + 1).bn()}. " + vm.voices[i].text.take(10)) },
                )
            }
        }
        val v = vm.voices.getOrNull(selVoice)
        if (v != null) {
            Text("এই ভয়েসের ভলিউম: ${(v.volume * 100).toInt().bn()}%")
            Slider(value = v.volume, onValueChange = { vm.setVoiceVolume(selVoice, it) }, valueRange = 0f..2f)
            Text(v.text, color = Color.Gray, fontSize = 12.sp, maxLines = 3)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    val ok = vm.splitVoice(selVoice, headUs)
                    if (!ok) splitMsg = "প্লেহেড এই ভয়েসের ভেতরে (কিনারা থেকে একটু দূরে) নিয়ে আবার চাপুন"
                    else splitMsg = null
                }) { Text("✂ ভয়েস স্প্লিট (প্লেহেডে)") }
                OutlinedButton(onClick = {
                    vm.removeVoice(selVoice)
                    onVoiceRemoved()
                }) { Text("🗑 ডিলিট", color = Accent) }
            }
            splitMsg?.let { Text(it, color = Accent, fontSize = 12.sp) }
        }
        if (vm.speechRanges().isNotEmpty()) {
            OutlinedButton(onClick = { vm.arrangeAroundSpeech() }) { Text("🎤 স্পিচের নিচের ভয়েস কেটে পরের ফুটেজে সরান") }
            Text("🎤 স্পিচ চিহ্নিত করলে বা ভয়েস বানালে এটা নিজে হয়। টেনে সরানোর পর দরকার হলে এটা চাপুন।", color = Color.Gray, fontSize = 11.sp)
        }
    }

    // ---------- অটো ভলিউম কমানো ----------
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Switch(checked = vm.duckOn, onCheckedChange = { vm.updateDuckOn(it) })
        Text("ভয়েস থাকলে ভিডিওর শব্দ নিজে কমবে", fontSize = 13.sp)
    }
    if (vm.duckOn) {
        Text("ভয়েসের সময় ভিডিওর শব্দ থাকবে: ${(vm.duckLevel * 100).toInt().bn()}%", fontSize = 12.sp)
        Slider(value = vm.duckLevel, onValueChange = { vm.updateDuckLevel(it) }, valueRange = 0f..0.6f)
    }
    Text(
        "ভয়েসের মান ফোনের টেক্সট-টু-স্পিচ ইঞ্জিনের ওপর নির্ভর করে (Google TTS এর বাংলা ভয়েস সবচেয়ে ভালো)। ইন্টারনেট ছাড়া চালাতে অফলাইন ভয়েস ডাউনলোড করে রাখুন।",
        color = Color.Gray, fontSize = 11.sp,
    )
}
