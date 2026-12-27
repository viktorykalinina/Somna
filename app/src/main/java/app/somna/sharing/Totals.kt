package app.somna.sharing

import android.content.Context
import app.somna.data.Diary
import app.somna.data.Journal
import app.somna.data.SleepStore
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Project only the daily result. No clock times, goals, source or private settings.
internal fun Diary.confirmedTotals(zone: ZoneId): Map<String, Long> {
    val journal = Journal(this, zone)
    return journal.recordedDays().sorted().associate { it.toString() to journal.daily(it).total }
}

suspend fun dailyTotals(context: Context): Map<String, Long> = withContext(Dispatchers.IO) {
    SleepStore.open(context).confirmedTotals(ZoneId.systemDefault())
}
