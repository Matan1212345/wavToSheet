package io.github.matan1212345.wavtosheet.data

enum class ThemeMode { SYSTEM, LIGHT, DARK }

data class Settings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val pureBlack: Boolean = false,
    val dynamicColor: Boolean = true,
    val accent: Int = ACCENTS[0],
    val animations: Boolean = true,
    /** 4 threads instead of 2 for separation: quicker, warmer. */
    val fastProcessing: Boolean = false,
    /** Keep the separated instruments after processing, so a song can be analyzed again. */
    val keepStems: Boolean = true,
) {
    companion object {
        /** DESIGN-PHILOSOPHY Appendix A; the first is the default. */
        val ACCENTS = listOf(
            0xFF6750A4, 0xFF0061A4, 0xFF006A6A, 0xFF386A20, 0xFF8B5000, 0xFF9C4146, 0xFFB4236C, 0xFF0038B8,
        ).map { it.toInt() }
    }
}
