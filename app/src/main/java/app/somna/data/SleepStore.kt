package app.somna.data

import android.content.Context
import app.somna.security.AndroidRecordFile
import app.somna.security.protectedRecord
import app.somna.document.DocumentSync
import app.somna.sync.GoogleSync
import app.somna.sharing.SharingSync
import app.somna.progressfile.ProgressFiles
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

object SleepStore {
    private val mutex = Mutex()
    private val data = MutableStateFlow<Diary?>(null)
    val state = data.asStateFlow()

    private fun file(context: Context) = protectedRecord(context, "diary")

    private fun load(context: Context): Diary {
        data.value?.let { return it }
        val old = AndroidRecordFile(File(context.noBackupFilesDir, "diary.json"))
        val vault = file(context)
        var rewrite = false
        val result = vault.open(
            decode = {
                val raw = it.decodeToString()
                rewrite = retiredQuestions.any { name -> raw.contains("\"$name\"") }
                Diary.decode(raw)
            },
            legacy = old::read,
            clearLegacy = old::removeLegacy,
            empty = { Diary() }
        )
        // Drop answers collected in older versions before exposing the diary.
        // The profile timestamp and previously applied goals are preserved.
        val anchored = result.anchorLegacy(ZoneId.systemDefault())
        if (rewrite || anchored !== result) vault.write(anchored.encode().toByteArray())
        data.value = anchored
        return anchored
    }

    private fun write(context: Context, diary: Diary) {
        file(context).write(diary.checkValid().encode().toByteArray())
        val previous = data.value
        data.value = diary
        if (diary.reviews != previous?.reviews || diary.noSleep != previous.noSleep ||
            diary.goals != previous.goals || diary.weekStart != previous.weekStart ||
            diary.profile.sleepGuide != previous.profile.sleepGuide
        ) app.somna.widget.SleepWidgets.refresh(context)
        // Run on both local writes and private cloud restores. A screen event alone is private.
        if (diary.reviews != previous?.reviews || diary.noSleep != previous.noSleep) {
            app.somna.reminder.Reminders.diaryChanged(context, diary)
            SharingSync.changed(context.applicationContext)
            ProgressFiles.changed(context.applicationContext)
        }
    }

    suspend fun open(context: Context) = withContext(Dispatchers.IO) {
        mutex.withLock { load(context) }
    }

    private suspend fun update(context: Context, transform: (Diary) -> Diary) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val old = load(context)
            val next = transform(old)
            if (next != old) {
                write(context, next)
                GoogleSync.changed(context.applicationContext)
                DocumentSync.changed(context.applicationContext)
            }
        }
    }

    suspend fun record(context: Context, spans: List<ScreenSpan>) = update(context) { diary ->
        val clock = TravelClock.observe(context)
        diary.addSpans(spans.map(clock::annotate))
    }

    suspend fun save(context: Context, original: List<Group>, draft: List<Group>,
                     validate: (Diary) -> Unit = {}): LocalDate? {
        var wakeDay: LocalDate? = null
        update(context) {
            validate(it)
            val now = System.currentTimeMillis()
            val zone = ZoneId.systemDefault()
            val result = it.saveBatch(original, draft, now, zone)
            val changed = app.somna.reminder.changedSleepIds(original, draft)
            if (changed.isNotEmpty()) wakeDay = Journal(result, zone, now).savedWakeDay(changed)
            result
        }
        return wakeDay
    }

    suspend fun markNoSleep(context: Context, day: LocalDate, checked: Boolean,
                            watch: List<Range> = emptyList(), pendingIds: Set<String>? = null) = update(context) {
        it.markNoSleep(day, java.time.ZoneId.systemDefault(), checked, System.currentTimeMillis(), watch, pendingIds)
    }

    suspend fun setGoal(context: Context, minutes: Int) = update(context) {
        it.withGoal(LocalDate.now(), minutes, System.currentTimeMillis())
    }

    suspend fun setWeekStart(context: Context, day: Int) = update(context) {
        if (it.weekStart.day == day) it else it.copy(weekStart = WeekStart(
            day, maxOf(System.currentTimeMillis(), it.weekStart.changed + 1)))
    }

    suspend fun saveProfile(context: Context, draft: SleepProfile, apply: Estimate?) = update(context) {
        val now = System.currentTimeMillis()
        val next = it.withProfile(draft, now)
        if (apply == null) return@update next
        val zone = java.time.ZoneId.systemDefault()
        val today = now.day(zone)
        val fresh = draft.estimate(Journal(next, zone).calculatorDays(today))
        if (apply != fresh) throw EditingConflict()
        next.withGoal(today, apply.minutes, now)
    }

    suspend fun setDelay(context: Context, minutes: Int) = update(context) {
        it.copy(latency = Setting(minutes, maxOf(System.currentTimeMillis(), it.latency.changed + 1)))
    }

    suspend fun export(context: Context): String = withContext(Dispatchers.IO) {
        mutex.withLock { load(context).encode() }
    }

    suspend fun merge(context: Context, remote: String): String = withContext(Dispatchers.IO) {
        val incoming = Diary.decode(remote)
        mutex.withLock {
            val old = load(context)
            val next = old.merged(incoming).anchorLegacy(ZoneId.systemDefault())
            if (next != old) write(context, next)
            next.encode()
        }
    }
}
