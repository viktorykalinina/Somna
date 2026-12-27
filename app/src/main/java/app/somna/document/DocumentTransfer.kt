package app.somna.document

import app.somna.data.Diary
import app.somna.data.Setting
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.CharacterCodingException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal const val MAX_BYTES = 32 * 1024 * 1024

internal class TooLarge : IOException()
internal class InvalidDocument : IOException()
internal class DocumentConflict : IOException()

internal fun InputStream.readBounded(limit: Int): ByteArray {
    val output = ByteArrayOutputStream()
    val chunk = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        val count = read(chunk)
        if (count == -1) break
        if (output.size() + count > limit) throw TooLarge()
        output.write(chunk, 0, count)
    }
    return output.toByteArray()
}

internal fun ByteArray.strictText(): String = try {
    decodeToString(throwOnInvalidSequence = true)
} catch (_: CharacterCodingException) {
    throw InvalidDocument()
}

internal fun InputStream.readDocument(limit: Int = MAX_BYTES): String = readBounded(limit).strictText()

// Diary has defaults for every field. A document chosen outside the app must
// explicitly identify the format, so unrelated JSON such as {} is never replaced.
@Serializable
private data class Header(val schema: Int, val latency: Setting)

private val headerReader = Json { ignoreUnknownKeys = true }

internal fun checkDiaryFile(raw: String) {
    try {
        if (headerReader.decodeFromString<Header>(raw).schema != 1) throw InvalidDocument()
        Diary.decode(raw)
    } catch (_: IllegalArgumentException) {
        throw InvalidDocument()
    }
}

internal suspend fun transfer(
    creating: Boolean,
    read: () -> String,
    write: (ByteArray) -> Unit,
    export: suspend () -> String,
    merge: suspend (String) -> String,
) {
    repeat(3) {
        val prior = read()
        val next = if (creating) {
            // Creating a file is never consent to merge or replace an existing one.
            if (prior.isNotEmpty()) throw InvalidDocument()
            export()
        } else {
            try {
                if (headerReader.decodeFromString<Header>(prior).schema != 1) throw InvalidDocument()
                // Full validation and durable local merge precede any write to the selected file.
                merge(prior)
            } catch (_: IllegalArgumentException) {
                throw InvalidDocument()
            }
        }
        if (prior == next) return
        val bytes = next.encodeToByteArray()
        if (bytes.size > MAX_BYTES) throw TooLarge()
        // SAF has no conditional PUT. Retry with the new revision on a concurrent edit.
        if (read() != prior) return@repeat
        write(bytes)
        if (read() != next) throw DocumentConflict()
        return
    }
    throw DocumentConflict()
}
