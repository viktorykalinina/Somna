package app.somna.watch

import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchIntervalsTest {
    @Test
    fun joinsSleepStagesButExcludesAwakeOutOfBedUnknownAndGaps() {
        val stages = listOf(
            Stage(0, 5, SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED),
            Stage(5, 10, SleepSessionRecord.STAGE_TYPE_LIGHT),
            Stage(10, 20, SleepSessionRecord.STAGE_TYPE_DEEP),
            Stage(20, 30, SleepSessionRecord.STAGE_TYPE_REM),
            Stage(30, 35, SleepSessionRecord.STAGE_TYPE_AWAKE),
            Stage(35, 40, SleepSessionRecord.STAGE_TYPE_SLEEPING),
            Stage(40, 45, SleepSessionRecord.STAGE_TYPE_OUT_OF_BED),
            Stage(45, 50, SleepSessionRecord.STAGE_TYPE_UNKNOWN),
            Stage(55, 80, SleepSessionRecord.STAGE_TYPE_LIGHT),
        )
        assertEquals(
            listOf(WatchSpan(5, 30), WatchSpan(35, 40), WatchSpan(55, 60)),
            sleepSpans(1, 60, stages.reversed()),
        )
    }

    @Test
    fun missingStagesAndKnownAwakeHaveDifferentMeaning() {
        assertEquals(listOf(WatchSpan(1, 20)), sleepSpans(1, 20, emptyList()))
        assertTrue(sleepSpans(1, 20, listOf(Stage(1, 20, SleepSessionRecord.STAGE_TYPE_AWAKE))).isEmpty())
        assertTrue(sleepSpans(1, 1, emptyList()).isEmpty())
    }

    @Test
    fun phoneAndManualInputsAreExcluded() {
        val automatic = Metadata.RECORDING_METHOD_AUTOMATICALLY_RECORDED
        assertNull(origin(Device.TYPE_WATCH, Metadata.RECORDING_METHOD_MANUAL_ENTRY))
        assertNull(origin(Device.TYPE_PHONE, automatic))
        assertEquals(Origin.WATCH, origin(Device.TYPE_WATCH, automatic))
        assertEquals(Origin.BAND, origin(Device.TYPE_FITNESS_BAND, automatic))
        assertEquals(Origin.UNKNOWN, origin(null, automatic))
    }

    @Test
    fun stableIdSurvivesCorrectionAndIsScopedToSource() {
        val id = sessionId("source", "night", "first", 1)
        assertEquals(16, id.length)
        assertEquals(id, sessionId("source", "night", "second", 2))
        assertNotEquals(id, sessionId("other", "night", "first", 1))
        assertEquals(sessionId("source", null, "first", 1), sessionId("source", "", "first", 2))
    }

    private fun night(id: String, from: Long, to: Long, source: Origin, modified: Long) =
        Sample(WatchSession(from, to, listOf(WatchSpan(from, to)), source.label, id), source, modified)

    @Test
    fun watchWinsOverAnOverlappingBandOrUnknownDeviceButKeepsSeparateNaps() {
        val clock = night("a", 2, 20, Origin.WATCH, 1)
        val band = night("b", 1, 21, Origin.BAND, 2)
        val unspecified = night("c", 5, 10, Origin.UNKNOWN, 3)
        val nap = night("d", 20, 30, Origin.UNKNOWN, 4)
        assertEquals(listOf(clock.value, nap.value), selectSessions(listOf(unspecified, nap, band, clock)))
    }

    @Test
    fun onlyLatestVersionOfAnEditedNightIsShown() {
        val old = night("a", 1, 10, Origin.WATCH, 1)
        val recent = night("a", 10, 20, Origin.WATCH, 2)
        assertEquals(listOf(recent.value), selectSessions(listOf(old, recent)))
    }

    @Test
    fun onlyPositiveNonoverlappingIntervalsFromWearablesAreShown() {
        fun steps(from: Long, to: Long, count: Long, source: Origin) =
            Sample(WatchSteps(from, to, count, source.label), source, 1)
        val watch = steps(10, 20, 15, Origin.WATCH)
        val band = steps(20, 30, 2, Origin.BAND)
        assertEquals(listOf(watch.value, band.value), selectSteps(listOf(
            steps(1, 10, 10, Origin.UNKNOWN),
            steps(5, 16, 5, Origin.BAND),
            steps(30, 35, 0, Origin.WATCH),
            band, watch, watch,
        )))
    }
}
