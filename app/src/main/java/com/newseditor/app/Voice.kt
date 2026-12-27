package com.newseditor.app

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.min

/** টাইমলাইনের ভয়েস ক্লিপ। startUs = পুরো প্রজেক্টের টাইমলাইনে কোথায় বসেছে */
data class VoiceClip(
    val id: Long,
    val path: String,
    val startUs: Long,
    val durationUs: Long,
    val trimStartUs: Long = 0L,
    val trimEndUs: Long = durationUs,
    val volume: Float = 1f,
    val text: String = "",
    /** 0 = নিউজ ভয়েস লেন, ১+ = এক্সট্রা অডিও/মিউজিক লেন */
    val lane: Int = 0,
) {
    val lenUs: Long get() = (trimEndUs - trimStartUs).coerceAtLeast(0L)
    val endUs: Long get() = startUs + lenUs
}

class Pcm(val rate: Int, val data: ShortArray)

object Wav {
    private val cache = HashMap<String, Pcm>()

    fun read(path: String): Pcm? = cache[path] ?: load(path)?.also {
        // মেমরি বাঁচাতে ক্যাশ ~৬০MB এর বেশি হলে পুরোনো সব ফেলে দিই
        if (cache.values.sumOf { p -> p.data.size.toLong() * 2 } + it.data.size * 2L > 60_000_000L) cache.clear()
        cache[path] = it
    }

    private fun load(path: String): Pcm? = try {
        java.io.RandomAccessFile(path, "r").use { raf ->
            val fl = raf.length()
            val hd = ByteArray(minOf(fl, 4096L).toInt())
            raf.readFully(hd)
            val hb = ByteBuffer.wrap(hd).order(ByteOrder.LITTLE_ENDIAN)
            if (hd.size < 44 || String(hd, 0, 4) != "RIFF" || String(hd, 8, 4) != "WAVE") null else {
                var pos = 12L
                var rate = 0; var ch = 1; var bits = 16
                var off = -1L; var len = 0L
                while (pos + 8 <= fl) {
                    if (pos + 24 > hd.size && off < 0) {
                        // হেডার ৪KB ছাড়ালে আবার পড়ি
                        raf.seek(pos)
                        val t = ByteArray(minOf(64L, fl - pos).toInt()); raf.readFully(t)
                        val tb = ByteBuffer.wrap(t).order(ByteOrder.LITTLE_ENDIAN)
                        val id = String(t, 0, 4); var l = tb.getInt(4).toLong() and 0xFFFFFFFFL
                        if (id == "fmt ") { ch = tb.getShort(10).toInt().coerceAtLeast(1); rate = tb.getInt(12); bits = tb.getShort(22).toInt() }
                        else if (id == "data") { off = pos + 8; len = if (pos + 8 + l > fl) fl - pos - 8 else l; break }
                        pos += 8 + l + (l and 1L); continue
                    }
                    val id = String(hd, pos.toInt(), 4)
                    var l = hb.getInt(pos.toInt() + 4).toLong() and 0xFFFFFFFFL
                    if (pos + 8 + l > fl) l = fl - pos - 8
                    if (id == "fmt ") {
                        ch = hb.getShort(pos.toInt() + 10).toInt().coerceAtLeast(1)
                        rate = hb.getInt(pos.toInt() + 12)
                        bits = hb.getShort(pos.toInt() + 22).toInt()
                    } else if (id == "data") { off = pos + 8; len = l; break }
                    pos += 8 + l + (l and 1L)
                }
                if (off < 0 || bits != 16 || rate <= 0) null else {
                    val n = (len / 2 / ch).toInt()
                    val out = ShortArray(n)
                    raf.seek(off)
                    val chunkFrames = 32768
                    val buf = ByteArray(chunkFrames * ch * 2)
                    val bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN)
                    var i = 0
                    while (i < n) {
                        val cnt = minOf(chunkFrames, n - i)
                        raf.readFully(buf, 0, cnt * ch * 2)
                        for (k in 0 until cnt) {
                            var sm = 0
                            for (c in 0 until ch) sm += bb.getShort((k * ch + c) * 2)
                            out[i + k] = (sm / ch).toShort()
                        }
                        i += cnt
                    }
                    Pcm(rate, out)
                }
            }
        }
    } catch (e: Throwable) {
        null
    }

    fun header(rate: Int, samples: Long): ByteArray {
        val bb = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        val bytes = (samples * 2).toInt()
        bb.put("RIFF".toByteArray()).putInt(36 + bytes).put("WAVE".toByteArray())
        bb.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2)
            .putShort(2).putShort(16)
        bb.put("data".toByteArray()).putInt(bytes)
        return bb.array()
    }

    fun write(f: File, rate: Int, s: ShortArray) {
        val bb = ByteBuffer.allocate(44 + s.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray()).putInt(36 + s.size * 2).put("WAVE".toByteArray())
        bb.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2)
            .putShort(2).putShort(16)
        bb.put("data".toByteArray()).putInt(s.size * 2)
        for (v in s) bb.putShort(v)
        f.parentFile?.mkdirs()
        f.writeBytes(bb.array())
    }
}

/** সব ভয়েস ক্লিপ এক মনো WAV ফাইলে মিশিয়ে দেয় (ট্রিম, পজিশন ও ভলিউমসহ)। প্রিভিউ আর এক্সপোর্ট একই ফাইল ব্যবহার করে */
object VoiceMixer {
    fun render(
        voices: List<VoiceClip>, totalUs: Long, out: File, mutes: List<Pair<Long, Long>> = emptyList(),
        duck: List<Pair<Long, Long>> = emptyList(), duckLevel: Float = 1f,
    ): Boolean {
        if (voices.isEmpty() || totalUs <= 0) return false
        val pcms = voices.map { Wav.read(it.path) }
        val rate = pcms.firstOrNull { it != null }?.rate ?: return false
        val total = (totalUs * rate / 1_000_000L).toInt()
        fun idx(us: Long) = (us * rate / 1_000_000L).toInt().coerceIn(0, total)
        val mutesI = mutes.map { idx(it.first) to idx(it.second) }
        val duckI = duck.map { idx(it.first) to idx(it.second) }
        out.parentFile?.mkdirs()
        val chunk = rate * 5 // ৫ সেকেন্ড করে প্রসেস, তাই পুরো টাইমলাইন মেমরিতে লাগে না
        val acc = FloatArray(chunk)
        val acc2 = FloatArray(chunk)
        val ob = ByteBuffer.allocate(chunk * 2).order(ByteOrder.LITTLE_ENDIAN)
        java.io.BufferedOutputStream(java.io.FileOutputStream(out), 1 shl 16).use { os ->
            os.write(Wav.header(rate, total.toLong()))
            var c0 = 0
            while (c0 < total) {
                val c1 = min(total, c0 + chunk)
                val len = c1 - c0
                java.util.Arrays.fill(acc, 0, len, 0f)
                java.util.Arrays.fill(acc2, 0, len, 0f)
                var hasExtra = false
                for ((vi, v) in voices.withIndex()) {
                    val p = pcms[vi] ?: continue
                    val ratio = p.rate.toDouble() / rate
                    val srcStart = (v.trimStartUs * p.rate / 1_000_000L).toInt()
                    val n = (v.lenUs * rate / 1_000_000L).toInt()
                    val dst0 = (v.startUs * rate / 1_000_000L).toInt()
                    val from = max(c0, dst0)
                    val to = min(c1, dst0 + n)
                    if (from >= to) continue
                    val dstArr = if (v.lane == 0) acc else { hasExtra = true; acc2 }
                    for (d in from until to) {
                        val s = srcStart + ((d - dst0) * ratio).toInt()
                        if (s < 0 || s >= p.data.size) break
                        dstArr[d - c0] += p.data[s] * v.volume
                    }
                }
                for ((ma, mb) in mutesI) {
                    val a = max(ma, c0); val b = min(mb, c1)
                    for (i in a until b) acc[i - c0] = 0f
                }
                if (hasExtra) {
                    for ((da, db) in duckI) {
                        val a = max(da, c0); val b = min(db, c1)
                        for (i in a until b) acc2[i - c0] *= duckLevel
                    }
                    for (i in 0 until len) acc[i] += acc2[i]
                }
                ob.clear()
                for (i in 0 until len) ob.putShort(max(-32768f, min(32767f, acc[i])).toInt().toShort())
                os.write(ob.array(), 0, len * 2)
                c0 = c1
            }
        }
        return true
    }
}

/** mp3/m4a/wav ইত্যাদি যেকোনো অডিও ফাইলকে মনো WAV এ বদলায় (রেকর্ড করা ভয়েস আমদানির জন্য) */
object AudioDecoder {
    fun decodeToWav(ctx: Context, uri: android.net.Uri, out: File): Boolean {
        val ex = android.media.MediaExtractor()
        var codec: android.media.MediaCodec? = null
        return try {
            ex.setDataSource(ctx, uri, null)
            var track = -1
            var fmt: android.media.MediaFormat? = null
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                if (f.getString(android.media.MediaFormat.KEY_MIME)?.startsWith("audio/") == true) { track = i; fmt = f; break }
            }
            if (track < 0 || fmt == null) return false
            ex.selectTrack(track)
            val c = android.media.MediaCodec.createDecoderByType(fmt.getString(android.media.MediaFormat.KEY_MIME)!!)
            codec = c
            c.configure(fmt, null, null, 0)
            c.start()
            var rate = fmt.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE)
            var ch = fmt.getInteger(android.media.MediaFormat.KEY_CHANNEL_COUNT)
            val info = android.media.MediaCodec.BufferInfo()
            val baos = java.io.ByteArrayOutputStream()
            var inDone = false
            var outDone = false
            while (!outDone) {
                if (!inDone) {
                    val ii = c.dequeueInputBuffer(10_000)
                    if (ii >= 0) {
                        val buf = c.getInputBuffer(ii)!!
                        val n = ex.readSampleData(buf, 0)
                        if (n < 0) {
                            c.queueInputBuffer(ii, 0, 0, 0, android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inDone = true
                        } else {
                            c.queueInputBuffer(ii, 0, n, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                val oi = c.dequeueOutputBuffer(info, 10_000)
                if (oi >= 0) {
                    val ob = c.getOutputBuffer(oi)!!
                    ob.position(info.offset)
                    ob.limit(info.offset + info.size)
                    val arr = ByteArray(info.size)
                    ob.get(arr)
                    baos.write(arr)
                    c.releaseOutputBuffer(oi, false)
                    if (info.flags and android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
                } else if (oi == android.media.MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val nf = c.outputFormat
                    rate = nf.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE)
                    ch = nf.getInteger(android.media.MediaFormat.KEY_CHANNEL_COUNT)
                }
            }
            val bytes = baos.toByteArray()
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val frames = bytes.size / 2 / max(1, ch)
            val mono = ShortArray(frames)
            for (i in 0 until frames) {
                var s = 0
                for (k in 0 until ch) s += bb.getShort((i * ch + k) * 2)
                mono[i] = (s / ch).toShort()
            }
            if (frames == 0) false else { Wav.write(out, rate, mono); true }
        } catch (e: Exception) {
            false
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            ex.release()
        }
    }
}

/** ফোনের টেক্সট-টু-স্পিচ ইঞ্জিন দিয়ে বাংলা ভয়েস তৈরি */
class TtsHelper(private val ctx: Context) {
    private var tts: TextToSpeech? = null
    var ready by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set
    var voices by mutableStateOf<List<Voice>>(emptyList()); private set
    var voiceName by mutableStateOf<String?>(null); private set
    var rate by mutableFloatStateOf(0.95f)
    var pitch by mutableFloatStateOf(0.9f)

    /** ব্যবহারকারী Kiki v2 বেছেছে কি না (সেভ থাকে) */
    var useKiki by mutableStateOf(false); private set
    /** Kiki বাছা আছে এবং মডেল নামানো আছে */
    val kikiActive: Boolean get() = useKiki && Kiki.ready
    var useEleven by mutableStateOf(false); private set
    /** ElevenLabs বাছা আছে */
    val elevenActive: Boolean get() = useEleven && Eleven.configured
    /** ফোনের TTS ছাড়া অন্য ইঞ্জিন চলছে (অফলাইন মডেল বা ElevenLabs) */
    /** অন্য ক্লাউড API (Gemini/OpenAI/Azure/Google) বাছা ও key দেওয়া আছে */
    val cloudActive: Boolean get() = CloudTts.configured()
    val offPhone: Boolean get() = elevenActive || kikiActive || cloudActive

    fun loadPrefs(c: Context) {
        val p = c.getSharedPreferences("news_editor", Context.MODE_PRIVATE)
        useKiki = p.getBoolean("use_kiki", false)
        useEleven = p.getBoolean("use_eleven", false)
        Eleven.load(c)
        CloudTts.load(c)
    }

    fun setUseKiki(c: Context, on: Boolean) {
        useKiki = on
        if (on) { useEleven = false; CloudTts.setActive(c, "") }
        c.getSharedPreferences("news_editor", Context.MODE_PRIVATE).edit().putBoolean("use_kiki", on).putBoolean("use_eleven", useEleven).apply()
    }

    fun setUseEleven(c: Context, on: Boolean) {
        useEleven = on
        if (on) { useKiki = false; CloudTts.setActive(c, "") }
        c.getSharedPreferences("news_editor", Context.MODE_PRIVATE).edit().putBoolean("use_eleven", on).putBoolean("use_kiki", useKiki).apply()
    }

    fun init() {
        if (tts != null) return
        tts = TextToSpeech(ctx) { status ->
            if (status == TextToSpeech.SUCCESS) onReady()
            else error = "ফোনে টেক্সট-টু-স্পিচ ইঞ্জিন পাওয়া যায়নি"
        }
    }

    private fun onReady() {
        val t = tts ?: return
        var r = t.setLanguage(Locale("bn", "BD"))
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
            r = t.setLanguage(Locale("bn", "IN"))
        }
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
            error = "ফোনে বাংলা ভয়েস নেই। নিচের বাটনে চেপে বাংলা ভয়েস ডাউনলোড করুন।"
            ready = false
            return
        }
        val list = try {
            t.voices.orEmpty().filter { it.locale.language == "bn" }.sortedBy { it.isNetworkConnectionRequired }
        } catch (e: Exception) {
            emptyList()
        }
        voices = list
        list.firstOrNull()?.let { t.voice = it }
        voiceName = t.voice?.name
        error = null
        ready = true
    }

    fun select(v: Voice) {
        tts?.voice = v
        voiceName = v.name
    }

    fun speak(text: String) {
        val t = tts ?: return
        t.setSpeechRate(rate)
        t.setPitch(pitch)
        t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "preview")
    }

    fun stop() { tts?.stop() }

    /** text কে WAV ফাইলে বানায়; সফল হলে true */
    suspend fun synth(text: String, out: File): Boolean {
        if (cloudActive) return CloudTts.synth(text, out, rate)
        if (elevenActive) return Eleven.synth(text, out, rate)
        if (kikiActive) return Kiki.synth(ctx, text, out, rate)
        return synthPhone(text, out)
    }

    private suspend fun synthPhone(text: String, out: File): Boolean = suspendCancellableCoroutine { cont ->
        val t = tts
        if (t == null || !ready) {
            cont.resume(false)
            return@suspendCancellableCoroutine
        }
        t.setSpeechRate(rate)
        t.setPitch(pitch)
        val id = UUID.randomUUID().toString()
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) {
                if (utteranceId == id && cont.isActive) cont.resume(true)
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                if (utteranceId == id && cont.isActive) cont.resume(false)
            }
            override fun onError(utteranceId: String?, errorCode: Int) {
                if (utteranceId == id && cont.isActive) cont.resume(false)
            }
        })
        out.parentFile?.mkdirs()
        val r = t.synthesizeToFile(text, Bundle(), out, id)
        if (r != TextToSpeech.SUCCESS && cont.isActive) cont.resume(false)
    }

    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        ready = false
    }
}
