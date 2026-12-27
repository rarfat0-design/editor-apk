package com.newseditor.app

import android.content.Context
import android.util.Base64
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** ক্লাউড TTS প্রোভাইডারের বর্ণনা */
data class CloudProvider(
    val id: String,
    val label: String,
    val voices: List<String>,
    val defaultVoice: String,
    val extraLabel: String?,
    val defaultExtra: String,
    val note: String,
)

val CLOUD_PROVIDERS = listOf(
    CloudProvider(
        "gemini", "Gemini TTS", listOf("Kore", "Charon", "Puck", "Fenrir", "Aoede", "Orus", "Zephyr", "Leda"), "Kore",
        "মডেলের নাম", "gemini-2.5-flash-preview-tts",
        "Google AI Studio (aistudio.google.com) থেকে API key নিন। মডেলের নাম বদলালে এখানে নতুন নাম লিখুন। স্পিড স্লাইডার কাজ করে না।",
    ),
    CloudProvider(
        "openai", "OpenAI TTS", listOf("alloy", "ash", "coral", "echo", "onyx", "nova", "sage", "shimmer", "verse"), "onyx",
        "মডেলের নাম", "gpt-4o-mini-tts",
        "platform.openai.com থেকে API key নিন। বাংলায় মান মাঝারি।",
    ),
    CloudProvider(
        "azure", "Azure TTS", listOf("bn-BD-PradeepNeural", "bn-BD-NabanitaNeural", "bn-IN-BashkarNeural", "bn-IN-TanishaaNeural"), "bn-BD-PradeepNeural",
        "Region (যেমন southeastasia)", "southeastasia",
        "Azure Speech রিসোর্স থেকে key ও region নিন। Pradeep পুরুষ কণ্ঠ, Nabanita নারী কণ্ঠ।",
    ),
    CloudProvider(
        "google", "Google Cloud TTS", listOf("bn-IN-Wavenet-A", "bn-IN-Wavenet-B", "bn-IN-Standard-A", "bn-IN-Standard-B"), "bn-IN-Wavenet-B",
        null, "",
        "Google Cloud Console-এ Text-to-Speech API চালু করে API key নিন। ভয়েসের নাম নিচের বাক্সে নিজেও লিখতে পারেন।",
    ),
)

/**
 * ElevenLabs ছাড়া অন্য ক্লাউড API দিয়ে ভয়েস তৈরি। প্রতিটা প্রোভাইডারের key একবার দিলেই ফোনে সেভ থাকে।
 */
object CloudTts {
    private const val RATE = 24000
    var active by mutableStateOf("")          // সক্রিয় প্রোভাইডারের id, ফাঁকা = কোনোটাই নয়
    val keys = mutableStateMapOf<String, String>()
    val voiceOf = mutableStateMapOf<String, String>()
    val extraOf = mutableStateMapOf<String, String>()
    var error by mutableStateOf<String?>(null)
    var busy by mutableStateOf<String?>(null)
    private var player: android.media.MediaPlayer? = null

    private fun prefs(c: Context) = c.getSharedPreferences("news_editor", Context.MODE_PRIVATE)

    fun provider(id: String): CloudProvider? = CLOUD_PROVIDERS.firstOrNull { it.id == id }

    fun configured(): Boolean = active.isNotBlank() && !keys[active].isNullOrBlank()

    fun load(c: Context) {
        val p = prefs(c)
        active = p.getString("cloud_active", "") ?: ""
        for (pr in CLOUD_PROVIDERS) {
            keys[pr.id] = p.getString("cloud_${pr.id}_key", "") ?: ""
            voiceOf[pr.id] = p.getString("cloud_${pr.id}_voice", pr.defaultVoice) ?: pr.defaultVoice
            extraOf[pr.id] = p.getString("cloud_${pr.id}_extra", pr.defaultExtra) ?: pr.defaultExtra
        }
    }

    fun save(c: Context) {
        val e = prefs(c).edit().putString("cloud_active", active)
        for (pr in CLOUD_PROVIDERS) {
            e.putString("cloud_${pr.id}_key", (keys[pr.id] ?: "").trim())
            e.putString("cloud_${pr.id}_voice", (voiceOf[pr.id] ?: pr.defaultVoice).trim())
            e.putString("cloud_${pr.id}_extra", (extraOf[pr.id] ?: pr.defaultExtra).trim())
        }
        e.apply()
    }

    fun setActive(c: Context, id: String) {
        active = id
        error = null
        prefs(c).edit().putString("cloud_active", id).apply()
    }

    private fun httpError(name: String, code: Int, body: String): String {
        val detail = runCatching {
            val j = JSONObject(body)
            val e = j.opt("error")
            if (e is JSONObject) e.optString("message") else (e?.toString() ?: j.optString("message"))
        }.getOrDefault(body.take(200)).take(300)
        val hint = when (code) {
            400 -> "অনুরোধে ভুল (মডেল/ভয়েসের নাম দেখুন)"
            401, 403 -> "API key ভুল বা অনুমতি নেই"
            404 -> "মডেল বা ভয়েস পাওয়া যায়নি"
            429 -> "কোটা শেষ বা অনুরোধ বেশি"
            else -> "সমস্যা"
        }
        return "$name: $hint (HTTP $code)" + if (detail.isNotBlank()) " – $detail" else ""
    }

    private fun post(url: String, headers: Map<String, String>, body: ByteArray): Pair<Int, ByteArray> {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 20000
        conn.readTimeout = 180000
        for ((k, v) in headers) conn.setRequestProperty(k, v)
        conn.outputStream.use { it.write(body) }
        val code = conn.responseCode
        val data = (if (code in 200..299) conn.inputStream else conn.errorStream)?.readBytes() ?: ByteArray(0)
        return code to data
    }

    private fun xmlEscape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    /** text কে মনো 16-bit 24kHz WAV ফাইলে বানায়। সফল হলে true */
    suspend fun synth(text: String, out: File, speed: Float): Boolean = withContext(Dispatchers.IO) {
        val pr = provider(active)
        val key = (keys[active] ?: "").trim()
        if (pr == null || key.isBlank()) { error = "API key দেওয়া হয়নি"; return@withContext false }
        val voice = (voiceOf[pr.id] ?: pr.defaultVoice).trim()
        val extra = (extraOf[pr.id] ?: pr.defaultExtra).trim()
        try {
            val pcm: ByteArray? = when (pr.id) {
                "gemini" -> {
                    val model = extra.ifBlank { pr.defaultExtra }
                    val prompt = "নিউজ চ্যানেলের পেশাদার উপস্থাপকের মতো স্পষ্ট, গম্ভীর ও স্বাভাবিক গতিতে বাংলায় পড়ুন, দাঁড়ির পর হালকা বিরতি দিন:\n$text"
                    val body = JSONObject()
                        .put("contents", org.json.JSONArray().put(JSONObject().put("parts", org.json.JSONArray().put(JSONObject().put("text", prompt)))))
                        .put(
                            "generationConfig",
                            JSONObject()
                                .put("responseModalities", org.json.JSONArray().put("AUDIO"))
                                .put(
                                    "speechConfig",
                                    JSONObject().put("voiceConfig", JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", voice))),
                                ),
                        )
                    val (code, data) = post(
                        "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent",
                        mapOf("Content-Type" to "application/json", "x-goog-api-key" to key), body.toString().toByteArray(),
                    )
                    if (code != 200) { error = httpError(pr.label, code, String(data)); null }
                    else {
                        val b64 = JSONObject(String(data)).optJSONArray("candidates")?.optJSONObject(0)
                            ?.optJSONObject("content")?.optJSONArray("parts")?.optJSONObject(0)
                            ?.optJSONObject("inlineData")?.optString("data")
                        if (b64.isNullOrBlank()) { error = "Gemini থেকে অডিও আসেনি (মডেলের নাম দেখুন)"; null }
                        else Base64.decode(b64, Base64.DEFAULT)
                    }
                }
                "openai" -> {
                    val body = JSONObject()
                        .put("model", extra.ifBlank { pr.defaultExtra })
                        .put("input", text)
                        .put("voice", voice)
                        .put("response_format", "pcm")
                        .put("speed", speed.coerceIn(0.5f, 1.5f).toDouble())
                    if (extra.contains("gpt-4o")) body.put("instructions", "Read like a professional Bengali TV news anchor: clear, steady, serious, short pause after each sentence.")
                    val (code, data) = post(
                        "https://api.openai.com/v1/audio/speech",
                        mapOf("Content-Type" to "application/json", "Authorization" to "Bearer $key"), body.toString().toByteArray(),
                    )
                    if (code != 200) { error = httpError(pr.label, code, String(data)); null } else data
                }
                "azure" -> {
                    val region = extra.ifBlank { pr.defaultExtra }
                    val rate = ((speed - 1f) * 100).toInt().coerceIn(-50, 50)
                    val lang = voice.take(5)
                    val ssml = "<speak version='1.0' xml:lang='$lang' xmlns='http://www.w3.org/2001/10/synthesis'>" +
                        "<voice name='$voice'><prosody rate='${if (rate >= 0) "+" else ""}$rate%'>${xmlEscape(text)}</prosody></voice></speak>"
                    val (code, data) = post(
                        "https://$region.tts.speech.microsoft.com/cognitiveservices/v1",
                        mapOf(
                            "Content-Type" to "application/ssml+xml",
                            "Ocp-Apim-Subscription-Key" to key,
                            "X-Microsoft-OutputFormat" to "raw-24khz-16bit-mono-pcm",
                            "User-Agent" to "NewsEditor",
                        ),
                        ssml.toByteArray(),
                    )
                    if (code != 200) { error = httpError(pr.label, code, String(data)); null } else data
                }
                "google" -> {
                    val body = JSONObject()
                        .put("input", JSONObject().put("text", text))
                        .put("voice", JSONObject().put("languageCode", voice.take(5)).put("name", voice))
                        .put("audioConfig", JSONObject().put("audioEncoding", "LINEAR16").put("sampleRateHertz", RATE).put("speakingRate", speed.coerceIn(0.5f, 1.5f).toDouble()))
                    val (code, data) = post(
                        "https://texttospeech.googleapis.com/v1/text:synthesize",
                        mapOf("Content-Type" to "application/json", "X-Goog-Api-Key" to key), body.toString().toByteArray(),
                    )
                    if (code != 200) { error = httpError(pr.label, code, String(data)); null }
                    else {
                        val b64 = JSONObject(String(data)).optString("audioContent")
                        if (b64.isBlank()) { error = "Google থেকে অডিও আসেনি"; null }
                        else {
                            val wav = Base64.decode(b64, Base64.DEFAULT)
                            // LINEAR16 উত্তরে ৪৪ বাইটের WAV হেডার থাকে, কেটে বাদ দিই
                            if (wav.size > 44 && String(wav, 0, 4) == "RIFF") wav.copyOfRange(44, wav.size) else wav
                        }
                    }
                }
                else -> { error = "অজানা প্রোভাইডার"; null }
            }
            if (pcm == null) return@withContext false
            if (pcm.size < 2000) { error = "${pr.label} থেকে খুব ছোট অডিও এসেছে"; return@withContext false }
            error = null
            writeWav(out, pcm)
            true
        } catch (e: Exception) {
            error = "নেট সমস্যা: ${e.message}"
            false
        }
    }

    private fun writeWav(f: File, pcm: ByteArray) {
        f.parentFile?.mkdirs()
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()).putInt(36 + pcm.size).put("WAVE".toByteArray())
        h.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(RATE).putInt(RATE * 2).putShort(2).putShort(16)
        h.put("data".toByteArray()).putInt(pcm.size)
        FileOutputStream(f).use { it.write(h.array()); it.write(pcm) }
    }

    suspend fun playSample(ctx: Context, speed: Float) {
        busy = "নমুনা তৈরি হচ্ছে…"
        val f = File(ctx.cacheDir, "cloud_sample.wav")
        val ok = synth("ঢাকার মিরপুরে আজ সকালে সড়ক দুর্ঘটনায় ১২ জন আহত হয়েছেন। প্রধানমন্ত্রী বলেছেন, রাষ্ট্রীয় উন্নয়ন অব্যাহত থাকবে।", f, speed)
        busy = null
        if (!ok) return
        withContext(Dispatchers.Main) {
            runCatching { player?.release() }
            player = android.media.MediaPlayer().apply { setDataSource(f.path); prepare(); start() }
        }
    }
}

/** অন্য ক্লাউড API-এর সেটিং। প্রতিটা প্রোভাইডারের key আলাদা সেভ থাকে, একবার দিলেই হয়। */
@Composable
fun CloudPanel(speed: Float) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val pr = CloudTts.provider(CloudTts.active) ?: CLOUD_PROVIDERS.first()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("প্রোভাইডার বাছুন (key একবার দিলেই সেভ থাকে)", fontSize = 11.sp, color = Color.Gray)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(CLOUD_PROVIDERS.size) { i ->
                val p = CLOUD_PROVIDERS[i]
                val has = !CloudTts.keys[p.id].isNullOrBlank()
                FilterChip(
                    selected = CloudTts.active == p.id,
                    onClick = { CloudTts.setActive(ctx, p.id) },
                    label = { Text((if (has) "✓ " else "") + p.label) },
                )
            }
        }
        Text(pr.note + " প্রতিটা ভয়েসে আপনার অ্যাকাউন্টের খরচ হবে, নেট লাগবে।", fontSize = 11.sp, color = Color.Gray)
        OutlinedTextField(
            value = CloudTts.keys[pr.id] ?: "",
            onValueChange = { CloudTts.keys[pr.id] = it; CloudTts.save(ctx) },
            label = { Text("${pr.label} API key") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )
        if (pr.extraLabel != null) {
            OutlinedTextField(
                value = CloudTts.extraOf[pr.id] ?: pr.defaultExtra,
                onValueChange = { CloudTts.extraOf[pr.id] = it; CloudTts.save(ctx) },
                label = { Text(pr.extraLabel) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(pr.voices.size) { i ->
                val v = pr.voices[i]
                FilterChip(
                    selected = (CloudTts.voiceOf[pr.id] ?: pr.defaultVoice) == v,
                    onClick = { CloudTts.voiceOf[pr.id] = v; CloudTts.save(ctx) },
                    label = { Text(v) },
                )
            }
        }
        OutlinedTextField(
            value = CloudTts.voiceOf[pr.id] ?: pr.defaultVoice,
            onValueChange = { CloudTts.voiceOf[pr.id] = it; CloudTts.save(ctx) },
            label = { Text("ভয়েসের নাম (নিজে লিখতেও পারেন)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                enabled = CloudTts.configured() && CloudTts.busy == null,
                onClick = { scope.launch { CloudTts.playSample(ctx, speed) } },
            ) { Text(CloudTts.busy ?: "▶ নমুনা শুনুন") }
        }
        CloudTts.error?.let { Text(it, fontSize = 12.sp, color = Accent) }
    }
}
