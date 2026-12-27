package app.somna.tracking

import app.somna.data.ScreenSpan
import app.somna.tracking.UsageKind.ALARM_PAUSED
import app.somna.tracking.UsageKind.ALARM_RESUMED
import app.somna.tracking.UsageKind.GAP
import app.somna.tracking.UsageKind.OFF
import app.somna.tracking.UsageKind.ON
import app.somna.tracking.UsageKind.OTHER_RESUMED
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlarmTimelineTest {
    private fun log(vararg events: Pair<Long, UsageKind>, now: Long = 100_000L, savedThrough: Long = 0) =
        alarmTimeline(events.map { Observation(it.first, it.second) }, now, savedThrough)

    @Test fun onlyKnownClocksAndAlarmHandlersAreRecognized() {
        val packages = clockPackages(setOf("test.alarm", "android", "com.android.systemui", "app.somna"), "app.somna")
        assertTrue(packages.containsAll(listOf(
            "com.android.deskclock", "com.google.android.deskclock", "com.sec.android.app.clockpackage",
            "com.hihonor.deskclock", "com.huawei.deskclock", "com.coloros.alarmclock",
            "droom.sleepIfUCan", "com.urbandroid.sleep", "test.alarm",
        )))
        assertFalse("android" in packages || "app.somna" in packages || "com.android.systemui" in packages)
        assertFalse("com.android.deskclock.unrelated" in packages)
    }

    @Test fun repeatedRingsKeepTheWholePauseEvenWithSkewOnBothEdges() {
        val record = log(
            1L to OFF, 10_000L to ON, 12_000L to ALARM_RESUMED,
            17_000L to ALARM_PAUSED, 19_000L to OFF,
            23_000L to ALARM_RESUMED, 24_000L to ON, 32_000L to OFF,
            36_000L to ALARM_PAUSED, 40_000L to ON, 40_100L to OTHER_RESUMED,
        )
        assertEquals(listOf(ScreenSpan(1, 40_000, false)), record.timeline.spans)
        assertEquals(Transition(40_000, true), record.timeline.open)
    }

    @Test fun openingAndClosingTheClockDuringUsePreservesBothSides() {
        val record = log(
            5L to ON, 6L to OTHER_RESUMED, 20_000L to ALARM_RESUMED,
            38_000L to ALARM_PAUSED, 50_000L to OFF,
        )
        assertEquals(listOf(
            ScreenSpan(5, 20_000, true), ScreenSpan(20_000, 38_000, false),
            ScreenSpan(38_000, 50_000, true),
        ), record.timeline.spans)
    }

    @Test fun anotherAppImmediatelyEndsTheExclusionEvenWithoutClockPause() {
        val record = log(
            10L to OFF, 10_000L to ON, 10_080L to ALARM_RESUMED,
            10_200L to OTHER_RESUMED, 10_350L to ALARM_PAUSED, 14_000L to OFF,
        )
        assertEquals(listOf(ScreenSpan(10, 10_200, false), ScreenSpan(10_200, 14_000, true)),
            record.timeline.spans)
    }

    @Test fun positiveEvidenceOfAnotherAppOverridesSkewAndSimultaneousAlarm() {
        val record = log(
            1L to OFF, 10_000L to ON, 10_040L to OTHER_RESUMED, 10_050L to ALARM_RESUMED,
            25_000L to ALARM_RESUMED, 25_000L to OTHER_RESUMED, 28_000L to OFF,
        )
        assertEquals(listOf(
            ScreenSpan(1, 10_000, false), ScreenSpan(10_000, 10_050, true),
            ScreenSpan(10_050, 25_000, false), ScreenSpan(25_000, 28_000, true),
        ), record.timeline.spans)
    }

    @Test fun twoSecondGraceDoesNotHideEarlierUseOrAnOrdinaryShortScreenCheck() {
        val record = log(
            10L to OFF, 10_000L to ON, 10_100L to OFF, 20_000L to ON, 22_001L to ALARM_RESUMED,
        )
        assertEquals(listOf(
            ScreenSpan(10, 10_000, false), ScreenSpan(10_000, 10_100, true),
            ScreenSpan(10_100, 20_000, false), ScreenSpan(20_000, 22_001, true),
        ), record.timeline.spans)
    }

    @Test fun alarmAndActivityEvidenceNeverBridgeAGapOrStartAnUnknownScreen() {
        val record = log(
            1L to OTHER_RESUMED, 10L to ALARM_RESUMED, 20L to ALARM_PAUSED,
            100L to OFF, 200L to ON, 250L to ALARM_RESUMED, 500L to GAP,
            600L to ALARM_PAUSED, 601L to OTHER_RESUMED,
        )
        assertTrue(record.timeline.spans.isEmpty())
        assertNull(record.timeline.open)
        assertNull(record.replayFrom)
    }

    @Test fun pendingScreenOnAndAlarmPauseStayUncommittedAtLiveEdge() {
        val start = log(1L to OFF, 10_000L to ON, now = 10_450)
        assertEquals(Transition(1L, false), start.timeline.open)
        assertTrue(start.timeline.spans.isEmpty())
        val end = log(1L to OFF, 10_000L to ON, 10_550L to ALARM_RESUMED,
            20_000L to ALARM_PAUSED, now = 20_001)
        assertEquals(start, end)
        val confirmed = log(1L to OFF, 10_000L to ON, 10_550L to ALARM_RESUMED,
            20_000L to ALARM_PAUSED, now = 22_001)
        assertEquals(listOf(ScreenSpan(1L, 20_000L, false)), confirmed.timeline.spans)
    }

    @Test fun virtualOpeningReplaysFromPhysicalEvidenceWithoutDuplicatingThePast() {
        val events = listOf(
            Observation(50, ON), Observation(65, OTHER_RESUMED),
            Observation(10_000, ALARM_RESUMED), Observation(20_000, OTHER_RESUMED),
            Observation(21_000, OFF),
        )
        val before = alarmTimeline(events.take(3), 15_000)
        assertEquals(Transition(10_000L, false), before.timeline.open)
        assertEquals(50L, before.replayFrom)
        val after = alarmTimeline(events.filter { it.time >= before.replayFrom!! }, 30_000,
            sealedThrough = before.timeline.spans.last().end)
        assertEquals(alarmTimeline(events, 30_000).timeline.spans, before.timeline.spans + after.timeline.spans)
        assertEquals(21_000L, after.replayFrom)
    }

    @Test fun alarmThatPrecedesScreenOnIsReplayedWhileScreenStaysOn() {
        val record = log(1L to OFF, 10_000L to ALARM_RESUMED, 12_000L to ON, 20_000L to OTHER_RESUMED)
        assertEquals(10_000L, record.replayFrom)
        val replay = log(10_000L to ALARM_RESUMED, 12_000L to ON, 20_000L to OTHER_RESUMED,
            30_000L to OFF, savedThrough = 20_000)
        assertEquals(listOf(ScreenSpan(20_000, 30_000, true)), replay.timeline.spans)
    }

    @Test fun newlyDetectedAlarmNeverOverlapsAlreadyRecordedScreenHistory() {
        val result = log(
            1L to OFF, 1_000L to ON, 1_010L to ALARM_RESUMED, 10_000L to OTHER_RESUMED,
            15_000L to OFF, savedThrough = 5_000,
        )
        assertEquals(listOf(ScreenSpan(10_000L, 15_000L, true)), result.timeline.spans)
    }
}
