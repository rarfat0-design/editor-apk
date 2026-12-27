package com.newseditor.app

import android.content.Context
import android.graphics.Matrix
import android.net.Uri
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.MatrixTransformation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import kotlin.coroutines.resume

val IMAGE_ANIM_NAMES = listOf("ধীরে জুম-ইন", "ধীরে জুম-আউট", "বামে সরা", "ডানে সরা", "মিশ্র")

/** ছবিগুলোকে নিউজ স্টাইলের ধীর জুম/পাশে-সরা অ্যানিমেশনসহ একটা ১০৮০p ভিডিও ক্লিপে বদলায়। মেইন থ্রেডে চালাতে হবে। */
@UnstableApi
object ImageClipMaker {
    suspend fun make(
        ctx: Context,
        uris: List<Uri>,
        secPer: Float,
        anim: Int,
        blur: Float,
        dim: Float,
        out: File,
    ): Boolean = suspendCancellableCoroutine { cont ->
        if (uris.isEmpty()) {
            cont.resume(false)
            return@suspendCancellableCoroutine
        }
        out.parentFile?.mkdirs()
        out.delete()
        val durUs = (secPer * 1_000_000f).toLong().coerceAtLeast(1_000_000L)
        val items = uris.mapIndexed { i, u ->
            val mode = if (anim in 0..3) anim else i % 4
            EditedMediaItem.Builder(
                MediaItem.Builder().setUri(u).setImageDurationMs(durUs / 1000).build(),
            )
                .setDurationUs(durUs)
                .setFrameRate(30)
                .setEffects(
                    Effects(
                        emptyList(),
                        listOf<Effect>(BlurFitEffect(1920, 1080, blur, dim, Crop()), kenBurns(mode, durUs)),
                    ),
                )
                .build()
        }
        val seqBuilder = EditedMediaItemSequence.Builder()
        items.forEach { seqBuilder.addItem(it) }
        val t = Transformer.Builder(ctx)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    if (cont.isActive) cont.resume(true)
                }

                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    if (cont.isActive) cont.resume(false)
                }
            })
            .build()
        cont.invokeOnCancellation { t.cancel() }
        t.start(Composition.Builder(seqBuilder.build()).build(), out.absolutePath)
    }

    private fun kenBurns(mode: Int, durUs: Long): Effect = MatrixTransformation { tUs ->
        val p = ((tUs % durUs).toFloat() / durUs).coerceIn(0f, 1f)
        val e = p * p * (3f - 2f * p)
        val m = Matrix()
        when (mode) {
            0 -> { val s = 1f + 0.14f * e; m.postScale(s, s) }
            1 -> { val s = 1.14f - 0.14f * e; m.postScale(s, s) }
            2 -> { m.postScale(1.12f, 1.12f); m.postTranslate(0.06f - 0.12f * e, 0f) }
            else -> { m.postScale(1.12f, 1.12f); m.postTranslate(-0.06f + 0.12f * e, 0f) }
        }
        m
    }
}
