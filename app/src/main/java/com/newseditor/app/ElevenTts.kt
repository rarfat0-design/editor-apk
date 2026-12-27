package com.newseditor.app

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** ElevenLabs (পেইড, ইন্টারনেট লাগে) দিয়ে ভয়েস তৈরি। API key ফোনেই থাকে। */
object Eleven {
    const val MODEL = "eleven_v4"
    private const val BASE = "https://api.elevenlabs.io/v1"
    private const val RATE = 24000

    var apiKey by mutableStateOf("")
    var voiceId by mutableStateOf("")
    var stability by mutableFloatStateOf(0.5f)
    var error by mutableStateOf<String?>(null)
    var busy by mutableStateOf<String?>(null)
    var voices by mutableStateOf<List<Pair<String, String>>>(emptyList())
    private var player: android.media.MediaPlayer? = null

    val configured: Boolean get() = apiKey.isNotBlank() && voiceId.isNotBlank()

    private fun prefs(c: Context) = c.getSharedPreferences("news_editor", Context.MODE_PRIVATE)

    fun load(c: Context) {
        val p = prefs(c)
        apiKey = p.getString("eleven_key", "") ?: ""
        voiceId = p.getString("eleven_voice", "") ?: ""
        stability = p.getFloat("eleven_stab", 0.5f)
    }

    fun save(c: Context) {
        prefs(c).edit().putString("eleven_key", apiKey.trim()).putString("eleven_voice", voiceId.trim()).putFloat("eleven_stab", stability).apply()
    }

    private fun errorText(code: Int, body: String): String {
        val detail = runCatching {
            val d = JSONObject(body).opt("detail")
            if (d is JSONObject) d.optString("message") else d?.toString() ?: ""
        }.getOrDefault("")
        val hint = when (code) {
            401 -> "API key ভুল"
            402, 429 -> "ব্যালেন্স/কোটা শেষ বা অনুরোধ বেশি"
            404 -> "ভয়েস আইডি পাওয়া যায়নি"
            422 -> "অনুরোধে ভুল"
            else -> "সমস্যা"
        }
        return "ElevenLabs: $hint (HTTP $code)" + if (detail.isNotBlank()) " – $detail" else ""
    }

    /** আপনার অ্যাকাউন্টের ভয়েসের তালিকা আনে */
    suspend fun fetchVoices(c: Context) = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) { error = "আগে API key দিন"; return@withContext }
        busy = "ভয়েস তালিকা আনা হচ্ছে…"
        error = null
        try {
            val conn = URL("$BASE/voices").openConnection() as HttpURLConnection
            conn.setRequestProperty("xi-api-key", apiKey.trim())
            conn.connectTimeout = 20000
            conn.readTimeout = 30000
            if (conn.responseCode != 200) {
                error = errorText(conn.responseCode, conn.errorStream?.bufferedReader()?.readText() ?: "")
            } else {
                val arr: JSONArray = JSONObject(conn.inputStream.bufferedReader().readText()).getJSONArray("voices")
                voices = (0 until arr.length()).map { arr.getJSONObject(it).let { o -> o.getString("voice_id") to o.optString("name", "ভয়েস") } }
                if (voices.isEmpty()) error = "অ্যাকাউন্টে কোনো ভয়েস নেই। ElevenLabs সাইটে Voice Library থেকে 'My Voices'-এ ভয়েস যোগ করুন।"
                else if (voiceId.isBlank()) voiceId = voices.first().first
                save(c)
            }
        } catch (e: Exception) {
            error = "নেট সমস্যা: ${e.message}"
        } finally {
            busy = null
        }
    }

    /** text কে মনো 16-bit WAV ফাইলে বানায়। speed 0.7–1.2 এর মধ্যে। সফল হলে true */
    suspend fun synth(text: String, out: File, speed: Float): Boolean = withContext(Dispatchers.IO) {
        if (!configured) { error = "ElevenLabs API key বা ভয়েস আইডি দেওয়া হয়নি"; return@withContext false }
        try {
            val body = JSONObject()
                .put("text", text)
                .put("model_id", MODEL)
                .put(
                    "voice_settings",
                    JSONObject().put("stability", stability.toDouble()).put("similarity_boost", 0.75).put("speed", speed.coerceIn(0.7f, 1.2f).toDouble()),
                )
            val conn = URL("$BASE/text-to-speech/${voiceId.trim()}?output_format=pcm_$RATE").openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = 20000
            conn.readTimeout = 120000
            conn.setRequestProperty("xi-api-key", apiKey.trim())
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode != 200) {
                error = errorText(conn.responseCode, conn.errorStream?.bufferedReader()?.readText() ?: "")
                return@withContext false
            }
            val pcm = conn.inputStream.readBytes()
            if (pcm.size < 2000) { error = "ElevenLabs থেকে অডিও আসেনি"; return@withContext false }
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
        val f = File(ctx.cacheDir, "eleven_sample.wav")
        val ok = synth("ঢাকার মিরপুরে আজ সকালে সড়ক দুর্ঘটনায় ১২ জন আহত হয়েছেন। প্রধানমন্ত্রী বলেছেন, রাষ্ট্রীয় উন্নয়ন অব্যাহত থাকবে।", f, speed)
        busy = null
        if (!ok) return
        withContext(Dispatchers.Main) {
            runCatching { player?.release() }
            player = android.media.MediaPlayer().apply { setDataSource(f.path); prepare(); start() }
        }
    }
}

/** ElevenLabs এর সেটিং অংশ (ভয়েস ইঞ্জিন বাছার নিচে দেখায়) */
@Composable
fun ElevenPanel(speed: Float) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    androidx.compose.runtime.LaunchedEffect(Unit) { Eleven.load(ctx) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("ElevenLabs পেইড। প্রতিটা ভয়েস তৈরিতে আপনার অ্যাকাউন্টের অক্ষর কোটা খরচ হবে, নেট লাগবে।", fontSize = 11.sp, color = Color.Gray)
        OutlinedTextField(
            value = Eleven.apiKey,
            onValueChange = { Eleven.apiKey = it; Eleven.save(ctx) },
            label = { Text("ElevenLabs API key") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedButton(enabled = Eleven.busy == null, onClick = { scope.launch { Eleven.fetchVoices(ctx) } }) {
            Text(Eleven.busy ?: "আমার ভয়েসের তালিকা আনুন")
        }
        if (Eleven.voices.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(Eleven.voices.size) { i ->
                    val (id, name) = Eleven.voices[i]
                    FilterChip(selected = Eleven.voiceId == id, onClick = { Eleven.voiceId = id; Eleven.save(ctx) }, label = { Text(name) })
                }
            }
        }
        OutlinedTextField(
            value = Eleven.voiceId,
            onValueChange = { Eleven.voiceId = it; Eleven.save(ctx) },
            label = { Text("ভয়েস আইডি (তালিকা থেকে বা নিজে পেস্ট করুন)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Text("স্থিরতা: ${"%.2f".format(Eleven.stability)} (কম = বেশি অভিব্যক্তি, বেশি = সমান সুর)", fontSize = 12.sp)
        Slider(value = Eleven.stability, onValueChange = { Eleven.stability = it }, onValueChangeFinished = { Eleven.save(ctx) }, valueRange = 0f..1f)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(enabled = Eleven.configured && Eleven.busy == null, onClick = { scope.launch { Eleven.playSample(ctx, speed) } }) { Text("▶ নমুনা শুনুন") }
        }
        Eleven.error?.let { Text(it, fontSize = 12.sp, color = com.newseditor.app.Accent) }
    }
}
