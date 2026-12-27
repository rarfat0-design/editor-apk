package com.newseditor.app

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.Normalizer

class KikiModel(val id: String, val label: String, val repo: String, val modelFile: String, val tokensFile: String, val note: String)

/**
 * অফলাইন বাংলা নিউজ ভয়েস (VITS, sherpa-onnx দিয়ে চলে)। প্রতিটা মডেল ~১১৪ MB, নেট থেকে একবার নামে, তারপর অফলাইন।
 * সব মডেল demoqqq-এর Hugging Face রিপো থেকে (লাইসেন্স ঘোষণা নেই)।
 */
val KIKI_MODELS = listOf(
    KikiModel("merged-news", "মার্জড নিউজ", "banglatts-merged-news", "model_fullmeta.onnx", "tokens_sherpa.txt", "দুই নিউজ ভয়েস মিলিয়ে বানানো, লেখকের শুনে দেখা পরীক্ষায় সেরা"),
    KikiModel("triple-combined", "ট্রিপল কম্বাইনড", "banglatts-triple-combined", "model.onnx", "tokens_sherpa.txt", "সবচেয়ে বেশি ডেটায় (৪৮০ মিনিট) বানানো"),
    KikiModel("combined-news", "কম্বাইনড নিউজ", "banglatts-combined-news", "model.onnx", "tokens.txt", "যুক্তবর্ণ, সংখ্যা, টাকা, সাল দিয়ে বিশেষভাবে ট্রেনিং"),
    KikiModel("kiki-big", "কিকি বিগ", "banglatts-kiki-big-rerecord", "model.onnx", "tokens_sherpa.txt", "নতুন স্পিকার, ২২০ মিনিট"),
    KikiModel("kiki-rakib", "কিকি+রাকিব ব্লেন্ড", "banglatts-kiki-rakib-blend", "model.onnx", "tokens_sherpa.txt", "দুই ভয়েসের মিশ্রণ"),
    KikiModel("akib-v2", "আকিব v2", "banglatts-akib-v2", "model.onnx", "tokens_sherpa.txt", "আলাদা পুরুষ কণ্ঠ"),
    KikiModel("kiki-v2", "কিকি v2", "banglatts-kiki-v2", "model.onnx", "tokens_sherpa.txt", "আগের ভয়েস"),
)

object Kiki {
    private const val SAMPLE = "ঢাকার মিরপুরে আজ সকালে সড়ক দুর্ঘটনায় ১২ জন আহত হয়েছেন। প্রধানমন্ত্রী বলেছেন, রাষ্ট্রীয় উন্নয়ন অব্যাহত থাকবে।"

    var selected by mutableStateOf(KIKI_MODELS[0]); private set
    var noise by mutableFloatStateOf(0.667f); private set
    /** দাঁড়ি/প্রশ্নচিহ্নের পর বিরতি (সেকেন্ড); কমার পর এর অর্ধেক */
    var pause by mutableFloatStateOf(0.4f); private set
    var ready by mutableStateOf(false); private set
    var progress by mutableFloatStateOf(0f); private set
    var busy by mutableStateOf<String?>(null); private set
    var error by mutableStateOf<String?>(null); private set
    val downloaded = mutableStateMapOf<String, Boolean>()

    private var engine: OfflineTts? = null
    private var engineKey = ""
    private var player: android.media.MediaPlayer? = null
    private fun root(ctx: Context) = File(ctx.filesDir, "kiki").apply { mkdirs() }
    private fun dir(ctx: Context, m: KikiModel = selected) = File(root(ctx), m.id).apply { mkdirs() }
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("news_editor", Context.MODE_PRIVATE)

    fun refresh(ctx: Context) {
        // আগের ভার্সনের ফাইল (সরাসরি kiki/ ফোল্ডারে) থাকলে কিকি v2 এর ফোল্ডারে সরানো
        val old = File(root(ctx), "model.onnx")
        if (old.exists()) {
            val d = dir(ctx, KIKI_MODELS.last())
            old.renameTo(File(d, "model.onnx"))
            File(root(ctx), "tokens_sherpa.txt").renameTo(File(d, "tokens.txt"))
        }
        val p = prefs(ctx)
        val id = p.getString("kiki_model", null)
        KIKI_MODELS.firstOrNull { it.id == id }?.let { selected = it }
        noise = p.getFloat("kiki_noise", 0.667f)
        pause = p.getFloat("kiki_pause", 0.4f)
        for (m in KIKI_MODELS) downloaded[m.id] = has(ctx, m)
        ready = downloaded[selected.id] == true
    }

    private fun has(ctx: Context, m: KikiModel): Boolean {
        val d = dir(ctx, m)
        return File(d, "model.onnx").let { it.exists() && it.length() > 1_000_000 } && File(d, "tokens.txt").exists()
    }

    fun select(ctx: Context, m: KikiModel) {
        selected = m
        prefs(ctx).edit().putString("kiki_model", m.id).apply()
        error = null
        ready = downloaded[m.id] == true
    }

    fun setPause(ctx: Context, v: Float) {
        pause = v
        prefs(ctx).edit().putFloat("kiki_pause", v).apply()
    }

    fun setNoise(ctx: Context, v: Float) {
        noise = v
        prefs(ctx).edit().putFloat("kiki_noise", v).apply()
    }

    /** নেট থেকে বাছা মডেল নামায় */
    suspend fun download(ctx: Context) = withContext(Dispatchers.IO) {
        if (busy != null) return@withContext
        val m = selected
        busy = "ডাউনলোড হচ্ছে…"
        error = null
        progress = 0f
        try {
            val d = dir(ctx, m)
            val base = "https://huggingface.co/demoqqq/${m.repo}/resolve/main/"
            fetch(base + m.tokensFile, File(d, "tokens.txt"), 0f, 0.02f)
            fetch(base + m.modelFile, File(d, "model.onnx"), 0.02f, 1f)
            engine = null
        } catch (e: Exception) {
            error = "ডাউনলোড হয়নি (${e.message ?: "নেট সমস্যা"})। নেট দেখে আবার চেষ্টা করুন, বা ফাইল দুটো নিজে নামিয়ে 'ফাইল থেকে যোগ করুন' ব্যবহার করুন।"
        } finally {
            busy = null
            refresh(ctx)
        }
    }

    private fun fetch(url: String, out: File, p0: Float, p1: Float) {
        val tmp = File(out.path + ".part")
        var conn = URL(url).openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = true
        conn.connectTimeout = 20000
        conn.readTimeout = 30000
        var hops = 0
        while (conn.responseCode in 300..399 && hops < 5) {
            val loc = conn.getHeaderField("Location") ?: break
            conn.disconnect()
            conn = URL(URL(url), loc).openConnection() as HttpURLConnection
            conn.connectTimeout = 20000
            conn.readTimeout = 30000
            hops++
        }
        if (conn.responseCode != 200) throw RuntimeException("HTTP ${conn.responseCode}")
        val total = conn.contentLengthLong
        conn.inputStream.use { ins ->
            FileOutputStream(tmp).use { os ->
                val buf = ByteArray(64 * 1024)
                var got = 0L
                while (true) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    os.write(buf, 0, n)
                    got += n
                    if (total > 0) progress = p0 + (p1 - p0) * (got.toFloat() / total)
                }
            }
        }
        out.delete()
        if (!tmp.renameTo(out)) throw RuntimeException("ফাইল সেভ হয়নি")
        progress = p1
    }

    /** নিজে নামানো .onnx ও tokens .txt ফাইল বেছে নিলে বাছা মডেলের ফোল্ডারে কপি করে */
    suspend fun importFiles(ctx: Context, uris: List<Uri>) = withContext(Dispatchers.IO) {
        error = null
        busy = "ফাইল কপি হচ্ছে…"
        try {
            val d = dir(ctx)
            for (u in uris) {
                var name = ""
                ctx.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) name = it.getString(0) ?: ""
                }
                val target = when {
                    name.endsWith(".onnx", true) -> "model.onnx"
                    name.contains("token", true) && name.endsWith(".txt", true) -> "tokens.txt"
                    else -> null
                } ?: continue
                // tokens_sherpa.txt থাকলে সেটাই নেওয়া হয়, সাধারণ tokens.txt তার ওপর বসে না
                if (target == "tokens.txt" && !name.contains("sherpa", true) && uris.any { x ->
                        var n2 = ""
                        ctx.contentResolver.query(x, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                            if (c.moveToFirst()) n2 = c.getString(0) ?: ""
                        }
                        n2.contains("sherpa", true)
                    }
                ) continue
                ctx.contentResolver.openInputStream(u)?.use { ins ->
                    FileOutputStream(File(d, target)).use { ins.copyTo(it) }
                }
            }
            engine = null
        } catch (e: Exception) {
            error = "ফাইল কপি হয়নি: ${e.message}"
        } finally {
            busy = null
            refresh(ctx)
            if (!ready) error = error ?: "model.onnx আর tokens ফাইল দুটোই একসাথে বাছুন"
        }
    }

    fun delete(ctx: Context) {
        engine = null
        dir(ctx).deleteRecursively()
        refresh(ctx)
    }

    private fun load(ctx: Context): OfflineTts {
        val key = selected.id + "|" + noise
        engine?.let { if (engineKey == key) return it }
        runCatching { engine?.free() }
        val d = dir(ctx)
        val cfg = OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                vits = OfflineTtsVitsModelConfig(
                    model = File(d, "model.onnx").path,
                    tokens = File(d, "tokens.txt").path,
                    noiseScale = noise,
                    noiseScaleW = 0.8f,
                    lengthScale = 1.0f,
                ),
                numThreads = 4,
                debug = false,
                provider = "cpu",
            ),
            maxNumSentences = 1,
            silenceScale = 0.2f,
        )
        return OfflineTts(null, cfg).also { engine = it; engineKey = key }
    }

    /** টেক্সট ঠিক করা: য়/ড়/ঢ় ভেঙে বেস+নুক্তা, ইংরেজি সংখ্যা বাংলা সংখ্যায় */
    private fun prep(text: String): String {
        var t = Normalizer.normalize(text, Normalizer.Form.NFC)
        t = t.replace("\u09DF", "\u09AF\u09BC").replace("\u09DC", "\u09A1\u09BC").replace("\u09DD", "\u09A2\u09BC")
        val sb = StringBuilder()
        for (c in t) sb.append(if (c in '0'..'9') ('\u09E6' + (c - '0')) else c)
        return sb.toString().trim()
    }

    /** text কে মনো 16-bit WAV ফাইলে বানায়। speed 1.0 = স্বাভাবিক। সফল হলে true */
    suspend fun synth(ctx: Context, text: String, out: File, speed: Float): Boolean = withContext(Dispatchers.Default) {
        try {
            val tts = load(ctx)
            val clean = prep(text)
            if (clean.isEmpty()) return@withContext false
            // দাঁড়ি, প্রশ্ন, বিস্ময়ে থামা; কমায় অর্ধেক থামা। প্রতিটা অংশ আলাদা বানিয়ে মাঝে নীরবতা জোড়া হয়
            val parts = splitForPause(clean)
            val sp = speed.coerceIn(0.5f, 2f)
            var rate = 22050
            val out2 = ArrayList<FloatArray>()
            for ((chunk, gapSec) in parts) {
                val a = tts.generate(chunk, 0, sp)
                if (a.samples.isEmpty()) continue
                rate = a.sampleRate
                out2.add(a.samples)
                if (gapSec > 0f) out2.add(FloatArray((gapSec * rate).toInt()))
            }
            if (out2.isEmpty()) return@withContext false
            // শেষের বাড়তি নীরবতা বাদ
            if (out2.size > 1 && out2.last().all { it == 0f }) out2.removeAt(out2.lastIndex)
            val total = out2.sumOf { it.size }
            val all = FloatArray(total)
            var pos = 0
            for (x in out2) { System.arraycopy(x, 0, all, pos, x.size); pos += x.size }
            writeWav(out, all, rate)
            true
        } catch (e: Throwable) {
            error = "ভয়েস চালাতে সমস্যা: ${e.message}"
            false
        }
    }

    /** টেক্সটকে (অংশ, পরের বিরতি) তে ভাগ করে। সংখ্যার মাঝের . আর , ভাঙে না */
    private fun splitForPause(t: String): List<Pair<String, Float>> {
        val res = ArrayList<Pair<String, Float>>()
        val sb = StringBuilder()
        fun flush(gap: Float) {
            val c = sb.toString().trim()
            sb.setLength(0)
            if (c.any { it.isLetterOrDigit() }) res.add(c to gap)
        }
        var i = 0
        while (i < t.length) {
            val c = t[i]
            sb.append(c)
            val next = t.getOrNull(i + 1)
            val boundary = next == null || next.isWhitespace()
            when {
                c == '\n' -> flush(pause * 1.5f)
                c == '\u0964' || c == '?' || c == '!' -> flush(pause)
                c == '.' && boundary -> flush(pause)
                (c == ',' || c == ';' || c == ':' || c == '\u2014') && boundary -> flush(pause * 0.5f)
            }
            i++
        }
        flush(0f)
        return res
    }

    /** একটা নমুনা বাক্য বানিয়ে বাজায়, মডেল তুলনার জন্য */
    suspend fun playSample(ctx: Context, speed: Float) {
        val f = File(ctx.cacheDir, "kiki_sample.wav")
        if (!synth(ctx, SAMPLE, f, speed)) return
        withContext(Dispatchers.Main) {
            runCatching { player?.release() }
            player = android.media.MediaPlayer().apply {
                setDataSource(f.path)
                prepare()
                start()
            }
        }
    }

    private fun writeWav(f: File, s: FloatArray, rate: Int) {
        f.parentFile?.mkdirs()
        val data = ByteBuffer.allocate(s.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (x in s) data.putShort((x.coerceIn(-1f, 1f) * 32767f).toInt().toShort())
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()).putInt(36 + s.size * 2).put("WAVE".toByteArray())
        h.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
        h.put("data".toByteArray()).putInt(s.size * 2)
        FileOutputStream(f).use { it.write(h.array()); it.write(data.array()) }
    }
}

/** ভয়েস ইঞ্জিন বাছার অংশ: ফোনের TTS অথবা Kiki v2 */
@Composable
fun KikiSelector(tts: TtsHelper) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    androidx.compose.runtime.LaunchedEffect(Unit) { Kiki.refresh(ctx); tts.loadPrefs(ctx) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch { Kiki.importFiles(ctx, uris) }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("ভয়েস ইঞ্জিন", fontSize = 12.sp, color = Color.Gray)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !tts.useKiki && !tts.useEleven && CloudTts.active.isBlank(), onClick = { tts.setUseKiki(ctx, false); tts.setUseEleven(ctx, false); CloudTts.setActive(ctx, "") }, label = { Text("ফোনের TTS") })
            FilterChip(selected = tts.useKiki, onClick = { tts.setUseKiki(ctx, true) }, label = { Text("অফলাইন নিউজ ভয়েস") })
            FilterChip(selected = tts.useEleven, onClick = { tts.setUseEleven(ctx, true) }, label = { Text("ElevenLabs (পেইড)") })
        }
        androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = CloudTts.active.isNotBlank(),
                onClick = {
                    tts.setUseKiki(ctx, false); tts.setUseEleven(ctx, false)
                    CloudTts.setActive(ctx, CLOUD_PROVIDERS.firstOrNull { !CloudTts.keys[it.id].isNullOrBlank() }?.id ?: CLOUD_PROVIDERS.first().id)
                },
                label = { Text("☁ অন্য API (Gemini/OpenAI/Azure/Google)") },
            )
        }
        if (tts.useEleven) ElevenPanel(tts.rate)
        if (CloudTts.active.isNotBlank()) CloudPanel(tts.rate)
        if (tts.useKiki) {
            Text("ভয়েস মডেল (প্রতিটা আলাদা ডাউনলোড, ~১১৪ MB, ✓ মানে নামানো আছে)", fontSize = 12.sp, color = Color.Gray)
            androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(KIKI_MODELS.size) { i ->
                    val m = KIKI_MODELS[i]
                    FilterChip(
                        selected = Kiki.selected.id == m.id,
                        onClick = { Kiki.select(ctx, m) },
                        label = { Text((if (Kiki.downloaded[m.id] == true) "✓ " else "") + m.label) },
                    )
                }
            }
            Text(Kiki.selected.note, fontSize = 11.sp, color = Color.Gray)
            if (Kiki.ready) {
                Text("প্রস্তুত, অফলাইনে চলবে।", fontSize = 12.sp, color = Color.Gray)
                Text("দাঁড়ির (।) পর বিরতি: ${"%.2f".format(Kiki.pause)} সেকেন্ড (কমায় এর অর্ধেক)", fontSize = 12.sp)
                androidx.compose.material3.Slider(value = Kiki.pause, onValueChange = { Kiki.setPause(ctx, it) }, valueRange = 0f..1.0f)
                Text("কণ্ঠের বৈচিত্র্য: ${"%.2f".format(Kiki.noise)} (বেশি = প্রাণবন্ত, কম = স্থির)", fontSize = 12.sp)
                androidx.compose.material3.Slider(value = Kiki.noise, onValueChange = { Kiki.setNoise(ctx, it) }, valueRange = 0.3f..1.0f)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { scope.launch { Kiki.playSample(ctx, tts.rate) } }) { Text("▶ নমুনা শুনুন") }
                    OutlinedButton(onClick = { Kiki.delete(ctx) }) { Text("মডেল মুছুন") }
                }
            } else {
                Text(
                    "এই মডেল একবার নেট থেকে নামাতে হবে, এরপর সব অফলাইন। না নামানো পর্যন্ত ফোনের TTS চলবে।",
                    fontSize = 12.sp, color = Color.Gray,
                )
                if (Kiki.busy != null) {
                    LinearProgressIndicator(progress = { Kiki.progress }, modifier = Modifier.fillMaxWidth())
                    Text("${Kiki.busy} ${(Kiki.progress * 100).toInt().bn()}%", fontSize = 12.sp)
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { scope.launch { Kiki.download(ctx) } }) { Text("⬇ মডেল নামান") }
                        OutlinedButton(onClick = { pick.launch(arrayOf("*/*")) }) { Text("ফাইল থেকে যোগ করুন") }
                    }
                }
            }
            Kiki.error?.let { Text(it, fontSize = 12.sp, color = Accent) }
        }
    }
}
