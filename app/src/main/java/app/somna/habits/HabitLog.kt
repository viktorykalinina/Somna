package app.somna.habits

import android.content.Context
import app.somna.data.EditingConflict
import app.somna.security.ProtectedRecord
import app.somna.security.protectedRecord
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal const val MAX_LABEL = 120
internal const val MAX_AMOUNT = 48

internal enum class Factor { CAFFEINE, ALCOHOL, EXERCISE, STRESS, MEDICATION }

@Serializable
internal data class Exposure(val present: Boolean, val name: String = "", val amount: String = "") {
    fun valid() = name.length <= MAX_LABEL && amount.length <= MAX_AMOUNT &&
        (present || (name.isEmpty() && amount.isEmpty()))
}

// A missing key means unanswered. A negative answer is a recorded observation.
@Serializable
internal data class HabitEntry(
    val wellbeing: Int? = null,
    val quality: Int? = null,
    val factors: Map<Factor, Exposure> = emptyMap()
) {
    val empty get() = wellbeing == null && quality == null && factors.isEmpty()
    fun valid() = !empty && (wellbeing == null || wellbeing in 1..5) && (quality == null || quality in 1..5) &&
        factors.values.all { it.valid() }
    fun withFactor(factor: Factor, answer: Exposure?) =
        copy(factors = if (answer == null) factors - factor else factors + (factor to answer))
}

@Serializable
internal data class HabitLog(private val days: Map<String, HabitEntry> = emptyMap()) {
    operator fun get(day: LocalDate) = days[day.toString()]

    fun checked() = apply {
        require(days.all { (key, entry) -> LocalDate.parse(key).toString() == key && entry.valid() })
    }

    // Answer only the missing question, using the latest entry under the store lock.
    fun checkIn(day: LocalDate, score: Int): HabitLog {
        require(score in 1..5)
        val current = get(day)
        if (current?.wellbeing == score) return this
        if (current?.wellbeing != null) throw EditingConflict()
        return update(day, current, (current ?: HabitEntry()).copy(wellbeing = score))
    }

    fun update(day: LocalDate, previous: HabitEntry?, replacement: HabitEntry?): HabitLog {
        if (get(day) != previous) throw EditingConflict()
        require(replacement == null || replacement.valid())
        val key = day.toString()
        return HabitLog(if (replacement == null) days - key else days + (key to replacement))
    }
}

internal fun readHabits(record: ProtectedRecord) = record.open(
    decode = { Json.decodeFromString<HabitLog>(it.decodeToString(throwOnInvalidSequence = true)).checked() },
    legacy = { null }, clearLegacy = {}, empty = { HabitLog() }
)

internal fun writeHabits(record: ProtectedRecord, data: HabitLog) =
    record.write(Json.encodeToString(data.checked()).toByteArray())

// Deliberately independent of Diary, its export/merge operations and progress sharing.
internal object HabitStore {
    private val lock = Mutex()
    private val data = MutableStateFlow<HabitLog?>(null)
    val state = data.asStateFlow()

    suspend fun open(context: Context) = withContext(Dispatchers.IO) {
        lock.withLock {
            if (data.value == null) data.value = readHabits(protectedRecord(context, "habits"))
        }
    }

    suspend fun save(context: Context, day: LocalDate, previous: HabitEntry?, next: HabitEntry?) =
        commit(context) { it.update(day, previous, next) }

    suspend fun checkIn(context: Context, day: LocalDate, score: Int) =
        commit(context) { it.checkIn(day, score) }

    private suspend fun commit(context: Context, change: (HabitLog) -> HabitLog) =
        withContext(Dispatchers.IO) {
            lock.withLock {
                val record = protectedRecord(context, "habits")
                val latest = readHabits(record)
                data.value = latest
                val updated = change(latest)
                if (updated === latest) return@withLock
                writeHabits(record, updated)
                data.value = updated
            }
        }
}
