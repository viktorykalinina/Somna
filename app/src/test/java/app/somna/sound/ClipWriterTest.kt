package app.somna.sound

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class ClipWriterTest {
    private fun clip(time: Long) = Snippet(time, ShortArray(FRAME_SIZE * 2) { 9 }, 200, SoundHint.BURST)

    @Test fun captureCanProceedDuringStorageAndSessionEndDrainsInOrder() {
        val saved = mutableListOf<Long>()
        val release = CountDownLatch(1)
        val writer = ClipWriter {
            check(release.await(5, TimeUnit.SECONDS))
            check(it.pcm.all { value -> value == 9.toShort() })
            saved.add(it.start)
        }
        val first = clip(1)
        val second = clip(2)
        writer.submit(first)
        release.countDown()
        writer.submit(second)
        writer.drain()
        assertFalse(writer.failed)
        assertEquals(listOf(1L, 2L), saved)
        assertTrue(first.pcm.all { it.toInt() == 0 } && second.pcm.all { it.toInt() == 0 })
    }

    @Test fun storageFailureStopsFurtherWritesAndClearsBuffers() {
        var calls = 0
        val writer = ClipWriter { calls++; throw IOException("full") }
        val first = clip(1)
        val next = clip(2)
        writer.submit(first)
        writer.submit(next)
        writer.drain()
        assertTrue(writer.failed)
        assertEquals(1, calls)
        assertTrue(first.pcm.all { it.toInt() == 0 } && next.pcm.all { it.toInt() == 0 })
    }
}
