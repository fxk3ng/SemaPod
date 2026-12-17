/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("MagicNumber") // colour space matrices and the sRGB, CIE and WCAG formulas

package app.semapod.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin

/** A colour family: hue in degrees and chroma of Oklab (Ottosson 2020). 0 chroma is grey, sRGB ends near 0.3. */
data class Hue(val degrees: Double, val chroma: Double) {
    /**
     * This family at [tone] (CIE L*, 0 black … 100 white, as in Material 3's tonal palettes). The tone is exact and
     * the chroma gives way where sRGB has no such colour. WCAG contrast depends on luminance alone, so two tones'
     * contrast is the same for every hue: 50 apart is at least 4.5:1, 40 apart at least 3:1.
     */
    fun tone(tone: Int): Color = when {
        tone <= 0 -> Color.Black
        tone >= 100 -> Color.White
        else -> within(luminance(tone.toDouble())).color()
    }

    /** Linear sRGB of luminance [y] with as much of the chroma as there is. */
    private fun within(y: Double): DoubleArray = rgb(y, chroma) ?: run {
        var lo = 0.0
        var hi = chroma
        repeat(STEPS) {
            val mid = (lo + hi) / 2
            if (rgb(y, mid) != null) lo = mid else hi = mid
        }
        rgb(y, lo) ?: doubleArrayOf(y, y, y)
    }

    /**
     * The family as one colour at its strongest: yellow is light, blue is dark. Storing this keeps the chroma that
     * a fixed lightness would lose.
     */
    fun vivid(): Color = TONES.map { tone(it) }.maxBy { of(it).chroma }

    /** Linear sRGB of luminance [y] and [chroma], or null outside sRGB. */
    private fun rgb(y: Double, chroma: Double): DoubleArray? {
        val a = chroma * cos(degrees * PI / HALF_TURN)
        val b = chroma * sin(degrees * PI / HALF_TURN)
        var lo = 0.0
        var hi = 1.0
        repeat(STEPS) {
            val mid = (lo + hi) / 2
            if (luminance(linear(mid, a, b)) < y) lo = mid else hi = mid
        }
        return linear((lo + hi) / 2, a, b).takeIf { c -> c.all { it in -GAMUT_SLACK..1 + GAMUT_SLACK } }
    }

    companion object {
        private val TONES = 40..90 step 5
        private const val STEPS = 24
        private const val HALF_TURN = 180.0
        private const val TURN = 360.0
        private const val GAMUT_SLACK = 5e-4

        /** The family of any colour; its lightness is dropped. */
        fun of(color: Color): Hue {
            val (r, g, b) = listOf(color.red, color.green, color.blue).map { decode(it.toDouble()) }
            val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
            val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
            val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
            val x = 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s
            val z = 0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s
            return Hue((atan2(z, x) * HALF_TURN / PI + TURN) % TURN, hypot(x, z))
        }

        /** WCAG 2.2 contrast ratio, 1…21. */
        fun contrast(a: Color, b: Color): Double {
            val (x, y) = listOf(a, b).map { c ->
                luminance(
                    doubleArrayOf(decode(c.red.toDouble()), decode(c.green.toDouble()), decode(c.blue.toDouble())),
                )
            }
            return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05)
        }

        /** CIE L* → relative luminance Y. */
        private fun luminance(tone: Double): Double = if (tone > 8) ((tone + 16) / 116).pow(3) else tone / 903.3

        private fun luminance(rgb: DoubleArray): Double = 0.2126 * rgb[0] + 0.7152 * rgb[1] + 0.0722 * rgb[2]

        private fun linear(lightness: Double, a: Double, b: Double): DoubleArray {
            val l = (lightness + 0.3963377774 * a + 0.2158037573 * b).pow(3)
            val m = (lightness - 0.1055613458 * a - 0.0638541728 * b).pow(3)
            val s = (lightness - 0.0894841775 * a - 1.2914855480 * b).pow(3)
            return doubleArrayOf(
                4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
                -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
                -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s,
            )
        }

        private fun DoubleArray.color(): Color {
            val (r, g, b) = map { encode(it.coerceIn(0.0, 1.0)).toFloat() }
            return Color(r, g, b)
        }

        private fun decode(v: Double) = if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)

        private fun encode(v: Double) = if (v <= 0.0031308) v * 12.92 else 1.055 * v.pow(1 / 2.4) - 0.055
    }
}

/** "#0B6E99". */
internal fun Color.hex(): String = "#%06X".format(toArgb() and RGB)

/** "#0B6E99" or "0b6e99"; null for anything else. */
internal fun parseHex(text: String): Color? = text.trim().removePrefix("#")
    .takeIf { it.length == HEX_DIGITS }?.toIntOrNull(HEX)?.let { Color(it or OPAQUE) }

private const val RGB = 0xFFFFFF
private const val OPAQUE = 0xFF shl 24
private const val HEX = 16
private const val HEX_DIGITS = 6
