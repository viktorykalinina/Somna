package app.somna.reminder

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import app.somna.MainActivity
import app.somna.R
import app.somna.data.Diary
import app.somna.data.Journal
import app.somna.data.SleepStore
import app.somna.data.sleepDraft
import app.somna.habits.HabitStore
import app.somna.security.privatePreferences
import app.somna.watch.BackgroundWatch
import app.somna.watch.newestSuggestion
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal object Reminders {
    const val REVIEW = "app.somna.REVIEW_TODAY"
    const val CHECK_IN = "app.somna.CHECK_IN"
    const val CHANNEL = "sleep_review"
    private const val ID = 1842
    private val lock = Mutex()
    private val memory = MutableStateFlow(ReminderState())
    val state = memory.asStateFlow()
    @Volatile private var visible = false

    private fun preferences(context: Context) = privatePreferences(context, "somna.reminders")

    fun init(context: Context) {
        memory.value = preferences(context).getString("policy", null)?.let {
            runCatching { Json.decodeFromString<ReminderState>(it) }.getOrNull()
                ?: ReminderState(enabled = false)
        } ?: ReminderState()
    }

    // Serialize changes with the send decision, including durable deduplication across reboots.
    private fun save(context: Context, next: ReminderState): Boolean {
        if (memory.value == next) return true
        if (!preferences(context).edit().putString("policy", Json.encodeToString(next)).commit()) return false
        memory.value = next
        return true
    }

    suspend fun opened(context: Context) {
        visible = true
        withContext(Dispatchers.IO) {
            lock.withLock { save(context, memory.value.opened(LocalDate.now().toEpochDay())) }
        }
    }

    fun paused() { visible = false }

    suspend fun enable(context: Context, enabled: Boolean) = withContext(Dispatchers.IO) {
        lock.withLock {
            val saved = save(context, memory.value.opened(LocalDate.now().toEpochDay()).copy(enabled = enabled))
            if (!enabled) cancel(context)
            saved
        }
    }

    fun allowed(context: Context): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        return manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun cancel(context: Context) {
        runCatching { context.getSystemService(NotificationManager::class.java)?.cancel(ID) }
    }

    fun diaryChanged(context: Context, diary: Diary) {
        val today = LocalDate.now()
        if (memory.value.sentDay == today.toEpochDay() &&
            Journal(diary, ZoneId.systemDefault()).daily(today).recorded) cancel(context)
    }

    suspend fun check(context: Context) = withContext(Dispatchers.IO) {
        try {
            val time = ZonedDateTime.now()
            val today = time.toLocalDate()
            val day = today.toEpochDay()
            val initial = memory.value
            if (visible || !initial.active(day) || !allowed(context) ||
                (initial.sentDay == day && initial.anchorDay == day)) return@withContext
            // Only look for late/early proposals if that can extend the activity window.
            if (time.hour !in 7..20 && initial.anchorDay == day) return@withContext
            SleepStore.open(context)
            val diary = SleepStore.state.value ?: return@withContext
            val journal = Journal(diary, time.zone)
            if (journal.daily(today).recorded) {
                cancel(context)
                return@withContext
            }
            val automatic = journal.sleepDraft(today).autoIds.isNotEmpty() ||
                newestSuggestion(BackgroundWatch.sessions(context), journal, today) == today
            if (!automatic && time.hour !in 10..20) return@withContext
            if (initial.sentDay != day) HabitStore.open(context)
            lock.withLock {
                val current = ZonedDateTime.now()
                if (visible || SleepStore.state.value !== diary || current.zone != time.zone ||
                    current.toLocalDate() != today || !allowed(context)) return@withLock
                val previous = memory.value
                val decision = previous.decide(day, current.hour, System.currentTimeMillis(), false, automatic)
                if (!save(context, decision.state) || !decision.send) return@withLock
                try {
                    val rated = HabitStore.state.value?.get(today)?.wellbeing != null
                    post(context, current, automatic, rated)
                    // A write can race the system service call itself.
                    if (SleepStore.state.value !== diary) SleepStore.state.value?.let { diaryChanged(context, it) }
                } catch (e: Exception) {
                    save(context, previous)
                    throw e
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // An unavailable notification channel or locked diary must not fail screen tracking.
        }
    }

    private fun post(context: Context, time: ZonedDateTime, automatic: Boolean, rated: Boolean) {
        val manager = checkNotNull(context.getSystemService(NotificationManager::class.java))
        val localized = ContextCompat.getContextForLanguage(context)
        fun label(id: Int) = localized.getString(id)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, label(R.string.reminder_title),
            NotificationManager.IMPORTANCE_DEFAULT))
        fun destination(action: String) = PendingIntent.getActivity(context, ID,
            Intent(context, MainActivity::class.java).setAction(action)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val until = time.toLocalDate().plusDays(1).atStartOfDay(time.zone)
        val body = label(if (rated) R.string.reminder_rated else R.string.reminder_message)
        val review = destination(REVIEW)
        val builder = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_sleep_reminder)
            .setContentTitle(label(if (automatic) R.string.reminder_found else R.string.reminder_empty))
            .setContentText(body).setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setLocalOnly(true)
            .setAutoCancel(true).setOnlyAlertOnce(true).setContentIntent(review)
            .setTimeoutAfter(until.toInstant().toEpochMilli() - time.toInstant().toEpochMilli())
            .addAction(0, label(R.string.reminder_review), review)
        if (!rated) builder.addAction(0, label(R.string.reminder_rate), destination(CHECK_IN))
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            throw SecurityException()
        manager.notify(ID, builder.build())
    }
}
