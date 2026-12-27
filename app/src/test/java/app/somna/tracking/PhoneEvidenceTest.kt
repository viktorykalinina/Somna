package app.somna.tracking

import app.somna.data.Range
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneEvidenceTest {
    private fun sample(unlocked: Boolean = true, events: PhoneEvidence.() -> Unit) =
        PhoneEvidence(setOf("clock"), setOf("home")).apply {
            screen(true)
            if (unlocked) keyguard(false)
            events()
        }.ranges

    @Test fun videoAndRepeatedReturnsFromLauncherArePassive() {
        assertTrue(sample {
            repeat(10) { i ->
                foreground(i * 60_000L, "player")
                foreground(i * 60_000L + 10_000, "com.android.systemui")
                foreground(i * 60_000L + 30_000, "home")
            }
        }.isEmpty())
    }

    @Test fun fallbackHomeDoesNotHideOtherScreensInTheSamePackage() {
        val evidence = PhoneEvidence(emptySet(), setOf("launcher"), setOf("settings" to "FallbackHome"))
        with(evidence) {
            screen(true)
            keyguard(false)
            foreground(1, "player")
            foreground(35_001, "settings", "FallbackHome")
            foreground(70_001, "player")
            assertTrue(ranges.isEmpty())
            foreground(80_001, "settings", "MainSettings")
            foreground(110_001, "player")
            assertEquals(listOf(Range(1, 110_001)), ranges)
        }
    }

    @Test fun oneSwitchOrARapidBurstIsInsufficient() {
        assertTrue(sample {
            foreground(1, "player")
            foreground(90_001, "other")
            foreground(91_001, "player")
            foreground(92_001, "mail")
        }.isEmpty())
    }

    @Test fun countOnlyObservedNavigationWithoutExtendingToScreenOff() {
        val ranges = sample {
            foreground(1, "one")
            foreground(5_001, "two")
            foreground(60_001, "one")
            foreground(180_001, "three")
            foreground(290_001, "three")
            screen(false)
        }
        assertEquals(listOf(Range(1, 180_001)), ranges)
    }

    @Test fun withoutUnlockRequireFourVisitsAndNinetySeconds() {
        assertTrue(sample(false) {
            foreground(1, "one")
            foreground(35_001, "two")
            foreground(90_001, "one")
        }.isEmpty())
        assertEquals(listOf(Range(1, 90_001)), sample(false) {
            foreground(1, "one")
            foreground(30_001, "two")
            foreground(60_001, "one")
            foreground(90_001, "two")
        })
    }

    @Test fun offLockedAlarmAndRestartBreakTheSequence() {
        assertTrue(sample {
            foreground(1, "one")
            foreground(30_001, "two")
            foreground(40_001, "clock")
            foreground(60_001, "one")
            foreground(90_001, "two")
            keyguard(true)
            foreground(120_001, "one")
            foreground(150_001, "two")
            foreground(180_001, "one")
            keyguard(false)
            foreground(210_001, "two")
            foreground(240_001, "one")
            screen(false)
            foreground(270_001, "two")
            screen(true)
            foreground(300_001, "one")
            foreground(330_001, "two")
            restart()
            foreground(360_001, "one")
            foreground(390_001, "two")
            foreground(420_001, "one")
            foreground(450_001, "two")
        }.isEmpty())
    }

    @Test fun scatteredActivityCannotBridgeTwoDistinctChecks() {
        assertEquals(listOf(Range(1, 60_001), Range(180_002, 240_002)), sample {
            foreground(1, "one")
            foreground(30_001, "two")
            foreground(60_001, "one")
            foreground(180_002, "two")
            foreground(210_002, "one")
            foreground(240_002, "two")
        })
    }
}
