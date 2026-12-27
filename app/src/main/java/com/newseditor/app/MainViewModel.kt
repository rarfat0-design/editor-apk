package com.newseditor.app

import android.app.Application
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** অটো নিউজ ভিডিওর এক ধাপ: kind 0 = ফুটেজ, 1 = স্পিচ ফুটেজ, 2 = ছবির গ্রুপ */
data class AutoItem(
    val id: Long,
    val kind: Int,
    val uris: List<Uri>,
    val label: String,
    val name: String = "",
    val role: String = "",
    val imageSec: Float = 4f,
    val anim: Int = 4,
    val trimStartUs: Long = 0L,
    val trimEndUs: Long = -1L,
)

sealed interface ExportUi {
    data object Idle : ExportUi
    data class Running(val stage: String, val progress: Float) : ExportUi
    data class Done(val names: List<String>) : ExportUi
    data class Failed(val message: String) : ExportUi
}

@UnstableApi
class MainViewModel(app: Application) : AndroidViewModel(app) {
    val store = PresetStore(app)

    var presets by mutableStateOf(store.list()); private set
    var selectedPresetId by mutableStateOf<String?>(null)
    val clips = mutableStateListOf<Clip>()
    val lines = mutableStateListOf<String>()
    var headingText by mutableStateOf("")
    /** একটা বক্সের লেখা থেকে হেডিং লাইন ধরা: প্রতি লাইনে একটা, ফাঁকা লাইন বাদ, নম্বর/বুলেট ছেঁটে */
    fun applyHeadingText(t: String) {
        headingText = t
        val parsed = t.lines().map { it.trim().replace(Regex("^(?:[0-9০-৯]+[.)।:]\\s+|[-•*]\\s+)"), "").trim() }.filter { it.isNotEmpty() }
        lines.clear(); lines.addAll(parsed)
    }
    var exportState by mutableStateOf<ExportUi>(ExportUi.Idle); private set
    var thumb by mutableStateOf<Bitmap?>(null); private set

    private val prefs = app.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE)

    /** ব্যাকগ্রাউন্ড ব্লারের ঝাপসা মাত্রা (0.02..0.15) */
    var blurAmount by mutableStateOf(prefs.getFloat("blur", 0.07f)); private set

    /** ব্যাকগ্রাউন্ড কতটা গাঢ় (0 = মূল রং, 0.8 = প্রায় কালো) */
    var darkness by mutableStateOf(prefs.getFloat("dark", 0.3f)); private set

    fun updateBlur(v: Float) { blurAmount = v; prefs.edit().putFloat("blur", v).apply() }
    fun updateDarkness(v: Float) { darkness = v; prefs.edit().putFloat("dark", v).apply() }

    private var exporter: Exporter? = null

    /** মেইন ও টেক্সট স্টাইল আলাদা করে ভাগ করা প্রিসেট তালিকা (বাছাই/এক্সপোর্টের জন্য) */
    val styled: List<Preset> get() = presets.flatMap { it.expandStyles() }
    val selectedPreset: Preset?
        get() = styled.firstOrNull { it.id == selectedPresetId } ?: styled.firstOrNull()

    val totalUs: Long get() = clips.sumOf { it.effectiveUs }

    fun reloadPresets() {
        presets = store.list()
    }

    fun savePreset(p: Preset) {
        store.save(p)
        reloadPresets()
    }

    fun deletePreset(p: Preset) {
        store.delete(p)
        reloadPresets()
    }

    // ---------- ভিডিও ----------

    /** ছবি যোগ করার সময় অবস্থা (ফাঁকা = কিছু চলছে না) */
    var addBusy by mutableStateOf<String?>(null); private set

    /** ভিডিও ও ছবি দুটোই নেয়। ছবি হলে ধীর জুমসহ ৬ সেকেন্ডের ভিডিও ক্লিপ বানিয়ে বসায় */
    fun addClips(uris: List<Uri>) {
        pushUndo(true)
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            for ((n, uri) in uris.withIndex()) {
                runCatching {
                    ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val isImg = ctx.contentResolver.getType(uri)?.startsWith("image/") == true
                if (isImg) {
                    addBusy = "ছবির ক্লিপ বানানো হচ্ছে ${(n + 1).bn()}/${uris.size.bn()}"
                    val f = File(File(ctx.filesDir, "auto").apply { mkdirs() }, "img_${System.nanoTime()}.mp4")
                    val anim = clips.count { it.imgUri != null } % 4
                    val ok = ImageClipMaker.make(ctx, listOf(uri), 6f, anim, blurAmount, 1f - darkness, f)
                    val c = if (ok) withContext(Dispatchers.IO) { readClip(Uri.fromFile(f)) } else null
                    if (c != null) clips += c.copy(name = "ছবি ${(n + 1).bn()}", imgUri = uri, imgSec = 6f, imgAnim = anim)
                    addBusy = null
                } else {
                    val clip = withContext(Dispatchers.IO) { readClip(uri) } ?: continue
                    clips += clip
                }
            }
            refreshThumb()
        }
    }

    /** ছবির ক্লিপের সময়/অ্যানিমেশন বদলে আবার বানায়; বাকি এডিট (ক্রপ, ভলিউম ইত্যাদি) থাকে */
    fun regenImage(i: Int, sec: Float, anim: Int) {
        val old = clips.getOrNull(i) ?: return
        val src = old.imgUri ?: return
        if (addBusy != null) return
        pushUndo(true)
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            addBusy = "ছবির ক্লিপ আবার বানানো হচ্ছে…"
            val f = File(File(ctx.filesDir, "auto").apply { mkdirs() }, "img_${System.nanoTime()}.mp4")
            val ok = ImageClipMaker.make(ctx, listOf(src), sec, anim, blurAmount, 1f - darkness, f)
            val c = if (ok) withContext(Dispatchers.IO) { readClip(Uri.fromFile(f)) } else null
            val idx = clips.indexOfFirst { it.id == old.id }
            if (c != null && idx >= 0) {
                clips[idx] = c.copy(id = old.id, name = old.name, crop = old.crop, volume = old.volume, adj = old.adj,
                    imgUri = src, imgSec = sec, imgAnim = anim)
                refreshThumb()
            }
            addBusy = null
        }
    }

    /** অটো স্ক্রিনে ছাঁটার জন্য একটা ফুটেজের তথ্য পড়ে */
    suspend fun probeClip(uri: Uri): Clip? = withContext(Dispatchers.IO) { readClip(uri) }

    /** অটো সাজানো প্রজেক্ট এডিটে আছে কিনা */
    var autoBuilt by mutableStateOf(false)

    private fun readClip(uri: Uri): Clip? {
        val ctx = getApplication<Application>()
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(ctx, uri)
            val ms = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: return null
            val vw = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val vh = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val dispW = if (rot == 90 || rot == 270) vh else vw
            val dispH = if (rot == 90 || rot == 270) vw else vh
            var name = "ভিডিও"
            runCatching {
                ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) name = c.getString(0) ?: name
                }
            }
            Clip(uri, name, ms * 1000, dispW, dispH)
        } catch (e: Exception) {
            null
        } finally {
            mmr.release()
        }
    }

    // ---------- আনডু / রিডু ----------
    private class Snap(val clips: List<Clip>, val voices: List<VoiceClip>, val extras: List<VoiceClip>, val overlays: List<OverlayClip>)
    private val undoStack = ArrayList<Snap>()
    private val redoStack = ArrayList<Snap>()
    private var lastPush = 0L
    var canUndo by mutableStateOf(false); private set
    var canRedo by mutableStateOf(false); private set

    private fun snap() = Snap(clips.toList(), voices.toList(), extras.toList(), overlays.toList())

    /** বদলের আগে অবস্থা রাখে। টানাটানির মতো টানা বদল (force=false) ০.৭ সেকেন্ডের মধ্যে একসাথে একটা ধাপ ধরা হয় */
    private fun pushUndo(force: Boolean) {
        val now = System.currentTimeMillis()
        val coalesce = !force && undoStack.isNotEmpty() && now - lastPush < 700L
        lastPush = now
        if (coalesce) return
        undoStack.add(snap())
        if (undoStack.size > 60) undoStack.removeAt(0)
        redoStack.clear()
        canUndo = true
        canRedo = false
    }

    private fun restore(sn: Snap) {
        clips.clear(); clips.addAll(sn.clips)
        voices.clear(); voices.addAll(sn.voices)
        extras.clear(); extras.addAll(sn.extras)
        overlays.clear(); overlays.addAll(sn.overlays)
        refreshThumb()
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        redoStack.add(snap())
        restore(undoStack.removeAt(undoStack.lastIndex))
        lastPush = 0L
        canUndo = undoStack.isNotEmpty(); canRedo = true
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        undoStack.add(snap())
        restore(redoStack.removeAt(redoStack.lastIndex))
        lastPush = 0L
        canUndo = true; canRedo = redoStack.isNotEmpty()
    }

    // ---------- ভয়েস স্প্লিট ও স্পিচ এড়ানো ----------

    /** atUs = পুরো টাইমলাইনের সময়। ভয়েসটাকে দুই অংশ করে; খুব কিনারায় হলে false */
    fun splitVoice(i: Int, atUs: Long): Boolean {
        if (i !in voices.indices) return false
        val v = voices[i]
        val local = atUs - v.startUs + v.trimStartUs
        if (local <= v.trimStartUs + 300_000L || local >= v.trimEndUs - 300_000L) return false
        pushUndo(true)
        voices[i] = v.copy(trimEndUs = local)
        voices.add(i + 1, v.copy(id = ClipIds.next(), startUs = atUs, trimStartUs = local))
        return true
    }

    /** [aUs, bUs) সময়ের ভেতরের ভয়েস কেটে বাদ দেয়; বাইরের অংশ থাকে (কিছু সরে না) */
    fun cutVoicesRange(aUs: Long, bUs: Long) {
        if (bUs <= aUs) return
        pushUndo(true)
        val out = ArrayList<VoiceClip>()
        for (v in voices) {
            if (v.endUs <= aUs || v.startUs >= bUs) { out += v; continue }
            if (v.startUs < aUs) {
                val l = v.copy(trimEndUs = v.trimStartUs + (aUs - v.startUs))
                if (l.lenUs >= 100_000L) out += l
            }
            if (v.endUs > bUs) {
                val r = v.copy(id = ClipIds.next(), startUs = bUs, trimStartUs = v.trimStartUs + (bUs - v.startUs))
                if (r.lenUs >= 100_000L) out += r
            }
        }
        voices.clear(); voices.addAll(out)
    }

    /**
     * স্পিচ ক্লিপের নিচে পড়া ভয়েস স্পিচের আগে কেটে যায়, বাকি অংশ স্পিচ শেষের পরের ফুটেজে সরে যায়।
     * পরের ভয়েসগুলোও একই পরিমাণ পিছিয়ে যায় (ক্রম ঠিক থাকে)।
     */
    fun arrangeAroundSpeech(push: Boolean = true) {
        val speech = speechRanges().sortedBy { it.first }
        if (speech.isEmpty() || voices.isEmpty()) return
        val gap = 200_000L
        val sorted = voices.sortedBy { it.startUs }
        val out = ArrayList<VoiceClip>()
        var delay = 0L
        var changed = false
        for (v in sorted) {
            var pos = v.startUs + delay
            var trimS = v.trimStartUs
            var rem = v.lenUs
            var added = 0L
            var first = true
            var guard = 0
            while (rem > 0 && guard++ < 60) {
                val hit = speech.firstOrNull { (a, b) -> pos < b && pos + rem > a }
                if (hit == null) {
                    out += v.copy(id = if (first) v.id else ClipIds.next(), startUs = pos, trimStartUs = trimS, trimEndUs = trimS + rem)
                    first = false
                    rem = 0
                    break
                }
                val (a, b) = hit
                changed = true
                if (a > pos + 200_000L) {
                    val len = a - pos
                    out += v.copy(id = if (first) v.id else ClipIds.next(), startUs = pos, trimStartUs = trimS, trimEndUs = trimS + len)
                    first = false
                    trimS += len
                    rem -= len
                    pos = b + gap
                    added += b + gap - a
                } else {
                    val np = b + gap
                    added += np - pos
                    pos = np
                }
            }
            delay += added
        }
        if (!changed) return
        if (push) pushUndo(true)
        voices.clear()
        voices.addAll(out)
    }

    // ---------- ক্লিপের মাঝের ট্রানজিশন ----------
    var transitionMs by mutableIntStateOf(prefs.getInt("transMs", 300)); private set
    fun updateTransition(ms: Int) { transitionMs = ms; prefs.edit().putInt("transMs", ms).apply() }

    fun setTrim(i: Int, startUs: Long, endUs: Long) {
        pushUndo(false)
        if (i !in clips.indices) return
        val c = clips[i]
        val s = startUs.coerceIn(0L, c.durationUs - 500_000L)
        val e = endUs.coerceIn(s + 500_000L, c.durationUs)
        clips[i] = c.copy(trimStartUs = s, trimEndUs = e)
        if (i == 0) refreshThumb()
    }

    // ---------- এই প্রজেক্টের হেডিং টুইক (প্রিসেট বদলায় না) ----------

    /** null = প্রিসেটের এলাইন */
    var headAlign by mutableStateOf<Int?>(null); private set
    var headDx by mutableFloatStateOf(0f); private set
    var headDy by mutableFloatStateOf(0f); private set

    fun updateHeadAlign(a: Int?) { headAlign = a }
    fun nudgeHead(dx: Float, dy: Float) {
        headDx = (headDx + dx).coerceIn(-1f, 1f)
        headDy = (headDy + dy).coerceIn(-1f, 1f)
    }
    fun resetHeadTweak() { headAlign = null; headDx = 0f; headDy = 0f }

    fun variantForTarget(w: Int, h: Int): Variant? = variantFor(selectedPreset, w, h)

    fun variantFor(p: Preset?, w: Int, h: Int): Variant? =
        p?.variantFor(w, h)?.let {
            it.copy(align = headAlign ?: it.align, offX = it.offX + headDx, offY = it.offY + headDy)
        }

    // একসাথে এক্সপোর্টের প্রিসেট বাছাই। না বাছলে প্রথম দুইটা প্রিসেট ডিফল্ট
    val exportPresetIds = mutableStateListOf<String>()
    private var presetsTouched = false

    fun exportPresets(): List<Preset> =
        if (!presetsTouched) styled.take(2) else styled.filter { it.id in exportPresetIds }

    fun togglePreset(id: String) {
        if (!presetsTouched) {
            exportPresetIds.clear(); exportPresetIds.addAll(styled.take(2).map { it.id })
            presetsTouched = true
        }
        if (id in exportPresetIds) exportPresetIds.remove(id) else exportPresetIds.add(id)
        if (id in exportPresetIds) selectedPresetId = id
        else exportPresets().firstOrNull()?.let { selectedPresetId = it.id }
    }

    fun setCrop(i: Int, crop: Crop) {
        pushUndo(false)
        if (i in clips.indices) clips[i] = clips[i].copy(crop = crop)
    }

    // ---------- এক্সপোর্ট সাইজ ----------

    val allSizes = listOf(
        ExportTarget("১৬:৯ • ১৯২০×১০৮০", 1920, 1080, "16x9"),
        ExportTarget("১:১ • ১০৮০×১০৮০", 1080, 1080, "1x1"),
        ExportTarget("৯:১৬ • ১০৮০×১৯২০", 1080, 1920, "9x16"),
        ExportTarget("৪:৫ • ১০৮০×১৩৫০", 1080, 1350, "4x5"),
    )

    var selectedSizes by mutableStateOf(
        prefs.getStringSet("sizes", null)?.toSet() ?: setOf("16x9", "1x1"),
    ); private set
    var customOn by mutableStateOf(prefs.getBoolean("customOn", false)); private set
    var customW by mutableStateOf(prefs.getInt("customW", 1080)); private set
    var customH by mutableStateOf(prefs.getInt("customH", 1080)); private set

    fun toggleSize(id: String) {
        selectedSizes = if (id in selectedSizes) selectedSizes - id else selectedSizes + id
        prefs.edit().putStringSet("sizes", selectedSizes).apply()
    }

    fun setCustom(on: Boolean, w: Int, h: Int) {
        customOn = on; customW = w; customH = h
        prefs.edit().putBoolean("customOn", on).putInt("customW", w).putInt("customH", h).apply()
    }

    /** কোয়ালিটি = ছোট দিকের পিক্সেল (১০৮০/৭২০/৪৮০) */
    val qualities = listOf(1080, 720, 480)
    var quality by mutableIntStateOf(prefs.getInt("quality", 1080)); private set
    fun updateQuality(q: Int) {
        quality = q
        prefs.edit().putInt("quality", q).apply()
    }

    /** বেস সাইজ (১০৮০ ভিত্তিক) কে বর্তমান কোয়ালিটিতে নামায়; লেবেলে আসল মাপ দেখায় */
    fun scaled(t: ExportTarget): ExportTarget {
        val w = ((t.w * quality / 1080) / 2 * 2).coerceAtLeast(2)
        val h = ((t.h * quality / 1080) / 2 * 2).coerceAtLeast(2)
        return ExportTarget("${t.label.substringBefore(" •")} • ${w.bn()}×${h.bn()}", w, h, "${t.suffix}_${quality}p")
    }

    private fun customTarget(): ExportTarget {
        val w = (customW / 2 * 2).coerceIn(240, 3840)
        val h = (customH / 2 * 2).coerceIn(240, 3840)
        return ExportTarget("কাস্টম • ${w.bn()}×${h.bn()}", w, h, "${w}x$h")
    }

    /** প্রতিটা প্রিসেটের নিজস্ব সাইজ বাছাই ("custom" = কাস্টম)। না বাছলে সাধারণ ডিফল্ট সাইজ */
    fun sizesFor(pid: String): Set<String> =
        presetSizes[pid]
            ?: prefs.getStringSet("psz_$pid", null)?.toSet()
            ?: (selectedSizes + if (customOn) setOf("custom") else emptySet())

    private val presetSizes = mutableStateMapOf<String, Set<String>>()

    fun toggleSizeFor(pid: String, key: String) {
        val cur = sizesFor(pid)
        val nv = if (key in cur) cur - key else cur + key
        presetSizes[pid] = nv
        prefs.edit().putStringSet("psz_$pid", nv).apply()
    }

    fun targetsFor(pid: String): List<ExportTarget> {
        val set = sizesFor(pid)
        val list = allSizes.filter { it.suffix in set }.map { scaled(it) }.toMutableList()
        if ("custom" in set) list += customTarget()
        return list
    }

    /** এক্সপোর্টের সব কাজ: (প্রিসেট, সাইজ)। প্রতিটা প্রিসেটের নিজের বাছা সাইজ অনুযায়ী */
    fun exportJobs(): List<Pair<Preset, ExportTarget>> =
        exportPresets().ifEmpty { listOfNotNull(selectedPreset) }.flatMap { p -> targetsFor(p.id).map { p to it } }

    fun activeTargets(): List<ExportTarget> {
        val j = exportJobs()
        if (j.isNotEmpty()) return j.map { it.second }.distinctBy { it.suffix }
        val list = allSizes.filter { it.suffix in selectedSizes }.map { scaled(it) }.toMutableList()
        if (customOn) list += customTarget()
        return list
    }

    /** atUs = মূল ভিডিওর ভেতরের সময়। ক্লিপটাকে দুই অংশ করে; খুব কিনারায় হলে false */
    fun splitClip(i: Int, atUs: Long): Boolean {
        pushUndo(true)
        if (i !in clips.indices) return false
        val c = clips[i]
        if (atUs <= c.trimStartUs + 300_000L || atUs >= c.trimEndUs - 300_000L) return false
        clips[i] = c.copy(trimEndUs = atUs)
        clips.add(i + 1, c.copy(id = ClipIds.next(), trimStartUs = atUs))
        return true
    }

    fun setVolume(i: Int, v: Float, all: Boolean = false) {
        pushUndo(false)
        val nv = v.coerceIn(0f, 2f)
        if (all) for (j in clips.indices) clips[j] = clips[j].copy(volume = nv)
        else if (i in clips.indices) clips[i] = clips[i].copy(volume = nv)
    }

    fun setSpeed(i: Int, v: Float, all: Boolean = false) {
        pushUndo(false)
        val nv = v.coerceIn(0.25f, 4f)
        if (all) for (j in clips.indices) clips[j] = clips[j].copy(speed = nv)
        else if (i in clips.indices) clips[i] = clips[i].copy(speed = nv)
    }

    fun setSpeech(i: Int, on: Boolean) {
        pushUndo(true)
        if (i in clips.indices) clips[i] = clips[i].copy(isSpeech = on)
        if (on) arrangeAroundSpeech(false)
    }

    fun setLower(i: Int, name: String, role: String) {
        pushUndo(false)
        if (i in clips.indices) clips[i] = clips[i].copy(lowerName = name, lowerRole = role)
    }

    /** স্পিচ ক্লিপগুলোর পুরো-টাইমলাইন সময় (এখানে নিউজ ভয়েস থেমে থাকবে) */
    fun speechRanges(): List<Pair<Long, Long>> {
        val out = ArrayList<Pair<Long, Long>>()
        var g = 0L
        for (c in clips) {
            val e = g + c.effectiveUs
            if (c.isSpeech) out += g to e
            g = e
        }
        return out
    }

    /** স্পিচ ক্লিপে নাম/পদবি বার: শুরুর ০.৫ সেকেন্ড পর থেকে সর্বোচ্চ ৬ সেকেন্ড */
    fun lowerThirdSegs(list: List<Clip> = clips.toList()): List<LowerThirdSeg> {
        val out = ArrayList<LowerThirdSeg>()
        var g = 0L
        for (c in list) {
            val e = g + c.effectiveUs
            if (c.isSpeech && (c.lowerName.isNotBlank() || c.lowerRole.isNotBlank())) {
                val s = g + 500_000L
                val end = minOf(e - 200_000L, s + 6_000_000L)
                if (end > s + 800_000L) out += LowerThirdSeg(s, end, c.lowerName, c.lowerRole)
            }
            g = e
        }
        return out
    }

    fun importVoice(uri: Uri, startUs: Long) {
        pushUndo(true)
        if (voiceGen != null) return
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            voiceError = null
            voiceGen = "ডিকোড হচ্ছে"
            runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            val f = File(File(ctx.filesDir, "voice").apply { mkdirs() }, "v${System.nanoTime()}.wav")
            var name = "রেকর্ড করা ভয়েস"
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) name = c.getString(0) ?: name
            }
            val pcm = withContext(Dispatchers.IO) {
                if (AudioDecoder.decodeToWav(ctx, uri, f)) Wav.read(f.path) else null
            }
            if (pcm == null || pcm.data.isEmpty()) {
                f.delete()
                voiceError = "এই অডিও ফাইল পড়া যায়নি"
            } else {
                val dur = pcm.data.size * 1_000_000L / pcm.rate
                voices += VoiceClip(ClipIds.next(), f.path, startUs, dur, text = name)
                arrangeAroundSpeech(false)
            }
            voiceGen = null
        }
    }

    // ---------- অটো নিউজ ভিডিও ----------
    val autoItems = mutableStateListOf<AutoItem>()
    var autoCaptions by mutableStateOf("")
    var autoVoiceMode by mutableIntStateOf(0)
    var autoScript by mutableStateOf("")
    var autoRecorded by mutableStateOf<Uri?>(null); private set
    var autoRecordedName by mutableStateOf<String?>(null); private set
    var autoBusy by mutableStateOf<String?>(null); private set
    var autoError by mutableStateOf<String?>(null); private set

    private fun displayName(uri: Uri): String {
        var n = "ফাইল"
        runCatching {
            getApplication<Application>().contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) n = c.getString(0) ?: n
            }
        }
        return n
    }

    private fun persist(uri: Uri) {
        runCatching {
            getApplication<Application>().contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun autoAdd(kind: Int, uris: List<Uri>) {
        if (uris.isEmpty()) return
        uris.forEach { persist(it) }
        if (kind == 2) {
            autoItems += AutoItem(ClipIds.next(), 2, uris, displayName(uris.first()) + if (uris.size > 1) " …" else "")
        } else {
            uris.forEach { autoItems += AutoItem(ClipIds.next(), kind, listOf(it), displayName(it)) }
        }
    }

    fun autoUpdate(id: Long, f: (AutoItem) -> AutoItem) {
        val i = autoItems.indexOfFirst { it.id == id }
        if (i >= 0) autoItems[i] = f(autoItems[i])
    }

    fun autoRemove(i: Int) { if (i in autoItems.indices) autoItems.removeAt(i) }

    fun autoMove(i: Int, d: Int) {
        val j = i + d
        if (i !in autoItems.indices || j !in autoItems.indices) return
        val x = autoItems.removeAt(i)
        autoItems.add(j, x)
    }

    fun autoSetRecorded(uri: Uri?) {
        if (uri == null) return
        persist(uri)
        autoRecorded = uri
        autoRecordedName = displayName(uri)
    }

    /** সব ধাপ থেকে ক্লিপ, ক্যাপশন ও ভয়েস সাজিয়ে এডিট প্রজেক্টে বসায়; শেষে onDone */
    fun buildAuto(onDone: () -> Unit) {
        pushUndo(true)
        if (autoBusy != null) return
        if (autoItems.isEmpty()) { autoError = "আগে ফুটেজ বা ছবি যোগ করুন"; return }
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            autoError = null
            val built = ArrayList<Clip>()
            val items = autoItems.toList()
            for ((n, it) in items.withIndex()) {
                autoBusy = "প্রস্তুত হচ্ছে ${(n + 1).bn()}/${items.size.bn()}"
                if (it.kind == 2) {
                    autoBusy = "ছবির ভিডিও বানানো হচ্ছে ${(n + 1).bn()}/${items.size.bn()}"
                    val f = File(File(ctx.filesDir, "auto").apply { mkdirs() }, "img_${System.nanoTime()}.mp4")
                    val ok = ImageClipMaker.make(ctx, it.uris, it.imageSec, it.anim, blurAmount, 1f - darkness, f)
                    val c0 = if (ok) withContext(Dispatchers.IO) { readClip(Uri.fromFile(f)) } else null
                    val c = if (c0 != null && it.uris.size == 1) c0.copy(imgUri = it.uris[0], imgSec = it.imageSec, imgAnim = it.anim) else c0
                    if (c == null) {
                        autoError = "ছবির ভিডিও বানানো যায়নি"
                        autoBusy = null
                        return@launch
                    }
                    built += c
                } else {
                    for (u in it.uris) {
                        val c = withContext(Dispatchers.IO) { readClip(u) } ?: continue
                        var cc = if (it.kind == 1) c.copy(isSpeech = true, lowerName = it.name.trim(), lowerRole = it.role.trim()) else c
                        if (it.uris.size == 1 && it.trimEndUs > it.trimStartUs) {
                            cc = cc.copy(trimStartUs = it.trimStartUs.coerceIn(0L, cc.durationUs), trimEndUs = it.trimEndUs.coerceIn(1L, cc.durationUs))
                        }
                        built += cc
                    }
                }
            }
            if (built.isEmpty()) {
                autoError = "কোনো ফুটেজ পড়া যায়নি"
                autoBusy = null
                return@launch
            }
            clips.clear()
            clips.addAll(built)
            refreshThumb()
            voices.clear()

            val caps = autoCaptions.lines().map { it.trim() }.filter { it.isNotEmpty() }.take(10)
            applyHeadingText(caps.joinToString("\n"))

            // নিউজ ভয়েস বসানো, স্পিচ ক্লিপের সময় এড়িয়ে
            val speech = speechRanges()
            fun place(start: Long, dur: Long): Long {
                var t = start
                var moved = true
                while (moved) {
                    moved = false
                    for ((a, b) in speech) if (t < b && t + dur > a) { t = b + 300_000L; moved = true }
                }
                return t
            }
            val dir = File(ctx.filesDir, "voice").apply { mkdirs() }
            if (autoVoiceMode == 0) {
                val scriptLines = autoScript.lines().map { it.trim() }.filter { it.isNotEmpty() }
                if (scriptLines.isNotEmpty()) {
                    autoBusy = "ভয়েস ইঞ্জিন চালু হচ্ছে…"
                    Kiki.refresh(ctx)
                    tts.loadPrefs(ctx)
                    if (!tts.offPhone) {
                        tts.init()
                        var waited = 0
                        while (!tts.ready && tts.error == null && waited < 40) { delay(200); waited++ }
                    }
                    if (!tts.offPhone && !tts.ready) {
                        autoError = tts.error ?: "ভয়েস ইঞ্জিন চালু হয়নি"
                    } else {
                        var t = 0L
                        for ((k, line) in scriptLines.withIndex()) {
                            autoBusy = "ভয়েস তৈরি ${(k + 1).bn()}/${scriptLines.size.bn()}"
                            val f = File(dir, "v${System.nanoTime()}.wav")
                            val ok = tts.synth(line, f)
                            val pcm = if (ok) withContext(Dispatchers.IO) { Wav.read(f.path) } else null
                            if (pcm == null || pcm.data.isEmpty()) {
                                f.delete()
                                autoError = engineError() ?: "ভয়েস তৈরি হয়নি"
                                break
                            }
                            val dur = pcm.data.size * 1_000_000L / pcm.rate
                            val s = t
                            voices += VoiceClip(ClipIds.next(), f.path, s, dur, text = line)
                            t = s + dur + 400_000L
                        }
                    }
                }
            } else if (autoVoiceMode == 1) {
                val u = autoRecorded
                if (u == null) {
                    autoError = "রেকর্ড করা ভয়েস বাছা হয়নি"
                } else {
                    autoBusy = "ভয়েস ডিকোড হচ্ছে…"
                    val f = File(dir, "v${System.nanoTime()}.wav")
                    val pcm = withContext(Dispatchers.IO) { if (AudioDecoder.decodeToWav(ctx, u, f)) Wav.read(f.path) else null }
                    if (pcm == null || pcm.data.isEmpty()) {
                        f.delete()
                        autoError = "ভয়েস ফাইল পড়া যায়নি"
                    } else {
                        val dur = pcm.data.size * 1_000_000L / pcm.rate
                        voices += VoiceClip(ClipIds.next(), f.path, 0L, dur, text = autoRecordedName ?: "ভয়েস")
                    }
                }
            }
            arrangeAroundSpeech(false)
            autoBuilt = true
            autoBusy = null
            onDone()
        }
    }

    fun duplicateClip(i: Int) {
        pushUndo(true)
        if (i !in clips.indices) return
        clips.add(i + 1, clips[i].copy(id = ClipIds.next()))
    }

    fun setAdjust(i: Int, a: Adjust, all: Boolean = false) {
        pushUndo(false)
        if (all) for (j in clips.indices) clips[j] = clips[j].copy(adj = a)
        else if (i in clips.indices) clips[i] = clips[i].copy(adj = a)
    }

    // ---------- এক্সট্রা অডিও লেন (মিউজিক/BGM/সাউন্ড) ----------
    val extras = mutableStateListOf<VoiceClip>()
    /** প্রিভিউ অডিও মিক্সের ক্যাশ: কিছু না বদলালে এডিট স্ক্রিনে ফিরলে আবার বানাতে হয় না */
    var lastMixKey: Any? = null
    var lastMixFile: File? = null
    var extraBusy by mutableStateOf(false); private set
    var extraError by mutableStateOf<String?>(null); private set

    /** ক্লিপগুলো সময়ের ক্রমে সাজিয়ে প্রথম খালি লেনে বসায় (লেন ১, ২, ৩...) */
    private fun relaneExtras() {
        val order = extras.indices.sortedBy { extras[it].startUs }
        val laneEnd = ArrayList<Long>()
        val res = HashMap<Int, Int>()
        for (i in order) {
            val c = extras[i]
            var k = laneEnd.indexOfFirst { it <= c.startUs }
            if (k < 0) { laneEnd.add(0L); k = laneEnd.lastIndex }
            laneEnd[k] = c.endUs
            res[i] = k + 1
        }
        for (i in extras.indices) { val l = res[i] ?: 1; if (extras[i].lane != l) extras[i] = extras[i].copy(lane = l) }
    }

    fun addExtra(uri: Uri, startUs: Long) {
        if (extraBusy) return
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            extraBusy = true
            extraError = null
            runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            val f = File(File(ctx.filesDir, "voice").apply { mkdirs() }, "m${System.nanoTime()}.wav")
            var name = "অডিও"
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) name = c.getString(0) ?: name
            }
            val pcm = withContext(Dispatchers.IO) { if (AudioDecoder.decodeToWav(ctx, uri, f)) Wav.read(f.path) else null }
            if (pcm == null || pcm.data.isEmpty()) {
                f.delete()
                extraError = "এই অডিও ফাইল পড়া যায়নি"
            } else {
                pushUndo(true)
                val dur = pcm.data.size * 1_000_000L / pcm.rate
                extras += VoiceClip(ClipIds.next(), f.path, startUs.coerceAtLeast(0L), dur, volume = 0.6f, text = name, lane = 1)
                relaneExtras()
            }
            extraBusy = false
        }
    }

    fun moveExtra(i: Int, startUs: Long) {
        pushUndo(false)
        if (i in extras.indices) { extras[i] = extras[i].copy(startUs = startUs.coerceAtLeast(0L)); relaneExtras() }
    }

    fun trimExtra(i: Int, dl: Long, dr: Long) {
        pushUndo(false)
        if (i !in extras.indices) return
        val v = extras[i]
        val minLen = 300_000L
        val ns = (v.trimStartUs + dl).coerceIn(0L, v.trimEndUs - minLen)
        val ne = (v.trimEndUs + dr).coerceIn(ns + minLen, v.durationUs)
        extras[i] = v.copy(trimStartUs = ns, trimEndUs = ne, startUs = (v.startUs + (ns - v.trimStartUs)).coerceAtLeast(0L))
        relaneExtras()
    }

    fun setExtraVolume(i: Int, vol: Float) {
        pushUndo(false)
        if (i in extras.indices) extras[i] = extras[i].copy(volume = vol.coerceIn(0f, 2f))
    }

    fun removeExtra(i: Int) {
        pushUndo(true)
        if (i in extras.indices) { extras.removeAt(i); relaneExtras() }
    }

    fun splitExtra(i: Int, atUs: Long): Boolean {
        if (i !in extras.indices) return false
        val v = extras[i]
        if (atUs <= v.startUs + 300_000L || atUs >= v.endUs - 300_000L) return false
        pushUndo(true)
        val local = v.trimStartUs + (atUs - v.startUs)
        extras[i] = v.copy(trimEndUs = local)
        extras.add(i + 1, v.copy(id = ClipIds.next(), startUs = atUs, trimStartUs = local))
        relaneExtras()
        return true
    }

    /** অডিওটা ভিডিওর শেষ পর্যন্ত বারবার বসায় (লুপ) */
    fun repeatExtraToEnd(i: Int) {
        if (i !in extras.indices) return
        val v = extras[i]
        val total = clips.sumOf { it.effectiveUs }
        if (v.lenUs < 500_000L || v.endUs >= total) return
        pushUndo(true)
        var t = v.endUs
        var n = 0
        while (t < total && n < 60) {
            val end = minOf(v.lenUs, total - t)
            extras += v.copy(id = ClipIds.next(), startUs = t, trimEndUs = v.trimStartUs + end)
            t += v.lenUs
            n++
        }
        relaneExtras()
    }

    // ---------- ওভারলে লেন (ছবি/ভিডিও) ----------
    val overlays = mutableStateListOf<OverlayClip>()

    private fun relaneOverlays() {
        val order = overlays.indices.sortedBy { overlays[it].startUs }
        val laneEnd = ArrayList<Long>()
        val res = HashMap<Int, Int>()
        for (i in order) {
            val c = overlays[i]
            var k = laneEnd.indexOfFirst { it <= c.startUs }
            if (k < 0) { laneEnd.add(0L); k = laneEnd.lastIndex }
            laneEnd[k] = c.endUs
            res[i] = k
        }
        for (i in overlays.indices) { val l = res[i] ?: 0; if (overlays[i].lane != l) overlays[i] = overlays[i].copy(lane = l) }
    }

    fun addOverlay(uri: Uri, isImage: Boolean, startUs: Long) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            var name = if (isImage) "ছবি" else "ভিডিও"
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) name = c.getString(0) ?: name
            }
            var dur = 0L
            if (!isImage) {
                dur = withContext(Dispatchers.IO) {
                    val mmr = MediaMetadataRetriever()
                    try {
                        mmr.setDataSource(ctx, uri)
                        (mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) * 1000L
                    } catch (e: Exception) { 0L } finally { mmr.release() }
                }
                if (dur <= 0L) return@launch
            }
            pushUndo(true)
            overlays += OverlayClip(
                ClipIds.next(), uri, isImage, name, startUs.coerceAtLeast(0L),
                if (isImage) 4_000_000L else dur, srcDurUs = dur,
            )
            relaneOverlays()
        }
    }

    fun moveOverlay(i: Int, startUs: Long) {
        pushUndo(false)
        if (i in overlays.indices) { overlays[i] = overlays[i].copy(startUs = startUs.coerceAtLeast(0L)); relaneOverlays() }
    }

    fun trimOverlay(i: Int, dl: Long, dr: Long) {
        pushUndo(false)
        if (i !in overlays.indices) return
        val o = overlays[i]
        val minLen = 500_000L
        if (o.freeLen) {
            val ns = (o.startUs + dl).coerceAtLeast(0L).coerceAtMost(o.endUs - minLen)
            val ne = (o.endUs + dr).coerceAtLeast(ns + minLen)
            overlays[i] = o.copy(startUs = ns, lenUs = ne - ns)
        } else {
            val ts = (o.trimStartUs + dl).coerceIn(0L, o.trimStartUs + o.lenUs - minLen)
            val te = (o.trimStartUs + o.lenUs + dr).coerceIn(ts + minLen, o.srcDurUs)
            overlays[i] = o.copy(trimStartUs = ts, lenUs = te - ts, startUs = (o.startUs + (ts - o.trimStartUs)).coerceAtLeast(0L))
        }
        relaneOverlays()
    }

    fun setOverlayGeom(i: Int, cx: Float, cy: Float, size: Float) {
        pushUndo(false)
        if (i in overlays.indices) overlays[i] = overlays[i].copy(cx = cx.coerceIn(0f, 1f), cy = if (cy < 0f) -1f else cy.coerceIn(0f, 1f), size = size.coerceIn(0.05f, 2.5f))
    }

    /** লোয়ার থার্ড (নাম/পদবি) বসায়: ডিফল্টে হেডিং বারের ঠিক ওপরে, বাঁ দিকে */
    fun addLower(startUs: Long) {
        pushUndo(true)
        overlays += OverlayClip(
            ClipIds.next(), Uri.EMPTY, false, "লোয়ার থার্ড", startUs.coerceAtLeast(0L), 5_000_000L,
            cx = 0.05f, cy = -1f, size = 1f, kind = 2,
        )
        relaneOverlays()
    }

    fun setLowerText(i: Int, t1: String, t2: String) {
        pushUndo(false)
        if (i in overlays.indices) overlays[i] = overlays[i].copy(text1 = t1, text2 = t2)
    }

    fun duplicateVoice(i: Int) {
        if (i !in voices.indices) return
        pushUndo(true)
        val v = voices[i]
        voices.add(i + 1, v.copy(id = ClipIds.next(), startUs = v.endUs))
    }

    fun duplicateExtra(i: Int) {
        if (i !in extras.indices) return
        pushUndo(true)
        val v = extras[i]
        extras.add(i + 1, v.copy(id = ClipIds.next(), startUs = v.endUs))
        relaneExtras()
    }

    fun duplicateOverlay(i: Int) {
        if (i !in overlays.indices) return
        pushUndo(true)
        val o = overlays[i]
        overlays.add(i + 1, o.copy(id = ClipIds.next(), startUs = o.endUs))
        relaneOverlays()
    }

    fun removeOverlay(i: Int) {
        pushUndo(true)
        if (i in overlays.indices) { overlays.removeAt(i); relaneOverlays() }
    }

    // ---------- AI ভয়েস (ফোনের TTS) ----------
    val tts = TtsHelper(app)
    val voices = mutableStateListOf<VoiceClip>()
    var duckOn by mutableStateOf(true); private set
    var duckLevel by mutableFloatStateOf(0.1f); private set
    var voiceGen by mutableStateOf<String?>(null); private set
    var voiceError by mutableStateOf<String?>(null); private set

    fun updateDuckOn(v: Boolean) { duckOn = v }
    fun updateDuckLevel(v: Float) { duckLevel = v.coerceIn(0f, 0.6f) }

    /** ভয়েস থাকা সময়ের তালিকা (জোড়া লাগানো), এই সময়ে ভিডিওর শব্দ কমবে */
    fun duckIntervals(): List<Pair<Long, Long>> {
        if (!duckOn || voices.isEmpty()) return emptyList()
        val sorted = voices.map { it.startUs to it.endUs }.filter { it.second > it.first }.sortedBy { it.first }
        val merged = ArrayList<Pair<Long, Long>>()
        for (p in sorted) {
            val last = merged.lastOrNull()
            if (last != null && p.first <= last.second + 150_000L) merged[merged.lastIndex] = last.first to maxOf(last.second, p.second)
            else merged += p
        }
        // স্পিচ ক্লিপে নিউজ ভয়েস মিউট, তাই ওখানে ভিডিওর শব্দ কমানো হয় না
        var cur: List<Pair<Long, Long>> = merged
        for ((sa, sb) in speechRanges()) {
            val next = ArrayList<Pair<Long, Long>>()
            for ((a, b) in cur) {
                if (b <= sa || a >= sb) { next += a to b; continue }
                if (a < sa) next += a to sa
                if (b > sb) next += sb to b
            }
            cur = next
        }
        return cur
    }

    /** এক্সপোর্টের এরর কোড ও কারণের শৃঙ্খল দেখায়, যাতে আসল সমস্যা ধরা যায় */
    private fun describeError(t: Throwable): String {
        val sb = StringBuilder()
        (t as? androidx.media3.transformer.ExportException)?.let { sb.append(it.errorCodeName).append(": ") }
        sb.append(t.message ?: t.javaClass.simpleName)
        var c = t.cause
        var n = 0
        while (c != null && n < 3) {
            sb.append(" ← ").append(c.javaClass.simpleName).append(": ").append(c.message ?: "")
            c = c.cause
            n++
        }
        return sb.toString()
    }

    private fun engineError(): String? = when {
        tts.cloudActive -> CloudTts.error
        tts.elevenActive -> Eleven.error
        tts.kikiActive -> Kiki.error
        else -> null
    }

    fun generateVoices(lines: List<String>, startUs: Long) {
        pushUndo(true)
        val list = lines.map { it.trim() }.filter { it.isNotEmpty() }
        if (list.isEmpty() || voiceGen != null) return
        val dir = File(getApplication<Application>().filesDir, "voice").apply { mkdirs() }
        viewModelScope.launch {
            voiceError = null
            var t = startUs
            for ((n, line) in list.withIndex()) {
                voiceGen = "${(n + 1).bn()}/${list.size.bn()}"
                val f = File(dir, "v${System.nanoTime()}.wav")
                val ok = tts.synth(line, f)
                val pcm = if (ok) withContext(Dispatchers.IO) { Wav.read(f.path) } else null
                if (pcm == null || pcm.data.isEmpty()) {
                    f.delete()
                    voiceError = engineError() ?: "ভয়েস তৈরি হয়নি। ফোনের টেক্সট-টু-স্পিচ সেটিংসে বাংলা ভয়েস ঠিক আছে কি না দেখুন।"
                    break
                }
                val dur = pcm.data.size * 1_000_000L / pcm.rate
                voices += VoiceClip(ClipIds.next(), f.path, t, dur, text = line)
                t += dur + 400_000L
            }
            arrangeAroundSpeech(false)
            voiceGen = null
        }
    }

    fun moveVoice(i: Int, startUs: Long) {
        pushUndo(false)
        if (i in voices.indices) voices[i] = voices[i].copy(startUs = startUs.coerceAtLeast(0L))
    }

    /** dl = বাম প্রান্ত কতটা ডানে সরল, dr = ডান প্রান্ত কতটা ডানে সরল (মাইক্রোসেকেন্ড, ঋণাত্মক হতে পারে) */
    fun trimVoice(i: Int, dl: Long, dr: Long) {
        pushUndo(false)
        if (i !in voices.indices) return
        val v = voices[i]
        val minLen = 300_000L
        var ns = (v.trimStartUs + dl).coerceIn(0L, v.trimEndUs - minLen)
        var ne = (v.trimEndUs + dr).coerceIn(ns + minLen, v.durationUs)
        val shift = ns - v.trimStartUs
        voices[i] = v.copy(trimStartUs = ns, trimEndUs = ne, startUs = (v.startUs + shift).coerceAtLeast(0L))
    }

    fun setVoiceVolume(i: Int, vol: Float) {
        pushUndo(false)
        if (i in voices.indices) voices[i] = voices[i].copy(volume = vol.coerceIn(0f, 2f))
    }

    fun removeVoice(i: Int) {
        pushUndo(true)
        if (i !in voices.indices) return
        voices.removeAt(i)
    }

    override fun onCleared() {
        tts.shutdown()
        super.onCleared()
    }


    // ---------- টাইমলাইনের থাম্বনেইল ----------
    val strips = mutableStateMapOf<Uri, List<Bitmap>>()
    private val stripLoading = HashSet<Uri>()

    fun ensureStrip(c: Clip) {
        if (c.uri in strips || !stripLoading.add(c.uri)) return
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            val list = withContext(Dispatchers.IO) {
                val out = ArrayList<Bitmap>()
                val mmr = MediaMetadataRetriever()
                try {
                    mmr.setDataSource(ctx, c.uri)
                    val n = 20
                    for (k in 0 until n) {
                        val t = ((k + 0.5) / n * c.durationUs).toLong()
                        val b = mmr.getFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        if (b != null) {
                            out += Bitmap.createScaledBitmap(
                                b, (b.width * 96f / b.height).toInt().coerceAtLeast(1), 96, true,
                            )
                        } else if (out.isNotEmpty()) out += out.last()
                    }
                } catch (e: Exception) {
                } finally {
                    mmr.release()
                }
                out.toList()
            }
            strips[c.uri] = list
        }
    }

    fun removeClip(i: Int) {
        pushUndo(true)
        clips.removeAt(i)
        refreshThumb()
    }

    fun moveClip(i: Int, delta: Int) {
        pushUndo(true)
        val j = i + delta
        if (j !in clips.indices) return
        val c = clips.removeAt(i)
        clips.add(j, c)
        refreshThumb()
    }

    private fun refreshThumb() {
        val first = clips.firstOrNull()
        if (first == null) {
            thumb = null
            return
        }
        viewModelScope.launch {
            thumb = withContext(Dispatchers.IO) {
                val mmr = MediaMetadataRetriever()
                try {
                    mmr.setDataSource(getApplication<Application>(), first.uri)
                    mmr.getFrameAtTime(first.trimStartUs + 500_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                } catch (e: Exception) {
                    null
                } finally {
                    mmr.release()
                }
            }
        }
    }

    // ---------- এক্সপোর্ট ----------

    fun startExport() {
        val presetList = exportPresets().ifEmpty { listOfNotNull(selectedPreset) }
        if (presetList.isEmpty()) return
        if (clips.isEmpty() || exportState is ExportUi.Running) return
        val segs = ScriptPlanner.plan(totalUs, lines.toList())
        if (segs.isEmpty()) return
        val clipList = clips.toList()
        // প্রতিটা প্রিসেটের নিজের বাছা সাইজ অনুযায়ী একটা করে ভিডিও, একই এডিট থেকে
        val jobs = presetList.flatMapIndexed { pi, p -> targetsFor(p.id).map { Triple(pi, p, it) } }
        if (jobs.isEmpty()) return
        val stamp = System.currentTimeMillis()
        val saved = mutableListOf<String>()
        val duckList = duckIntervals()
        val duckLvl = duckLevel
        val lowerList = lowerThirdSegs(clipList)
        val mutes = speechRanges()
        var voiceFile: File? = null

        fun next(i: Int) {
            if (i >= jobs.size) {
                exportState = ExportUi.Done(saved.toList())
                return
            }
            val (pi, jp, t) = jobs[i]
            val variant = variantFor(jp, t.w, t.h)
            if (variant == null) {
                exportState = ExportUi.Failed("প্রিসেটে কোনো ছবি নেই")
                return
            }
            val stage = (if (presetList.size > 1) jp.name.ifBlank { "প্রিসেট ${(pi + 1).bn()}" } + " • " else "") + "${t.label.substringBefore(" •")} (${(i + 1).bn()}/${jobs.size.bn()})"
            exportState = ExportUi.Running(stage, 0f)
            val tmp = File(getApplication<Application>().cacheDir, "export/${stamp}_p${pi + 1}_${t.suffix}.mp4")
            val ex = Exporter(getApplication())
            exporter = ex
            try {
                ex.start(
                    clipList, overlays.toList(), voiceFile, duckList, duckLvl, lowerList, segs, variant, t.w, t.h, blurAmount, 1f - darkness, tmp, transitionMs * 1000L,
                    jp.outroPath?.takeIf { File(it).exists() }?.let { Uri.fromFile(File(it)) }, jp.outroDurUs,
                    onProgress = { exportState = ExportUi.Running(stage, it) },
                    onDone = {
                        viewModelScope.launch {
                            val name = "news_${stamp}_p${pi + 1}_${t.suffix}.mp4"
                            val ok = withContext(Dispatchers.IO) { saveToGallery(tmp, name) }
                            tmp.delete()
                            if (ok) {
                                saved += name
                                next(i + 1)
                            } else {
                                exportState = ExportUi.Failed("ফাইল সেভ করা যায়নি")
                            }
                        }
                    },
                    onError = { exportState = ExportUi.Failed(describeError(it)) },
                )
            } catch (e: Exception) {
                exportState = ExportUi.Failed(e.message ?: e.toString())
            }
        }
        if (voices.isNotEmpty() || extras.isNotEmpty()) {
            val vs = voices.toList() + extras.toList()
            val totalUs = clipList.sumOf { it.effectiveUs }
            exportState = ExportUi.Running("ভয়েস মেশানো হচ্ছে", 0f)
            viewModelScope.launch {
                val f = File(getApplication<Application>().cacheDir, "export/voice_mix_$stamp.wav")
                val ok = withContext(Dispatchers.IO) { VoiceMixer.render(vs, totalUs, f, mutes, duckList, duckLvl) }
                if (ok) voiceFile = f
                next(0)
            }
        } else {
            next(0)
        }
    }

    fun cancelExport() {
        exporter?.cancel()
        exportState = ExportUi.Idle
    }

    fun dismissExportMessage() {
        if (exportState !is ExportUi.Running) exportState = ExportUi.Idle
    }

    private fun saveToGallery(file: File, name: String): Boolean {
        val resolver = getApplication<Application>().contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/NewsEditor")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return false
        return try {
            resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            true
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            false
        }
    }

    // কাজ (এক্সপোর্ট / ভয়েস / অটো সাজানো) চলার সময় ফোরগ্রাউন্ড সার্ভিস চালু রাখে, যাতে ব্যাকগ্রাউন্ডেও চলে
    init {
        viewModelScope.launch {
            snapshotFlow {
                when {
                    exportState is ExportUi.Running -> "ভিডিও এক্সপোর্ট চলছে"
                    autoBusy != null -> "অটো ভিডিও সাজানো হচ্ছে"
                    voiceGen != null -> "ভয়েস তৈরি হচ্ছে"
                    else -> null
                }
            }.distinctUntilChanged().collect { label ->
                if (label != null) KeepAliveService.start(getApplication(), label) else KeepAliveService.stop(getApplication())
            }
        }
    }
}
