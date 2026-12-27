package app.somna.progressfile

import app.somna.data.Diary
import app.somna.document.TooLarge
import app.somna.network.NetworkUnavailable
import app.somna.sharing.MAX_PROGRESS
import app.somna.sharing.Person
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportTest {
    private val self = UUID.randomUUID().toString()
    private val alice = UUID.randomUUID().toString()
    private val bob = UUID.randomUUID().toString()
    private val days = mapOf("2026-03-02" to 0L, "2026-03-01" to 23_400_000L)
    private fun report(owner: String) = reportBytes(owner, days).inputStream().readReport()!!

    @Test fun fileContainsOnlyFormatAuthorAndConfirmedDailyTotals() {
        val bytes = reportBytes(self, days)
        val keys = Json.parseToJsonElement(bytes.decodeToString()).jsonObject.keys
        assertEquals(setOf("format", "author", "days"), keys)
        assertEquals(days, bytes.inputStream().readReport()!!.days)
        assertEquals(report(self).author, self)
        assertNull(byteArrayOf().inputStream().readReport())
    }

    @Test fun publicationSkipsIdenticalTotalsAndReplacesDeletedDates() {
        var file: Report? = null
        var writes = 0
        fun send(totals: Map<String, Long>, create: Boolean = false) = publish(self, totals, { file }, {
            file = it.inputStream().readReport()
            writes++
        }, creating = create)
        send(days, create = true)
        send(days)
        assertEquals(1, writes)
        assertEquals(days, file!!.days)
        send(emptyMap())
        assertEquals(2, writes)
        assertTrue(file!!.days.isEmpty())
    }

    @Test fun anEmptyFileIsWritableOnlyDuringExplicitCreation() {
        var writes = 0
        assertThrows(IllegalArgumentException::class.java) {
            publish(self, days, { null }, { writes++ })
        }
        assertThrows(IllegalArgumentException::class.java) {
            publish(self, days, { report(self) }, { writes++ }, creating = true)
        }
        assertThrows(IllegalArgumentException::class.java) {
            publish(self, days, { report(alice) }, { writes++ }, creating = true)
        }
        assertEquals(0, writes)
    }

    @Test fun authorMismatchOrConcurrentChangeCannotOverwriteAnExistingFile() {
        var writes = 0
        val foreign = report(alice)
        assertThrows(IllegalArgumentException::class.java) {
            publish(self, days, { foreign }, { writes++ })
        }
        var reads = 0
        assertThrows(ReportChanged::class.java) {
            publish(self, days, { if (++reads == 1) null else foreign }, { writes++ }, creating = true)
        }
        assertEquals(0, writes)
        assertThrows(ReportChanged::class.java) { publish(self, days, { null }, { writes++ }, creating = true) }
        assertEquals(1, writes)
    }

    @Test fun diaryIsRejectedBeforeItsBodyIsRead() {
        val bytes = Diary().encode().encodeToByteArray()
        val stream = bytes.inputStream()
        assertThrows(IllegalArgumentException::class.java) { stream.readReport() }
        assertTrue(stream.available() > bytes.size - 10)
    }

    @Test fun badIdentityDatesValuesUnknownFieldsAndDuplicateKeysAreRejected() {
        val raw = reportBytes(alice, days).decodeToString()
        val invalid = listOf(
            "{}",
            raw.replace(alice, "bad-id"),
            raw.replace("somna-totals-1", "somna-totals-2"),
            raw.replace("2026-03-01", "2026-02-29"),
            raw.replace("23400000", "-1"),
            raw.replace("23400000", "172800001"),
            raw.dropLast(1) + ""","spans":[]}""",
            raw.replace("23400000", """23400000,"2026-03-01":0""")
        )
        invalid.forEach { text ->
            assertThrows(IllegalArgumentException::class.java) { text.byteInputStream().readReport() }
        }
        assertThrows(TooLarge::class.java) {
            (raw + " ".repeat(MAX_PROGRESS)).byteInputStream().readReport()
        }
    }

    @Test fun inputRequirementsRejectOwnDuplicateOrAmbiguousFiles() {
        val links = Links(self, output = "mine").add("a", alice, "Анна")
        assertThrows(IllegalArgumentException::class.java) { links.add("mine", bob, "Борис") }
        assertThrows(IllegalArgumentException::class.java) { links.add("b", self, "Борис") }
        assertThrows(IllegalArgumentException::class.java) { links.add("a", bob, "Борис") }
        assertThrows(IllegalArgumentException::class.java) { links.add("b", alice, "Борис") }
        assertThrows(IllegalArgumentException::class.java) { links.add("b", bob, "АННА") }
        for (name in listOf("", " ", "Я", "А\nБ", "а".repeat(49))) assertFalse(validName(name))
    }

    @Test fun reloadPreservesStableIdsWithoutPersistingOtherPeoplesTotals() {
        val links = Links(self).add("a", alice, "Анна").add("b", bob, "Борис")
        val encoded = Json.encodeToString(links)
        assertFalse("2026-" in encoded)
        val restored = Json.decodeFromString<Links>(encoded)
        assertEquals(links, restored)
        val all = restored.readPeople { if (it == "a") report(alice) else report(bob) }
        assertEquals(listOf("file-$alice", "file-$bob"), all.map { it.id })
        val available = restored.readPeople { if (it == "a") throw SecurityException() else report(bob) }
        assertEquals(all.last(), available.single())
        assertTrue(restored.readPeople { throw IOException() }.isEmpty())
        assertTrue(restored.readPeople { null }.isEmpty())
        assertTrue(restored.readPeople { report(self) }.isEmpty())
        assertTrue(restored.readPeople { if (it == "a") report(bob) else report(alice) }.isEmpty())
        assertThrows(CancellationException::class.java) { restored.readPeople { throw CancellationException() } }
    }

    @Test fun retryTransientInputFailuresWithoutDroppingOtherReadableSources() {
        val links = Links(self).add("a", alice, "Анна").add("b", bob, "Борис")
        var failures = 0
        val valid = links.readPeople({ failures++ }) { if (it == "a") throw IOException() else report(bob) }
        assertEquals("Борис", valid.single().email)
        assertEquals(1, failures)
        links.readPeople({ failures++ }) { if (it == "a") throw SecurityException() else throw TooLarge() }
        assertEquals(1, failures)
        links.readPeople({ failures++ }) { if (it == "a") null else report(bob) }
        assertEquals(2, failures)
        assertThrows(NetworkUnavailable::class.java) { links.readPeople { throw NetworkUnavailable() } }
    }

    @Test fun missingNetworkHidesOnlyRemotePeopleAndRefreshRestoresCurrentTotals() {
        val cloud = Person("file-$alice", "Анна", days)
        val local = Person("file-$bob", "Борис", days)
        val original = ProgressFileState(people = listOf(cloud, local))
        val remoteIds = setOf(cloud.id)
        val offline = original.replacePeople(remoteIds, emptyList())
        assertEquals(listOf(local), offline.people)
        val changed = cloud.copy(totals = emptyMap())
        assertEquals(listOf(local, changed), offline.replacePeople(remoteIds, listOf(changed)).people)
    }
}
