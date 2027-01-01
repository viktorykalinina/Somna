package app.somna.watch

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.time.TimeRangeFilter
import app.somna.data.MINUTE
import app.somna.security.privatePreferences
import app.somna.sound.NightSounds
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal object BackgroundWatch {
    private const val KEY = "background"
    private const val BACKGROUND = HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND
    private val consent = MutableStateFlow(false)
    private val deadline = MutableStateFlow(0L)
    private val writes = Mutex()
    private var poller: Job? = null
    val enabled = consent.asStateFlow()
    val restUntil = deadline.asStateFlow()

    private fun connected() = WatchSync.state.value.run { enabled && !managed }

    private fun client(context: Context): HealthConnectClient? {
        if (WatchSync.state.value.managed ||
            HealthConnectClient.getSdkStatus(context) != HealthConnectClient.SDK_AVAILABLE) return null
        return HealthConnectClient.getOrCreate(context).takeIf {
            it.features.getFeatureStatus(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND) ==
                HealthConnectFeatures.FEATURE_STATUS_AVAILABLE
        }
    }

    fun supported(context: Context): Boolean = try {
        client(context) != null
    } catch (_: RuntimeException) {
        false
    }

    suspend fun setEnabled(context: Context, enabled: Boolean): Boolean = withContext(Dispatchers.IO) {
        writes.withLock {
            if (!enabled) {
                consent.value = false
                deadline.value = 0L
            }
            try {
                if (enabled) {
                    if (!connected()) return@withLock false
                    val granted = withTimeoutOrNull(10_000L) {
                        client(context)?.permissionController?.getGrantedPermissions()
                    } ?: return@withLock false
                    if (!connected() || BACKGROUND !in granted || granted.none { it in watchPermissions })
                        return@withLock false
                }
                val saved = privatePreferences(context, "watch").edit().putBoolean(KEY, enabled).commit()
                if (saved) consent.value = enabled
                saved
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
        }
    }

    @Synchronized fun start(context: Context) {
        if (poller?.isActive == true) return
        val app = context.applicationContext
        consent.value = connected() && privatePreferences(app, "watch").getBoolean(KEY, false)
        // No worker, wake lock or alarm. A watch signal cannot start a service.
        poller = CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            combine(enabled, WatchSync.state, NightSounds.activePlan, NightSounds.capture) { allowed, watch, plan, capture ->
                allowed && watch.enabled && !watch.managed && plan?.onRest == true &&
                    (capture.start > 0L || capture.awaitingRest)
            }.distinctUntilChanged().collectLatest { listening ->
                if (!listening) return@collectLatest
                try {
                    while (true) {
                        val evidence = read(app, ::restEvidence).orEmpty()
                        deadline.value = restDeadline(System.currentTimeMillis(), evidence)
                        delay(2 * MINUTE)
                    }
                } finally {
                    deadline.value = 0L
                }
            }
        }
    }

    suspend fun sessions(context: Context): List<WatchSession> = read(context) { client, granted ->
        if (sleepPermission !in granted) return@read emptyList<WatchSession>()
        val now = Instant.now()
        val start = now.minus(36, ChronoUnit.HOURS)
        selectSessions(client.collect(SleepSessionRecord::class, TimeRangeFilter.between(start, now)) {
            if (it.endTime > now || it.endTime <= start) null else it.sample()
        })
    }.orEmpty()

    // No background read relies on the last foreground check. A revoked data
    // type may have supplied movement, so discard the whole result on change.
    private suspend fun <T> read(
        context: Context, load: suspend (HealthConnectClient, Set<String>) -> T,
    ): T? = withContext(Dispatchers.IO) {
        try {
            withTimeoutOrNull(20_000L) {
                if (!consent.value || !connected()) return@withTimeoutOrNull null
                val client = client(context) ?: return@withTimeoutOrNull null
                suspend fun permissions(): Set<String> {
                    val granted = client.permissionController.getGrantedPermissions()
                    if (BACKGROUND !in granted) {
                        setEnabled(context, false)
                        return emptySet()
                    }
                    return granted.intersect(watchPermissions)
                }
                val before = permissions()
                if (before.isEmpty() || !consent.value || !connected()) return@withTimeoutOrNull null
                val result = try {
                    load(client, before)
                } catch (e: SecurityException) {
                    permissions() // A mid-query revocation can abort the read.
                    return@withTimeoutOrNull null
                }
                result.takeIf { before == permissions() && consent.value && connected() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }
}

private fun Metadata.wearable(): Boolean = when (origin(device?.type, recordingMethod)) {
    Origin.WATCH, Origin.BAND -> true
    else -> false
}

private suspend fun restEvidence(client: HealthConnectClient, granted: Set<String>): List<RestEvidence> {
    val now = Instant.now()
    val cutoff = now.minusMillis(FRESH_REST)
    val rows = mutableListOf<RestEvidence>()
    if (sleepPermission in granted) {
        // Range queries may select by session start. Inspect individual stages,
        // never the session label or the time when an old night was uploaded.
        val interval = TimeRangeFilter.between(now.minus(36, ChronoUnit.HOURS), now)
        val stages = client.collect(SleepSessionRecord::class, interval) { session ->
            if (session.endTime <= cutoff || !session.metadata.wearable()) null
            else session.stages.filter { it.endTime > cutoff && it.endTime <= now }
        }
        for (stage in stages.flatten()) {
            val asleep = when (stage.stage) {
                SleepSessionRecord.STAGE_TYPE_DEEP, SleepSessionRecord.STAGE_TYPE_LIGHT,
                SleepSessionRecord.STAGE_TYPE_REM, SleepSessionRecord.STAGE_TYPE_SLEEPING -> true
                SleepSessionRecord.STAGE_TYPE_AWAKE, SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED,
                SleepSessionRecord.STAGE_TYPE_OUT_OF_BED -> false
                else -> continue
            }
            rows += RestEvidence(stage.startTime.toEpochMilli(), stage.endTime.toEpochMilli(), asleep, sleepStage = true)
        }
    }
    if (stepsPermission in granted) {
        val interval = TimeRangeFilter.between(cutoff.minus(10, ChronoUnit.MINUTES), now)
        rows += client.collect(StepsRecord::class, interval) {
            if (!it.metadata.wearable() || it.endTime <= cutoff || it.endTime > now) null
            else RestEvidence(it.startTime.toEpochMilli(), it.endTime.toEpochMilli(), it.count == 0L)
        }
    }
    return rows
}
