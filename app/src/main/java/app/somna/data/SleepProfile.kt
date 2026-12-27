package app.somna.data

import java.time.LocalDate
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonTransformingSerializer
import kotlinx.serialization.json.jsonObject

// Accept exactly the five retired keys in older backups. Keep strict decoding
// for all other fields, including future versions we cannot safely rewrite.
internal val retiredQuestions = setOf("sex", "recovering", "irregular", "sleepy", "hormonalChanges")
internal object ProfileImport : JsonTransformingSerializer<SleepProfile>(SleepProfile.serializer()) {
    override fun transformDeserialize(element: JsonElement): JsonElement =
        JsonObject(element.jsonObject - retiredQuestions)
}

@Serializable
enum class Basis { AGE, TYPICAL, DIARY }

// Keep the actual input (including unfinished fields) separate from the effective goal.
@Serializable
data class SleepProfile(
    val years: String = "",
    val months: String = "",
    val basis: Basis = Basis.AGE,
    val hours: String = "",
    val minutes: String = "",
    val restedDays: List<String> = emptyList(),
    val changed: Long = 0
) {
    fun valid() = changed in 0 until Long.MAX_VALUE &&
        listOf(years, months, hours, minutes).all { it.length <= 6 && it.all(Char::isDigit) } &&
        restedDays.size <= SAMPLE_DAYS && restedDays.distinct() == restedDays &&
        restedDays.all { runCatching { LocalDate.parse(it) }.isSuccess }

    // CDC age bands, with NHLBI's usual adult range for the open-ended 7+ category.
    // All values refer to sleep across 24 hours, including naps.
    fun ageBand(): IntRange? {
        val hours = when (years.toIntOrNull()) {
            0 -> when (months.toIntOrNull()) {
                in 0..3 -> 14..17
                in 4..11 -> 12..16
                else -> return null
            }
            in 1..2 -> 11..14
            in 3..5 -> 10..13
            in 6..12 -> 9..12
            in 13..17 -> 8..10
            in 18..64 -> 7..9
            in 65..120 -> 7..8
            else -> return null
        }
        return (hours.first * 60)..(hours.last * 60)
    }

    fun typical(): Long? {
        val hours = hours.toIntOrNull()?.takeIf { it in 0..24 } ?: return null
        val minutes = if (minutes.isEmpty()) 0 else minutes.toIntOrNull()?.takeIf { it in 0..59 } ?: return null
        return (60 * hours + minutes).takeIf { it in 1..MAX_MINUTES }?.times(MINUTE)
    }

    fun estimate(days: List<Daily>): Estimate? {
        val band = ageBand() ?: return null
        val middle = (band.first + band.last) / 2
        val duration = when (basis) {
            Basis.TYPICAL -> typical() ?: return null
            Basis.DIARY -> {
                val sample = days.filter { it.recorded && it.total > 0 && it.day.toString() in restedDays }
                    .distinctBy { it.day }.map { it.total }.sorted()
                if (sample.size < MIN_SAMPLE) return null
                (sample[(sample.size - 1) / 2] + sample[sample.size / 2]) / 2
            }
            Basis.AGE -> return Estimate(middle, Basis.AGE)
        }
        val rounded = ((duration + 5 * MINUTE / 2) / (5 * MINUTE) * 5).toInt()
        return Estimate(rounded.coerceIn(band), basis, duration,
            duration !in band.first * MINUTE..band.last * MINUTE)
    }
}

const val SAMPLE_DAYS = 28
const val MIN_SAMPLE = 3

data class Estimate(val minutes: Int, val basis: Basis, val observed: Long? = null, val outsideBand: Boolean = false)

// Keep previously chosen days visible even when they move out of the suggestion window.
fun Journal.calculatorDays(today: LocalDate, selected: List<String> = diary.profile.restedDays): List<Daily> {
    val recent = (1..SAMPLE_DAYS).map { today.minusDays(it.toLong()) }
    val prior = selected.map { LocalDate.parse(it) }.filter { it < recent.last() }
    return (recent + prior.sortedDescending()).distinct().map(::daily).filter { it.recorded && it.total > 0 }
}

@Serializable
data class WeekStart(val day: Int = 1, val changed: Long = 0)

// The date is the only identity of a goal. A repeat edit replaces that day's entire value,
// even if the phone clock has moved backwards since the previous edit.
fun Diary.withGoal(day: LocalDate, minutes: Int, now: Long): Diary {
    require(minutes in 1..MAX_MINUTES)
    val key = day.toString()
    val stamp = maxOf(now, (goals[key]?.changed ?: 0L) + 1)
    return copy(goals = goals + (key to Setting(minutes, stamp)))
}

fun Diary.withProfile(draft: SleepProfile, now: Long): Diary {
    if (draft == profile) return this
    if (draft.changed != profile.changed) throw EditingConflict()
    return copy(profile = draft.copy(changed = maxOf(now, profile.changed + 1)))
}
