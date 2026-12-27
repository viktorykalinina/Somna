package app.somna.ui

import app.somna.data.SleepRating

// Shared by the Compose UI and the launcher bitmap renderer.
internal class SleepColors private constructor(private val green: Long, private val yellow: Long, private val red: Long) {
    operator fun get(rating: SleepRating) = when (rating) {
        SleepRating.RECOMMENDED -> green
        SleepRating.NEAR_LOW, SleepRating.NEAR_HIGH -> yellow
        SleepRating.LOW, SleepRating.HIGH -> red
    }

    companion object {
        private val lightChart = SleepColors(0xFF217A62, 0xFFE8AF13, 0xFFB94451)
        private val lightText = SleepColors(0xFF217A62, 0xFF886100, 0xFFB94451)
        private val darkColors = SleepColors(0xFF6DDBB7, 0xFFFFDA62, 0xFFFF929B)
        val night = SleepColors(0xFF87F5CA, 0xFFFFE565, 0xFFFFABB0)

        fun chart(dark: Boolean) = if (dark) darkColors else lightChart
        fun text(dark: Boolean) = if (dark) darkColors else lightText
    }
}
