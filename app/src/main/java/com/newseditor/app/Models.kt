package com.newseditor.app

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.util.UUID
import kotlin.math.abs
import kotlin.math.ln

enum class HeadingAnim(val label: String) {
    FADE("ফেড"),
    SLIDE_UP("স্লাইড আপ"),
    SLIDE_LEFT("বাম থেকে স্লাইড"),
    TYPEWRITER("টাইপরাইটার"),
    POP("পপ"),
    WIPE("ওয়াইপ রিভিল"),
}

const val ALIGN_LEFT = 0
const val ALIGN_CENTER = 1
const val ALIGN_RIGHT = 2

/**
 * একটা সাইজের ডিজাইন ছবি + হেডিং বক্স + ফন্ট সেটিং।
 * box (left/top/right/bottom) = ছবির মাপের তুলনায় 0..1 ভগ্নাংশ।
 * offX/offY = পজিশন বাটন দিয়ে সরানো দূরত্ব (ছবির মাপের ভগ্নাংশ)।
 */
data class Variant(
    val imagePath: String,
    val imgW: Int,
    val imgH: Int,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val anim: HeadingAnim,
    val textColor: Int,
    val align: Int,
    val shadow: Boolean,
    val offX: Float = 0f,
    val offY: Float = 0f,
    /** null না হলে ছবি নয়, "টেক্সট বক্স" স্টাইলে হেডিং আঁকা হয় */
    val tb: TextBoxStyle? = null,
)

/**
 * টেক্সট বক্স হেডিং: ভিডিওর নিচে কালো (স্বচ্ছ) বক্সে সাদা লেখা। সাইজ/পজিশন ফ্রেমের অনুপাত অনুযায়ী নিজে ঠিক হয়,
 * ১৬:৯ এ ছোট ও ছোট বক্স। নিচের গুণক/শিফট দিয়ে ইচ্ছেমতো বদলানো যায়।
 */
data class TextBoxStyle(
    val bgColor: Int = 0xFF000000.toInt(),
    val bgAlpha: Float = 0.85f,
    val textColor: Int = 0xFFFFFFFF.toInt(),
    val sizeMul: Float = 1f,
    val widthMul: Float = 1f,
    /** ফ্রেমের উচ্চতার ভগ্নাংশ, ধনাত্মক = ওপরে */
    val bottomShift: Float = 0f,
    val align: Int = ALIGN_LEFT,
    val bold: Boolean = false,
    /** ০ = ফোনের সাধারণ, ১ = হিন্দ সিলিগুড়ি বোল্ড (শক্ত, প্রফেশনাল), ২ = নোটো সেরিফ ব্ল্যাক, ৩ = নিজের ফন্ট (fontPath) */
    val font: Int = 1,
    val fontPath: String? = null,
    /** ৩ লাইন হলে ১ম কালো, ২য় লাল (সাদা লেখা), ৩য় সাদা (কালো লেখা) */
    val multiColor: Boolean = true,
    val anim: HeadingAnim = HeadingAnim.FADE,
    /** ফ্রেমের চওড়ার ভগ্নাংশ হিসেবে ডানে/বামে সরানো */
    val offX: Float = 0f,
    /** ১:১ ও ৯:১৬ (৪:৫) সাইজের আলাদা পজিশন/সাইজ সেটিং; null হলে ডিফল্ট। ১৬:৯ এর সেটিং ওপরের সরাসরি ফিল্ডে */
    val sq: TbGeo? = null,
    val pt: TbGeo? = null,
)

data class TbGeo(val sizeMul: Float = 1f, val widthMul: Float = 1f, val bottomShift: Float = 0f, val offX: Float = 0f)

/** আসপেক্ট: ০ = ১৬:৯ (চওড়া), ১ = ৯:১৬/৪:৫ (লম্বা), ২ = ১:১ */
fun TextBoxStyle.geo(a: Int): TbGeo = when (a) {
    0 -> TbGeo(sizeMul, widthMul, bottomShift, offX)
    1 -> pt ?: TbGeo()
    else -> sq ?: TbGeo()
}
fun TextBoxStyle.withGeo(a: Int, g: TbGeo): TextBoxStyle = when (a) {
    0 -> copy(sizeMul = g.sizeMul, widthMul = g.widthMul, bottomShift = g.bottomShift, offX = g.offX)
    1 -> copy(pt = g)
    else -> copy(sq = g)
}
/** এই ফ্রেম সাইজের জন্য কার্যকর সেটিং */
fun TextBoxStyle.forAspect(w: Int, h: Int): TextBoxStyle {
    val a = if (w > h * 1.2f) 0 else if (w >= h * 0.9f) 2 else 1
    return withGeo(0, geo(a)).copy(sq = null, pt = null)
}

/** একটা প্রিসেটে ১৬:৯ আর ১:১ ছবির যেকোনো একটা বা দুইটাই থাকতে পারে */
data class Preset(
    val id: String,
    val name: String,
    val wide: Variant?,
    val square: Variant?,
    val createdAt: Long,
    /** এই প্রিসেটে এক্সপোর্ট করলে ভিডিওর শেষে জুড়ে যাওয়া আউট্রো ভিডিও (না থাকলে ফাঁকা) */
    val outroPath: String? = null,
    val outroName: String = "",
    val outroDurUs: Long = 0L,
    /** null না হলে এই প্রিসেটের হেডিং ছবির ফ্রেম নয়, টেক্সট বক্স স্টাইলে বসে */
    val textBox: TextBoxStyle? = null,
    /** টেক্সট বক্স স্টাইলের নিজস্ব ফ্রেম/লোগো ছবি (মেইন ফ্রেম থেকে আলাদা) */
    val boxWide: Variant? = null,
    val boxSquare: Variant? = null,
)

/** মেইন ও টেক্সট বক্স, দুই স্টাইলকে আলাদা প্রিসেট হিসেবে ভাগ করে (এক্সপোর্ট বাছাইয়ের জন্য) */
fun Preset.expandStyles(): List<Preset> {
    val out = ArrayList<Preset>()
    if (wide != null || square != null || textBox == null) out += copy(textBox = null, boxWide = null, boxSquare = null)
    if (textBox != null) out += copy(id = "$id~t", name = "$name (টেক্সট)", wide = boxWide, square = boxSquare, boxWide = null, boxSquare = null)
    return out
}

/** টার্গেট সাইজের অনুপাতের সবচেয়ে কাছের ছবিটা বেছে নেয় */
fun Preset.variantFor(w: Int, h: Int): Variant? {
    textBox?.let { tb0 ->
        val tb = tb0.forAspect(w, h)
        val bottomEdge = 1f - tbBottomFrac(w, h) - tb.bottomShift
        val top = (bottomEdge - 3.5f * tbSize(w, h, tb) / h).coerceIn(0.2f, 0.9f)
        // ঐচ্ছিক ফ্রেম/লোগো ছবি (লেখা ছাড়া), টেক্সট বক্সের সাথে নিচে বসে
        val fr = listOfNotNull(wide, square).minByOrNull { abs(ln((it.imgW.toFloat() / it.imgH) / (w.toFloat() / h))) }
        return if (fr != null) Variant(fr.imagePath, fr.imgW, fr.imgH, 0f, top, 1f, bottomEdge, tb.anim, tb.textColor, tb.align, false, tb = tb)
        else Variant("", 1, 1, 0f, top, 1f, bottomEdge, tb.anim, tb.textColor, tb.align, false, tb = tb)
    }
    val target = w.toFloat() / h
    return listOfNotNull(wide, square).minByOrNull { abs(ln((it.imgW.toFloat() / it.imgH) / target)) }
}

/** ভিডিও ক্রপ, ফ্রেমের ভগ্নাংশে (বাম/ওপর/ডান/নিচ) */
data class Crop(val l: Float = 0f, val t: Float = 0f, val r: Float = 1f, val b: Float = 1f) {
    val isFull: Boolean get() = l <= 0.001f && t <= 0.001f && r >= 0.999f && b >= 0.999f
}

data class Clip(
    val uri: Uri,
    val name: String,
    val durationUs: Long,
    val w: Int,
    val h: Int,
    val crop: Crop = Crop(),
    val trimStartUs: Long = 0L,
    val trimEndUs: Long = durationUs,
    val id: Long = ClipIds.next(),
    val volume: Float = 1f,
    val adj: Adjust = Adjust(),
    val speed: Float = 1f,
    val isSpeech: Boolean = false,
    val lowerName: String = "",
    val lowerRole: String = "",
    /** ছবি থেকে বানানো ক্লিপ হলে মূল ছবি, সময় ও অ্যানিমেশন (আবার বানানোর জন্য) */
    val imgUri: Uri? = null,
    val imgSec: Float = 6f,
    val imgAnim: Int = 4,
) {
    /** মূল ফাইলের কতটুকু অংশ (ট্রিমের পর) */
    val srcUs: Long get() = (trimEndUs - trimStartUs).coerceAtLeast(0L)

    /** স্পিড ধরে আউটপুটে কতক্ষণ চলবে */
    val effectiveUs: Long get() = (srcUs / speed.coerceAtLeast(0.1f)).toLong()
    val isTrimmed: Boolean get() = trimStartUs > 0L || trimEndUs < durationUs
}

object ClipIds {
    private var n = 0L
    fun next(): Long = ++n
}

/** ব্যাকগ্রাউন্ড অডিও (গান/ভয়েসওভার) */
data class MusicTrack(val uri: Uri, val name: String, val durationUs: Long, val volume: Float = 1f)

data class Segment(val startUs: Long, val endUs: Long, val text: String)

object ScriptPlanner {
    const val SEGMENT_US = 6_000_000L

    /**
     * - লাইন কম হলে: প্রতি ৬ সেকেন্ডে একটা, স্ক্রিপ্ট শেষ হলে আবার শুরু থেকে।
     * - লাইন বেশি হলে: পুরো ভিডিও লাইন সংখ্যা দিয়ে ভাগ, তাই প্রতিটার সময় ৬ সেকেন্ডের কম।
     */
    fun plan(totalUs: Long, rawLines: List<String>): List<Segment> {
        val lines = rawLines.map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty() || totalUs <= 0) return emptyList()
        val needed = ((totalUs + SEGMENT_US - 1) / SEGMENT_US).toInt().coerceAtLeast(1)
        val out = ArrayList<Segment>()
        if (lines.size == 1) {
            out += Segment(0, totalUs, lines[0])
        } else if (lines.size >= needed) {
            val n = lines.size
            for (i in 0 until n) {
                val s = totalUs * i / n
                val e = totalUs * (i + 1) / n
                out += Segment(s, e, lines[i])
            }
        } else {
            for (i in 0 until needed) {
                val s = SEGMENT_US * i
                val e = minOf(totalUs, s + SEGMENT_US)
                out += Segment(s, e, lines[i % lines.size])
            }
        }
        return out
    }
}

class PresetStore(private val ctx: Context) {
    private val dir = File(ctx.filesDir, "presets").apply { mkdirs() }

    fun list(): List<Preset> =
        dir.listFiles { f -> f.extension == "json" }.orEmpty()
            .mapNotNull { f -> runCatching { fromJson(JSONObject(f.readText())) }.getOrNull() }
            .filter { p ->
                (p.textBox != null || p.wide != null || p.square != null) &&
                    (p.wide == null || File(p.wide.imagePath).exists()) &&
                    (p.square == null || File(p.square.imagePath).exists()) &&
                    (p.boxWide == null || File(p.boxWide.imagePath).exists()) &&
                    (p.boxSquare == null || File(p.boxSquare.imagePath).exists())
            }
            .sortedByDescending { it.createdAt }

    /** ছবি কপি করে একটা ড্রাফট ভ্যারিয়েন্ট বানায় (এখনো সেভ হয়নি) */
    fun importImage(uri: Uri): Variant? {
        val id = UUID.randomUUID().toString().take(10)
        val f = File(dir, "$id.png")
        val ok = ctx.contentResolver.openInputStream(uri)?.use { i ->
            f.outputStream().use { o -> i.copyTo(o) }
            true
        } ?: false
        if (!ok) return null
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) {
            f.delete(); return null
        }
        return Variant(
            f.path, opts.outWidth, opts.outHeight,
            0.08f, 0.72f, 0.92f, 0.92f,
            HeadingAnim.FADE, 0xFFFFFFFF.toInt(), ALIGN_CENTER, true,
        )
    }

    fun save(p: Preset) {
        File(dir, "${p.id}.json").writeText(toJson(p).toString())
    }

    fun delete(p: Preset) {
        File(dir, "${p.id}.json").delete()
        p.wide?.let { File(it.imagePath).delete() }
        p.square?.let { File(it.imagePath).delete() }
        p.boxWide?.let { File(it.imagePath).delete() }
        p.boxSquare?.let { File(it.imagePath).delete() }
        p.outroPath?.let { File(it).delete() }
    }

    /** আউট্রো ভিডিও অ্যাপের ভেতরে কপি করে রাখে (মূল ফাইল সরে গেলেও কাজ করবে)। (পথ, নাম, সময়µs) */
    /** নিজের ফন্ট (.ttf/.otf) নেয়; ঠিকমতো লোড না হলে null */
    fun importFont(uri: Uri): String? {
        val f = File(dir, "font_${UUID.randomUUID().toString().take(8)}.ttf")
        val ok = runCatching {
            ctx.contentResolver.openInputStream(uri)?.use { i -> f.outputStream().use { o -> i.copyTo(o) }; true } ?: false
        }.getOrDefault(false)
        if (!ok) { f.delete(); return null }
        val tf = runCatching { android.graphics.Typeface.Builder(f).build() }.getOrNull()
        if (tf == null) { f.delete(); return null }
        return f.path
    }

    fun importOutro(uri: Uri): Triple<String, String, Long>? {
        val f = File(dir, "outro_${UUID.randomUUID().toString().take(8)}.mp4")
        val ok = runCatching {
            ctx.contentResolver.openInputStream(uri)?.use { i -> f.outputStream().use { o -> i.copyTo(o) }; true } ?: false
        }.getOrDefault(false)
        if (!ok) { f.delete(); return null }
        var dur = 0L
        val mmr = android.media.MediaMetadataRetriever()
        try {
            mmr.setDataSource(f.path)
            dur = (mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) * 1000L
        } catch (e: Exception) {
        } finally { mmr.release() }
        if (dur <= 0L) { f.delete(); return null }
        var name = "আউট্রো"
        runCatching {
            ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) name = c.getString(0) ?: name
            }
        }
        return Triple(f.path, name, dur)
    }

    fun discardOutro(path: String?) {
        if (path != null && list().none { it.outroPath == path }) File(path).delete()
    }

    /** কোনো সেভ করা প্রিসেট যে ছবি ব্যবহার করছে না, সেটা মুছে ফেলে */
    fun discardImage(v: Variant) {
        val used = list().any {
            it.wide?.imagePath == v.imagePath || it.square?.imagePath == v.imagePath ||
                it.boxWide?.imagePath == v.imagePath || it.boxSquare?.imagePath == v.imagePath
        }
        if (!used) File(v.imagePath).delete()
    }

    private fun vToJson(v: Variant) = JSONObject().apply {
        put("imagePath", v.imagePath); put("imgW", v.imgW); put("imgH", v.imgH)
        put("left", v.left.toDouble()); put("top", v.top.toDouble())
        put("right", v.right.toDouble()); put("bottom", v.bottom.toDouble())
        put("anim", v.anim.name); put("textColor", v.textColor)
        put("align", v.align); put("shadow", v.shadow)
        put("offX", v.offX.toDouble()); put("offY", v.offY.toDouble())
    }

    private fun vFromJson(o: JSONObject) = Variant(
        o.getString("imagePath"), o.getInt("imgW"), o.getInt("imgH"),
        o.getDouble("left").toFloat(), o.getDouble("top").toFloat(),
        o.getDouble("right").toFloat(), o.getDouble("bottom").toFloat(),
        HeadingAnim.valueOf(o.getString("anim")), o.getInt("textColor"),
        if (o.has("align")) o.getInt("align") else if (o.optBoolean("centered", true)) ALIGN_CENTER else ALIGN_LEFT,
        o.getBoolean("shadow"),
        o.optDouble("offX", 0.0).toFloat(), o.optDouble("offY", 0.0).toFloat(),
    )

    private fun toJson(p: Preset) = JSONObject().apply {
        put("id", p.id); put("name", p.name); put("createdAt", p.createdAt)
        p.wide?.let { put("wide", vToJson(it)) }
        p.square?.let { put("square", vToJson(it)) }
        p.boxWide?.let { put("boxWide", vToJson(it)) }
        p.boxSquare?.let { put("boxSquare", vToJson(it)) }
        put("v2", true)
        p.textBox?.let { t ->
            put("tb", JSONObject().apply {
                put("bg", t.bgColor); put("alpha", t.bgAlpha.toDouble()); put("fg", t.textColor)
                put("size", t.sizeMul.toDouble()); put("width", t.widthMul.toDouble())
                put("shift", t.bottomShift.toDouble()); put("align", t.align); put("bold", t.bold)
                put("font", t.font); t.fontPath?.let { put("fpath", it) }; put("multi", t.multiColor)
                put("anim", t.anim.name); put("ox", t.offX.toDouble())
                t.sq?.let { put("sqGeo", geoJson(it)) }; t.pt?.let { put("ptGeo", geoJson(it)) }
            })
        }
        p.outroPath?.let { put("outroPath", it); put("outroName", p.outroName); put("outroDurUs", p.outroDurUs) }
    }

    private fun geoJson(g: TbGeo) = JSONObject().apply {
        put("s", g.sizeMul.toDouble()); put("w", g.widthMul.toDouble()); put("b", g.bottomShift.toDouble()); put("x", g.offX.toDouble())
    }
    private fun geoFrom(o: JSONObject) = TbGeo(
        o.optDouble("s", 1.0).toFloat(), o.optDouble("w", 1.0).toFloat(), o.optDouble("b", 0.0).toFloat(), o.optDouble("x", 0.0).toFloat(),
    )

    private fun fromJson(o: JSONObject): Preset {
        val tb = o.optJSONObject("tb")?.let { t ->
            TextBoxStyle(
                t.optInt("bg", 0xFF000000.toInt()), t.optDouble("alpha", 0.85).toFloat(), t.optInt("fg", 0xFFFFFFFF.toInt()),
                t.optDouble("size", 1.0).toFloat(), t.optDouble("width", 1.0).toFloat(),
                t.optDouble("shift", 0.0).toFloat(), t.optInt("align", ALIGN_LEFT), t.optBoolean("bold", false),
                t.optInt("font", 0), t.optString("fpath", "").takeIf { it.isNotEmpty() && File(it).exists() },
                t.optBoolean("multi", false),
                runCatching { HeadingAnim.valueOf(t.optString("anim", "FADE")) }.getOrDefault(HeadingAnim.FADE),
                t.optDouble("ox", 0.0).toFloat(),
                t.optJSONObject("sqGeo")?.let { geoFrom(it) }, t.optJSONObject("ptGeo")?.let { geoFrom(it) },
            )
        }
        var wide = o.optJSONObject("wide")?.let { vFromJson(it) }
        var square = o.optJSONObject("square")?.let { vFromJson(it) }
        var bw = o.optJSONObject("boxWide")?.let { vFromJson(it) }
        var bs = o.optJSONObject("boxSquare")?.let { vFromJson(it) }
        // আগের সংস্করণে টেক্সট বক্স প্রিসেটের ছবিগুলো ছিল বক্সের ফ্রেম
        if (tb != null && !o.optBoolean("v2", false)) { bw = wide; bs = square; wide = null; square = null }
        return Preset(
            o.getString("id"), o.getString("name"), wide, square,
            o.getLong("createdAt"),
            o.optString("outroPath", "").takeIf { it.isNotEmpty() && File(it).exists() },
            o.optString("outroName", ""),
            o.optLong("outroDurUs", 0L),
            tb, bw, bs,
        )
    }
}

fun Int.bn(): String = toString().map { if (it in '0'..'9') '০' + (it - '0') else it }.joinToString("")

fun formatDuration(us: Long): String {
    val s = (us / 1_000_000).toInt()
    return "${(s / 60).bn()} মিনিট ${(s % 60).bn()} সেকেন্ড"
}


/** ভিডিও লেনের ওপরে বসানো ছবি/ভিডিও (ওভারলে)। cx, cy = কেন্দ্রের অবস্থান (০–১), size = ফ্রেমের প্রস্থের কত অংশ */
data class OverlayClip(
    val id: Long,
    val uri: Uri,
    val isImage: Boolean,
    val name: String,
    val startUs: Long,
    val lenUs: Long,
    val srcDurUs: Long = 0L,
    val trimStartUs: Long = 0L,
    val cx: Float = 0.7f,
    val cy: Float = 0.3f,
    val size: Float = 0.4f,
    val lane: Int = 0,
    /** 0 = ছবি/ভিডিও, 2 = লোয়ার থার্ড (নাম/পদবি)। লোয়ার থার্ডে cx = বাম কিনারা, cy = নিচের কিনারা (-১ = হেডিং বারের ঠিক ওপরে, নিজে), size = আকারের গুণক */
    val kind: Int = 0,
    val text1: String = "",
    val text2: String = "",
) {
    val endUs: Long get() = startUs + lenUs
    val isLower: Boolean get() = kind == 2
    /** সময় ইচ্ছেমতো বাড়ানো যায় (ছবি ও লোয়ার থার্ড) */
    val freeLen: Boolean get() = isImage || kind == 2
}
