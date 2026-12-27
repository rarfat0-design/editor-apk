package com.newseditor.app

import android.graphics.ColorMatrix
import androidx.media3.common.Effect
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Brightness
import androidx.media3.effect.Contrast
import androidx.media3.effect.RgbMatrix
import kotlin.math.abs

val FILTER_NAMES = listOf("মূল", "সাদা-কালো", "সেপিয়া", "উষ্ণ", "শীতল", "ভিভিড", "ভিন্টেজ")

/** ক্লিপ-ভিত্তিক রং সমন্বয়: ব্রাইটনেস/কনট্রাস্ট (-1..1), স্যাচুরেশন (0..2), তৈরি ফিল্টার */
data class Adjust(
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 1f,
    val filter: Int = 0,
) {
    val isDefault: Boolean
        get() = abs(brightness) < 0.005f && abs(contrast) < 0.005f && abs(saturation - 1f) < 0.005f && filter == 0

    private fun satMatrix(s: Float): Array<FloatArray> {
        val lr = 0.2126f; val lg = 0.7152f; val lb = 0.0722f
        return arrayOf(
            floatArrayOf(lr * (1 - s) + s, lg * (1 - s), lb * (1 - s)),
            floatArrayOf(lr * (1 - s), lg * (1 - s) + s, lb * (1 - s)),
            floatArrayOf(lr * (1 - s), lg * (1 - s), lb * (1 - s) + s),
        )
    }

    private fun mul(a: Array<FloatArray>, b: Array<FloatArray>): Array<FloatArray> =
        Array(3) { i -> FloatArray(3) { j -> a[i][0] * b[0][j] + a[i][1] * b[1][j] + a[i][2] * b[2][j] } }

    private fun diag(r: Float, g: Float, b: Float) = arrayOf(
        floatArrayOf(r, 0f, 0f), floatArrayOf(0f, g, 0f), floatArrayOf(0f, 0f, b),
    )

    private val sepia = arrayOf(
        floatArrayOf(0.393f, 0.769f, 0.189f),
        floatArrayOf(0.349f, 0.686f, 0.168f),
        floatArrayOf(0.272f, 0.534f, 0.131f),
    )

    private fun filterMatrix(): Array<FloatArray> = when (filter) {
        1 -> satMatrix(0f)
        2 -> sepia
        3 -> diag(1.10f, 1.0f, 0.88f)
        4 -> diag(0.88f, 1.0f, 1.12f)
        5 -> satMatrix(1.45f)
        6 -> {
            val half = Array(3) { i -> FloatArray(3) { j -> 0.5f * sepia[i][j] + if (i == j) 0.5f else 0f } }
            mul(diag(1.0f, 0.95f, 0.85f), half)
        }
        else -> diag(1f, 1f, 1f)
    }

    /** স্যাচুরেশন, তারপর ফিল্টার — ৩×৩ রং ম্যাট্রিক্স (সারি অনুযায়ী) */
    fun color3(): Array<FloatArray> = mul(filterMatrix(), satMatrix(saturation))

    /** প্রিভিউ ও প্লে-র জন্য */
    fun toColorMatrix(): ColorMatrix {
        val c = color3()
        val k = 1f + contrast
        val off = (0.5f * (1f - k) + brightness) * 255f
        return ColorMatrix(
            floatArrayOf(
                c[0][0] * k, c[0][1] * k, c[0][2] * k, 0f, off,
                c[1][0] * k, c[1][1] * k, c[1][2] * k, 0f, off,
                c[2][0] * k, c[2][1] * k, c[2][2] * k, 0f, off,
                0f, 0f, 0f, 1f, 0f,
            ),
        )
    }

    /** এক্সপোর্টের জন্য Media3 ইফেক্ট */
    @UnstableApi
    fun toEffects(): List<Effect> {
        val out = ArrayList<Effect>()
        if (abs(saturation - 1f) >= 0.005f || filter != 0) {
            val c = color3()
            val m = FloatArray(16)
            for (i in 0..2) for (j in 0..2) m[j * 4 + i] = c[i][j] // কলাম-মেজর
            m[15] = 1f
            out += ColorMatrixFx(m)
        }
        if (abs(contrast) >= 0.005f) out += Contrast(contrast.coerceIn(-1f, 1f))
        if (abs(brightness) >= 0.005f) out += Brightness(brightness.coerceIn(-1f, 1f))
        return out
    }
}

@UnstableApi
private class ColorMatrixFx(private val m: FloatArray) : RgbMatrix {
    override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray = m
}
