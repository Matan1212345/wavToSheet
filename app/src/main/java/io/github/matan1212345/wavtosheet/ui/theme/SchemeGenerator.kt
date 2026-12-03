package io.github.matan1212345.wavtosheet.ui.theme

import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * A full Material color scheme from one seed color (DESIGN-PHILOSOPHY §2.2), in CIELAB, where
 * L* is Material's tone. Pure Kotlin on ARGB ints, so it's unit-tested on the JVM.
 */
object SchemeGenerator {

    class Scheme(
        val primary: Int, val onPrimary: Int, val primaryContainer: Int, val onPrimaryContainer: Int,
        val inversePrimary: Int,
        val secondary: Int, val onSecondary: Int, val secondaryContainer: Int, val onSecondaryContainer: Int,
        val tertiary: Int, val onTertiary: Int, val tertiaryContainer: Int, val onTertiaryContainer: Int,
        val error: Int, val onError: Int, val errorContainer: Int, val onErrorContainer: Int,
        val background: Int, val onBackground: Int, val surface: Int, val onSurface: Int,
        val surfaceVariant: Int, val onSurfaceVariant: Int,
        val surfaceContainerLowest: Int, val surfaceContainerLow: Int, val surfaceContainer: Int,
        val surfaceContainerHigh: Int, val surfaceContainerHighest: Int,
        val surfaceDim: Int, val surfaceBright: Int,
        val inverseSurface: Int, val inverseOnSurface: Int,
        val outline: Int, val outlineVariant: Int,
    )

    /** One hue and chroma, read at any tone. */
    class Palette(val hue: Double, val chroma: Double) {
        fun tone(t: Int): Int = fromLch(t.toDouble(), chroma, hue)
    }

    fun scheme(seed: Int, dark: Boolean, pureBlack: Boolean = false): Scheme {
        val (_, c, h) = toLch(seed)
        val calm = min(1.0, c / 16.0)
        val primary = Palette(h, c.coerceIn(32.0, 56.0) * calm)
        val secondary = Palette(h, 18.0 * calm)
        val tertiary = Palette((h + 60.0) % 360.0, 28.0 * calm)
        val neutral = Palette(h, 5.0 * calm)
        val neutralVariant = Palette(h, 10.0 * calm)
        val error = Palette(33.0, 62.0)
        fun role(p: Palette, light: Int, darkTone: Int) = p.tone(if (dark) darkTone else light)
        val black = 0xFF000000.toInt()
        return Scheme(
            primary = role(primary, 40, 80), onPrimary = role(primary, 100, 20),
            primaryContainer = role(primary, 90, 30), onPrimaryContainer = role(primary, 10, 90),
            inversePrimary = role(primary, 80, 40),
            secondary = role(secondary, 40, 80), onSecondary = role(secondary, 100, 20),
            secondaryContainer = role(secondary, 90, 30), onSecondaryContainer = role(secondary, 10, 90),
            tertiary = role(tertiary, 40, 80), onTertiary = role(tertiary, 100, 20),
            tertiaryContainer = role(tertiary, 90, 30), onTertiaryContainer = role(tertiary, 10, 90),
            error = role(error, 40, 80), onError = role(error, 100, 20),
            errorContainer = role(error, 90, 30), onErrorContainer = role(error, 10, 90),
            background = if (dark && pureBlack) black else role(neutral, 98, 6),
            onBackground = role(neutral, 10, 90),
            surface = if (dark && pureBlack) black else role(neutral, 98, 6),
            onSurface = role(neutral, 10, 90),
            surfaceVariant = role(neutralVariant, 90, 30), onSurfaceVariant = role(neutralVariant, 30, 80),
            surfaceContainerLowest = if (dark && pureBlack) black else role(neutral, 100, 4),
            surfaceContainerLow = if (dark && pureBlack) 0xFF0A0A0C.toInt() else role(neutral, 96, 10),
            surfaceContainer = if (dark && pureBlack) 0xFF111114.toInt() else role(neutral, 94, 12),
            surfaceContainerHigh = if (dark && pureBlack) 0xFF18181B.toInt() else role(neutral, 92, 17),
            surfaceContainerHighest = if (dark && pureBlack) 0xFF1F1F23.toInt() else role(neutral, 90, 22),
            surfaceDim = if (dark && pureBlack) black else role(neutral, 87, 6),
            surfaceBright = role(neutral, 98, 24),
            inverseSurface = role(neutral, 20, 90), inverseOnSurface = role(neutral, 95, 20),
            outline = role(neutralVariant, 50, 60), outlineVariant = role(neutralVariant, 80, 30),
        )
    }

    /** A pleasant seed for a title: a stable hue from its hash, at a medium tone and chroma. */
    fun seedFor(text: String): Int {
        var hash = 0
        for (ch in text.lowercase()) hash = hash * 31 + ch.code
        val hue = ((hash % 360) + 360) % 360
        return fromLch(55.0, 48.0, hue.toDouble())
    }

    /** Black or white, whichever reads better on [background]. */
    fun onColor(background: Int): Int =
        if (relativeLuminance(background) > 0.18) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()

    fun contrast(a: Int, b: Int): Double {
        val la = relativeLuminance(a)
        val lb = relativeLuminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    fun relativeLuminance(argb: Int): Double {
        val r = linear(((argb shr 16) and 0xFF) / 255.0)
        val g = linear(((argb shr 8) and 0xFF) / 255.0)
        val b = linear((argb and 0xFF) / 255.0)
        return 0.2126729 * r + 0.7151522 * g + 0.0721750 * b
    }

    /** L*, chroma and hue (degrees) of an sRGB color. */
    fun toLch(argb: Int): Triple<Double, Double, Double> {
        val r = linear(((argb shr 16) and 0xFF) / 255.0)
        val g = linear(((argb shr 8) and 0xFF) / 255.0)
        val b = linear((argb and 0xFF) / 255.0)
        val x = (0.4124564 * r + 0.3575761 * g + 0.1804375 * b) / XN
        val y = 0.2126729 * r + 0.7151522 * g + 0.0721750 * b
        val z = (0.0193339 * r + 0.1191920 * g + 0.9503041 * b) / ZN
        val fx = f(x)
        val fy = f(y)
        val fz = f(z)
        val l = 116 * fy - 16
        val a = 500 * (fx - fy)
        val bb = 200 * (fy - fz)
        val hue = (Math.toDegrees(atan2(bb, a)) + 360.0) % 360.0
        return Triple(l, hypot(a, bb), hue)
    }

    /** The sRGB color at tone [l] and [hue], with as much of [chroma] as fits in the gamut. */
    fun fromLch(l: Double, chroma: Double, hue: Double): Int {
        if (l <= 0.0) return 0xFF000000.toInt()
        if (l >= 100.0) return 0xFFFFFFFF.toInt()
        toRgb(l, chroma, hue)?.let { return pack(it) }
        // Greys (chroma 0) are always inside the gamut.
        var best = toRgb(l, 0.0, hue) ?: doubleArrayOf(0.5, 0.5, 0.5)
        var lo = 0.0
        var hi = chroma
        repeat(24) {
            val mid = (lo + hi) / 2
            val rgb = toRgb(l, mid, hue)
            if (rgb != null) { best = rgb; lo = mid } else hi = mid
        }
        return pack(best)
    }

    private const val XN = 0.95047
    private const val ZN = 1.08883
    private const val EPS = 216.0 / 24389.0
    private const val KAPPA = 24389.0 / 27.0

    private fun f(t: Double) = if (t > EPS) cbrt(t) else (KAPPA * t + 16) / 116

    private fun fInv(t: Double): Double {
        val t3 = t * t * t
        return if (t3 > EPS) t3 else (116 * t - 16) / KAPPA
    }

    private fun linear(c: Double) = if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)

    private fun gamma(c: Double) = if (c <= 0.0031308) 12.92 * c else 1.055 * c.pow(1 / 2.4) - 0.055

    /** Linear-light → sRGB channels in 0..1, or null when outside the gamut. */
    private fun toRgb(l: Double, chroma: Double, hue: Double): DoubleArray? {
        val rad = Math.toRadians(hue)
        val a = chroma * cos(rad)
        val b = chroma * sin(rad)
        val fy = (l + 16) / 116
        val fx = fy + a / 500
        val fz = fy - b / 200
        val x = XN * fInv(fx)
        val y = if (l > KAPPA * EPS) fy * fy * fy else l / KAPPA
        val z = ZN * fInv(fz)
        val r = 3.2404542 * x - 1.5371385 * y - 0.4985314 * z
        val g = -0.9692660 * x + 1.8760108 * y + 0.0415560 * z
        val bl = 0.0556434 * x - 0.2040259 * y + 1.0572252 * z
        val e = 1e-7
        if (r < -e || g < -e || bl < -e || r > 1 + e || g > 1 + e || bl > 1 + e) return null
        return doubleArrayOf(gamma(r.coerceIn(0.0, 1.0)), gamma(g.coerceIn(0.0, 1.0)), gamma(bl.coerceIn(0.0, 1.0)))
    }

    private fun pack(rgb: DoubleArray): Int {
        val r = (rgb[0] * 255).roundToInt().coerceIn(0, 255)
        val g = (rgb[1] * 255).roundToInt().coerceIn(0, 255)
        val b = (rgb[2] * 255).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}
