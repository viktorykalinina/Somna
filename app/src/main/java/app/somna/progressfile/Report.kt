package app.somna.progressfile

import app.somna.document.InvalidDocument
import app.somna.document.TooLarge
import app.somna.document.readDocument
import app.somna.network.NetworkUnavailable
import app.somna.sharing.MAX_PROGRESS
import app.somna.sharing.Person
import app.somna.sharing.validateTotals
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private const val FORMAT = "somna-totals-1"
private const val PREFIX = """{"format":"$FORMAT","author":"""

@Serializable
internal data class Report(val format: String, val author: String, val days: Map<String, Long>) {
    fun checkValid() {
        require(format == FORMAT && UUID.fromString(author).toString() == author)
        days.validateTotals()
    }
}

internal fun reportBytes(author: String, days: Map<String, Long>): ByteArray {
    val report = Report(FORMAT, author, days.toSortedMap())
    report.checkValid()
    return Json.encodeToString(report).encodeToByteArray().also { require(it.size <= MAX_PROGRESS) }
}

// Inspect the signature before reading the body. In particular, stop at the
// first mismatch if a personal diary was accidentally picked instead.
internal fun InputStream.readReport(): Report? {
    PREFIX.forEachIndexed { index, char ->
        val byte = read()
        if (index == 0 && byte == -1) return null
        require(byte == char.code)
    }
    val json = PREFIX + readDocument(MAX_PROGRESS - PREFIX.length)
    val report = Json.decodeFromString<Report>(json)
    report.checkValid()
    require(Json.encodeToString(report) == json)
    return report
}

internal class ReportChanged : IOException()

// The only writable URI is the one created for this installation. Recheck it
// before truncation and verify the result through the provider after close.
internal fun publish(
    author: String,
    days: Map<String, Long>,
    read: () -> Report?,
    write: (ByteArray) -> Unit,
    creating: Boolean = false,
) {
    val before = read()
    // Only a fresh ACTION_CREATE_DOCUMENT selection may initialize an empty
    // file. If an existing report is truncated we can no longer verify its owner.
    require(if (creating) before == null else before?.author == author)
    if (before?.days == days) return
    val bytes = reportBytes(author, days)
    if (read() != before) throw ReportChanged()
    write(bytes)
    if (read() != Report(FORMAT, author, days)) throw ReportChanged()
}

internal fun validName(name: String) = name.isNotBlank() && name.length <= 48 && name == name.trim() &&
    name != "Я" && name.none { it.isISOControl() || it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069' }

@Serializable
internal data class Source(val uri: String, val author: String, val name: String) {
    val id get() = "file-$author"
}

@Serializable
internal data class Links(
    val self: String,
    val output: String? = null,
    val inputs: List<Source> = emptyList()
) {
    fun uses(uri: String) = output == uri || inputs.any { it.uri == uri }
    fun add(uri: String, author: String, name: String): Links {
        require(!uses(uri) && author != self && validName(name))
        require(inputs.none { it.author == author || it.name.equals(name, true) })
        return copy(inputs = inputs + Source(uri, author, name))
    }
}

// Reconstruct the visible set from successful reads only. Do not persist other
// people's totals or substitute a cached result for a lost grant.
internal fun Links.readPeople(
    temporaryFailure: () -> Unit = {},
    read: (String) -> Report?
): List<Person> = inputs.mapNotNull { source ->
    try {
        val report = read(source.uri)
        if (report == null) {
            // A previously verified file can be briefly empty during replacement.
            temporaryFailure()
            return@mapNotNull null
        }
        if (report.author != source.author || report.author == self) return@mapNotNull null
        Person(source.id, source.name, report.days)
    } catch (e: CancellationException) {
        throw e
    } catch (e: NetworkUnavailable) {
        throw e
    } catch (e: Exception) {
        if (e !is TooLarge && e !is InvalidDocument && e !is IllegalArgumentException && e !is SecurityException) {
            temporaryFailure()
        }
        null
    }
}
