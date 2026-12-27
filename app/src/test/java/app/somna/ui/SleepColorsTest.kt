package app.somna.ui

import app.somna.data.SleepRating.*
import org.junit.Assert.*
import org.junit.Test

class SleepColorsTest {
    @Test fun extremesShareRedAndCloseDaysShareYellowInAllPalettes() {
        for (palette in listOf(SleepColors.chart(false), SleepColors.chart(true),
                SleepColors.text(false), SleepColors.text(true), SleepColors.night)) {
            fun channels(value: Long) = listOf(16, 8, 0).map { (value shr it).toInt() and 255 }
            assertEquals(palette[LOW], palette[HIGH])
            assertEquals(palette[NEAR_LOW], palette[NEAR_HIGH])
            val (r, g, b) = channels(palette[RECOMMENDED])
            assertTrue(g > r && g > b)
            val (red, green, blue) = channels(palette[HIGH])
            assertTrue(red > green && red > blue)
            val (warmRed, warmGreen, warmBlue) = channels(palette[NEAR_HIGH])
            assertTrue(warmRed >= warmGreen && warmGreen > warmBlue && warmGreen >= warmRed * .60)
        }
    }
}
