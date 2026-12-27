package com.newseditor.app

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.effect.SpeedChangeEffect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.RgbMatrix
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.google.common.collect.ImmutableList
import java.io.File

/** কালো থেকে ফেড-ইন ও কালোতে ফেড-আউট (রঙের ম্যাট্রিক্স, সময় অনুযায়ী) */
@UnstableApi
private class FadeFx(private val inUs: Long, private val outUs: Long, private val durUs: Long) : RgbMatrix {
    private var base = -1L
    override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray {
        if (base < 0) base = presentationTimeUs
        val t = presentationTimeUs - base
        var g = 1f
        if (inUs > 0 && t < inUs) g = minOf(g, (t.toFloat() / inUs).coerceIn(0f, 1f))
        if (outUs > 0 && t > durUs - outUs) g = minOf(g, ((durUs - t).toFloat() / outUs).coerceIn(0f, 1f))
        val s = g * g * (3f - 2f * g)
        return floatArrayOf(s, 0f, 0f, 0f, 0f, s, 0f, 0f, 0f, 0f, s, 0f, 0f, 0f, 0f, 1f)
    }
}

@UnstableApi
private fun volumeProcessor(v: Float): AudioProcessor = ChannelMixingAudioProcessor().apply {
    putChannelMixingMatrix(ChannelMixingMatrix.create(1, 1).scaleBy(v))
    putChannelMixingMatrix(ChannelMixingMatrix.create(2, 2).scaleBy(v))
}

/**
 * ভয়েস চলা সময়ে ভিডিওর শব্দ কমায়। ক্লিপ না কেটে অডিও প্রসেসরে সময় ধরে ভলিউম নামায়
 * (অনেক টুকরো করলে লম্বা ভিডিওতে "Asset loader error" আসত)।
 * ranges = ক্লিপের নিজস্ব (স্পিড-পরবর্তী) সময়ে [শুরু, শেষ) মাইক্রোসেকেন্ড।
 */
@UnstableApi
private class DuckProcessor(
    private val ranges: List<LongArray>,
    private val level: Float,
    private val vol: Float,
) : BaseAudioProcessor() {
    private var frame = 0L
    private var gain = -1f
    private var target = vol

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat =
        if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT) inputAudioFormat else AudioProcessor.AudioFormat.NOT_SET

    override fun queueInput(inputBuffer: ByteBuffer) {
        val ch = inputAudioFormat.channelCount.coerceAtLeast(1)
        val rate = inputAudioFormat.sampleRate.coerceAtLeast(1)
        val n = inputBuffer.remaining() / (2 * ch)
        val out = replaceOutputBuffer(n * 2 * ch)
        val step = maxOf(vol, 0.0001f) / (0.04f * rate)
        for (i in 0 until n) {
            if ((frame and 255L) == 0L) {
                val t = frame * 1_000_000L / rate
                var ducked = false
                for (r in ranges) if (t >= r[0] && t < r[1]) { ducked = true; break }
                target = if (ducked) vol * level else vol
            }
            if (gain < 0f) gain = target
            gain = if (gain < target) minOf(target, gain + step) else maxOf(target, gain - step)
            for (c in 0 until ch) {
                val v = (inputBuffer.getShort() * gain).toInt().coerceIn(-32768, 32767)
                out.putShort(v.toShort())
            }
            frame++
        }
        out.flip()
    }
}

/** গ্লোবাল সময়ের duck-বিরতি থেকে প্রতিটা ক্লিপের নিজস্ব সময়ের বিরতি */
private fun localDuckRanges(clips: List<Clip>, intervals: List<Pair<Long, Long>>): List<List<LongArray>> {
    var g0 = 0L
    return clips.map { c ->
        val g1 = g0 + c.effectiveUs
        val list = intervals.filter { it.second > g0 && it.first < g1 }
            .map { longArrayOf((it.first - g0).coerceAtLeast(0L), (it.second - g0).coerceAtMost(g1 - g0)) }
        g0 = g1
        list
    }
}

data class ExportTarget(val label: String, val w: Int, val h: Int, val suffix: String)

/** একটা আউটপুট সাইজের জন্য এক্সপোর্ট। মেইন থ্রেড থেকে চালাতে হবে। */
@UnstableApi
class Exporter(private val ctx: Context) {
    private var transformer: Transformer? = null
    private val handler = Handler(Looper.getMainLooper())
    private var polling = false
    private var overlayLayer: OverlayLayer? = null

    fun start(
        clips: List<Clip>,
        overlayItems: List<OverlayClip>,
        voiceFile: File?,
        duck: List<Pair<Long, Long>>,
        duckLevel: Float,
        lower: List<LowerThirdSeg>,
        segs: List<Segment>,
        preset: Variant,
        w: Int,
        h: Int,
        blur: Float,
        dim: Float,
        outFile: File,
        transitionUs: Long,
        outroUri: android.net.Uri? = null,
        outroDurUs: Long = 0L,
        onProgress: (Float) -> Unit,
        onDone: () -> Unit,
        onError: (Throwable) -> Unit,
    ) {
        outFile.parentFile?.mkdirs()
        outFile.delete()

        val expanded = clips
        val duckLocal = localDuckRanges(clips, duck)
        val items = expanded.mapIndexed { idx, clip ->
            val mediaItem = if (clip.isTrimmed) {
                MediaItem.Builder()
                    .setUri(clip.uri)
                    .setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(clip.trimStartUs / 1000)
                            .setEndPositionMs(clip.trimEndUs / 1000)
                            .build(),
                    )
                    .build()
            } else {
                MediaItem.fromUri(clip.uri)
            }
            val vfx = ArrayList<Effect>()
            if (clip.speed != 1f) vfx += SpeedChangeEffect(clip.speed)
            vfx += clip.adj.toEffects()
            vfx += BlurFitEffect(w, h, blur, dim, clip.crop)
            // ফুটেজ বদলের জায়গায় নরম ফেড (কালোর মধ্য দিয়ে); ভয়েসের জন্য কাটা টুকরোর মাঝে নয়
            val fadeIn = idx > 0 && true
            val fadeOut = (idx < expanded.lastIndex || outroUri != null) && true
            if (transitionUs > 0 && (fadeIn || fadeOut)) {
                val d = minOf(transitionUs, clip.effectiveUs / 3)
                vfx += FadeFx(if (fadeIn) d else 0L, if (fadeOut) d else 0L, clip.effectiveUs)
            }
            val afx = ArrayList<AudioProcessor>()
            if (clip.speed != 1f) {
                afx += SonicAudioProcessor().apply { setSpeed(clip.speed); setPitch(1f) }
            }
            if (duckLocal[idx].isNotEmpty()) afx += DuckProcessor(duckLocal[idx], duckLevel, clip.volume)
            else if (clip.volume != 1f) afx += volumeProcessor(clip.volume)
            EditedMediaItem.Builder(mediaItem)
                .setEffects(Effects(afx, vfx))
                .build()
        }
        val seqBuilder = EditedMediaItemSequence.Builder()
        items.forEach { seqBuilder.addItem(it) }
        // এই প্রিসেটের আউট্রো থাকলে ভিডিওর শেষে জোড়া লাগে; না থাকলে কিছুই যোগ হয় না
        if (outroUri != null) {
            val ofx = ArrayList<Effect>()
            ofx += BlurFitEffect(w, h, blur, dim, Crop())
            if (transitionUs > 0 && outroDurUs > 0) ofx += FadeFx(minOf(transitionUs, outroDurUs / 3), 0L, outroDurUs)
            seqBuilder.addItem(
                EditedMediaItem.Builder(MediaItem.fromUri(outroUri)).setEffects(Effects(emptyList(), ofx)).build(),
            )
        }
        val mainSeq = seqBuilder.build()

        val mainEndUs = clips.sumOf { it.effectiveUs }
        val overlay = HeadingOverlay(ctx, w, h, segs, preset, if (outroUri != null) mainEndUs else Long.MAX_VALUE)
        val cutItems = overlayItems.filter { it.startUs < mainEndUs }.map { if (it.endUs > mainEndUs) it.copy(lenUs = mainEndUs - it.startUs) else it }
        val layer = if (cutItems.isNotEmpty()) OverlayLayer(ctx, w, h, cutItems, (preset.top + preset.offY - 0.04f).coerceIn(0.25f, 0.92f)) else null
        overlayLayer = layer
        val overlays = ImmutableList.builder<TextureOverlay>().apply {
            if (layer != null) add(layer)
            add(overlay)
            if (lower.isNotEmpty()) add(LowerThirdOverlay(ctx, w, h, lower))
        }.build()
        val seqs = ArrayList<EditedMediaItemSequence>()
        seqs += mainSeq
        if (voiceFile != null && voiceFile.exists()) {
            val vItem = EditedMediaItem.Builder(MediaItem.fromUri(android.net.Uri.fromFile(voiceFile)))
                .setRemoveVideo(true)
                .setDurationUs(clips.sumOf { it.effectiveUs })
                .build()
            seqs += EditedMediaItemSequence.Builder().addItem(vItem).build()
        }
        val compBuilder = if (seqs.size > 1) Composition.Builder(ImmutableList.copyOf(seqs)) else Composition.Builder(mainSeq)
        val composition = compBuilder
            .experimentalSetForceAudioTrack(true)
            .setEffects(
                Effects(
                    emptyList(),
                    listOf<Effect>(OverlayEffect(overlays)),
                ),
            )
            .build()

        val encoder = DefaultEncoderFactory.Builder(ctx)
            .setRequestedVideoEncoderSettings(
                VideoEncoderSettings.Builder().setBitrate((w.toLong() * h * 6.5).toLong().coerceIn(1_500_000L, 20_000_000L).toInt()).build(),
            )
            .setEnableFallback(true)
            .build()

        val t = Transformer.Builder(ctx)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .setEncoderFactory(encoder)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    polling = false
                    overlayLayer?.closeRetrievers()
                    onDone()
                }

                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException,
                ) {
                    polling = false
                    overlayLayer?.closeRetrievers()
                    onError(exportException)
                }
            })
            .build()
        transformer = t
        t.start(composition, outFile.absolutePath)

        polling = true
        val holder = ProgressHolder()
        handler.post(object : Runnable {
            override fun run() {
                if (!polling) return
                val state = t.getProgress(holder)
                if (state == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress / 100f)
                handler.postDelayed(this, 400)
            }
        })
    }

    fun cancel() {
        polling = false
        transformer?.cancel()
        overlayLayer?.closeRetrievers()
    }
}
