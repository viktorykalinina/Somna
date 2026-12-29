package app.somna.ui

import app.somna.data.Daily
import app.somna.data.HOUR
import app.somna.data.Journal
import app.somna.data.Period
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import kotlin.math.ceil

// Only persist explicit past dates. A restored "today" follows the local clock.
internal fun historyChoice(day: LocalDate, today: LocalDate): LocalDate? = day.takeIf { it < today }

internal fun historyDate(choice: LocalDate?, today: LocalDate): LocalDate = choice?.takeIf { it < today } ?: today

private fun Journal.weekStart(day: LocalDate): LocalDate =
    day.with(TemporalAdjusters.previousOrSame(DayOfWeek.of(diary.weekStart.day)))

internal fun Journal.weekDates(day: LocalDate): List<LocalDate> {
    val start = weekStart(day)
    return List(7) { start.plusDays(it.toLong()) }
}

internal fun LocalDate.shiftPeriod(mode: Int, amount: Long, today: LocalDate): LocalDate {
    val anchor = minOf(this, today)
    return minOf(today, when (mode) {
        0 -> anchor.plusDays(amount)
        1 -> anchor.plusWeeks(amount)
        2 -> anchor.plusMonths(amount)
        else -> anchor.plusYears(amount)
    })
}

// Comparisons and weekly/monthly columns only include dates that have started.
internal fun Journal.calendarPeriod(mode: Int, day: LocalDate, today: LocalDate): Period {
    val anchor = minOf(day, today)
    val start = when (mode) {
        0 -> anchor
        1 -> weekStart(anchor)
        2 -> anchor.withDayOfMonth(1)
        else -> anchor.withDayOfYear(1)
    }
    val end = when (mode) {
        0 -> start
        1 -> start.plusDays(6)
        2 -> start.plusMonths(1).minusDays(1)
        else -> start.plusYears(1).minusDays(1)
    }
    return period(start, minOf(today, end))
}

internal fun Journal.chartPeriods(mode: Int, day: LocalDate, today: LocalDate): List<Period> {
    if (mode == 0) return weekDates(minOf(day, today)).map { date ->
        // The remaining weekday labels are calendar placeholders, never diary entries.
        val row = if (date <= today) daily(date) else Daily(date, emptyList(), 0L, false)
        Period(listOf(row))
    }
    val count = if (mode == 2) 6 else 5
    return (count - 1 downTo 0).map { offset ->
        calendarPeriod(mode, day.shiftPeriod(mode, -offset.toLong(), today), today)
    }
}

internal fun List<Period>.chartSummary(selected: Int, today: LocalDate): Period {
    val chosen = getOrNull(selected)?.takeIf { it.days.first().day <= today }
    return chosen ?: Period(flatMap { it.days }.filter { it.day <= today })
}

internal fun Period.chartGoal(average: Boolean): Long? = when {
    count == 0 -> null
    average -> goal / count
    else -> goal
}

internal fun List<Period>.chartCeilingHours(average: Boolean): Int? {
    val peak = mapNotNull { period ->
        val target = period.chartGoal(average) ?: return@mapNotNull null
        maxOf(target, if (average) period.average else period.total)
    }.maxOrNull() ?: return null
    return ceil(peak / HOUR.toDouble() * 1.1 / 4).toInt().coerceAtLeast(1) * 4
}

internal class HistoryWeeks(private val today: LocalDate, weekStart: Int) {
    private val earliest = LocalDate.of(1900, 1, 1)
    private val first = earliest.with(TemporalAdjusters.previousOrSame(DayOfWeek.of(weekStart)))
    val count = page(today) + 1

    fun page(day: LocalDate) =
        ((minOf(day, today).toEpochDay() - first.toEpochDay()).coerceAtLeast(0L) / 7).toInt()

    fun move(selected: LocalDate, target: Int): LocalDate {
        val day = selected.coerceIn(earliest, today)
        val shift = target.coerceIn(0, count - 1) - page(day)
        return day.plusWeeks(shift.toLong()).coerceIn(earliest, today)
    }
}
