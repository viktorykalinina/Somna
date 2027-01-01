package app.somna.watch

import android.content.Context
import android.os.Build
import android.os.UserManager
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import app.somna.R
import app.somna.data.HOUR
import app.somna.data.Range
import app.somna.data.SleepStore
import app.somna.tracking.readPhoneEvidence
import app.somna.i18n.UiText
import app.somna.security.privatePreferences
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlin.reflect.KClass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal val sleepPermission = HealthPermission.getReadPermission(SleepSessionRecord::class)
internal val stepsPermission = HealthPermission.getReadPermission(StepsRecord::class)
internal val watchPermissions = setOf(sleepPermission, stepsPermission)

internal enum class WatchStatus {
    OFF, SAVING, CHECKING, READY, DENIED, REVOKED, SLEEP_FAILED, STEPS_FAILED, READ_FAILED,
    SAVE_FAILED, DISCONNECTING, DISCONNECTED, REVOKE_FAILED, DISCONNECT_FAILED
}

internal data class WatchState(
    val enabled: Boolean = false,
    val status: WatchStatus = WatchStatus.OFF,
    val sessions: List<WatchSession> = emptyList(),
    val steps: List<WatchSteps> = emptyList(),
    val sdk: Int = HealthConnectClient.SDK_UNAVAILABLE,
    val granted: Set<String> = emptySet(),
    val checkedAt: Long? = null,
    val managed: Boolean = false,
    val navigation: List<Range> = emptyList(),
) {
    val busy get() = status == WatchStatus.SAVING || status == WatchStatus.CHECKING || status == WatchStatus.DISCONNECTING
    val connected get() = enabled && granted.isNotEmpty() && sdk == HealthConnectClient.SDK_AVAILABLE

    fun paused() = copy(
        status = if (status == WatchStatus.CHECKING) WatchStatus.OFF else status,
        sessions = emptyList(), steps = emptyList(), checkedAt = null, navigation = emptyList(),
    )
}

internal fun requestedPermissions(sleep: Boolean, steps: Boolean): Set<String> = buildSet {
    if (sleep) add(sleepPermission)
    if (steps) add(stepsPermission)
}

// Permissions can change while the provider is returning pages. Never show data
// from a revoked source, and keep the other data type usable after a partial failure.
internal fun watchResult(
    before: Set<String>, after: Set<String>, failures: Set<String>,
    sleep: List<WatchSession>, steps: List<WatchSteps>, now: Long,
): WatchState {
    val granted = before.intersect(after).intersect(watchPermissions)
    val available = granted - failures
    val status = when {
        granted.isEmpty() -> WatchStatus.REVOKED
        available.isEmpty() -> WatchStatus.READ_FAILED
        sleepPermission in granted && sleepPermission in failures -> WatchStatus.SLEEP_FAILED
        stepsPermission in granted && stepsPermission in failures -> WatchStatus.STEPS_FAILED
        else -> WatchStatus.READY
    }
    return WatchState(
        enabled = true, status = status, sdk = HealthConnectClient.SDK_AVAILABLE, granted = granted,
        sessions = if (sleepPermission in available) sleep else emptyList(),
        steps = if (stepsPermission in available) steps else emptyList(),
        checkedAt = now.takeIf { available.isNotEmpty() },
    )
}

object WatchSync {
    private const val ENABLED = "enabled"
    private val status = MutableStateFlow(WatchState())
    internal val state = status.asStateFlow()
    internal val restUntil get() = BackgroundWatch.restUntil
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var reading: Job? = null
    private var changing = false
    private var visible = false

    private fun sdk(context: Context) = try {
        HealthConnectClient.getSdkStatus(context)
    } catch (_: RuntimeException) {
        HealthConnectClient.SDK_UNAVAILABLE
    }

    fun init(context: Context) {
        val managed = try {
            Build.VERSION.SDK_INT >= 30 &&
                context.getSystemService(UserManager::class.java)?.isManagedProfile == true
        } catch (_: SecurityException) {
            true
        }
        status.value = WatchState(
            enabled = privatePreferences(context, "watch").getBoolean(ENABLED, false),
            managed = managed, sdk = if (managed) HealthConnectClient.SDK_UNAVAILABLE else sdk(context),
        )
        BackgroundWatch.start(context)
    }

    private suspend fun save(context: Context, enabled: Boolean): Boolean = withContext(Dispatchers.IO) {
        try {
            privatePreferences(context, "watch").edit().putBoolean(ENABLED, enabled).commit()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    internal fun permissionsResult(context: Context, result: Set<String>) {
        if (changing || status.value.managed) return
        val app = context.applicationContext
        if (status.value.enabled) {
            // A denial of optional steps must not revoke or hide sleep.
            if (visible) refresh(app)
            return
        }
        if (result.none { it in watchPermissions }) {
            status.value = WatchState(status = WatchStatus.DENIED, sdk = sdk(app))
            return
        }
        reading?.cancel()
        changing = true
        status.value = WatchState(status = WatchStatus.SAVING, sdk = sdk(app))
        scope.launch {
            val stored = try { save(app, true) } finally { changing = false }
            status.value = WatchState(
                enabled = stored, sdk = sdk(app),
                status = if (stored) WatchStatus.CHECKING else WatchStatus.SAVE_FAILED,
            )
            if (stored && visible) refresh(app)
        }
    }

    fun pause() {
        visible = false
        reading?.cancel()
        status.value = status.value.paused()
    }

    fun refresh(context: Context) {
        visible = true
        val prior = status.value
        if (changing || prior.managed) return
        reading?.cancel()
        val app = context.applicationContext
        val availability = sdk(app)
        // After a denied system dialog users can grant the same request in
        // settings. Explicit disconnect always disables this recovery path.
        val recover = !prior.enabled && prior.status == WatchStatus.DENIED
        if ((!prior.enabled && !recover) || availability != HealthConnectClient.SDK_AVAILABLE) {
            status.value = prior.paused().copy(sdk = availability, granted = emptySet())
            return
        }
        if (!recover) status.value = WatchState(true, WatchStatus.CHECKING, sdk = availability)
        reading = scope.launch {
            try {
                if (recover) {
                    val result = withContext(Dispatchers.IO) {
                        HealthConnectClient.getOrCreate(app).permissionController.currentPermissions()
                    }
                    if (result.isNotEmpty()) permissionsResult(app, result)
                } else {
                    status.value = withContext(Dispatchers.IO) { readWatch(app) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (!recover) status.value = WatchState(true, WatchStatus.READ_FAILED, sdk = availability)
            }
        }
    }

    internal fun disconnect(context: Context) {
        if (changing || status.value.managed) return
        val app = context.applicationContext
        reading?.cancel()
        changing = true
        status.value = WatchState(status = WatchStatus.DISCONNECTING, sdk = status.value.sdk)
        scope.launch {
            val backgroundOff = BackgroundWatch.setEnabled(app, false)
            val saved = save(app, false) && backgroundOff
            // Try to revoke even if local storage failed. Never resume reading
            // in this process because revocation was temporarily unavailable.
            val revoked = try {
                withContext(Dispatchers.IO) {
                    val controller = HealthConnectClient.getOrCreate(app).permissionController
                    withTimeoutOrNull(15_000L) {
                        controller.revokeAllPermissions()
                        controller.getGrantedPermissions().none {
                            it in watchPermissions || it == HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND
                        }
                    } ?: false
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            } finally {
                changing = false
            }
            val result = when {
                !saved -> WatchStatus.DISCONNECT_FAILED
                !revoked -> WatchStatus.REVOKE_FAILED
                else -> WatchStatus.DISCONNECTED
            }
            status.value = WatchState(status = result, sdk = sdk(app))
        }
    }
}

private suspend fun PermissionController.currentPermissions(context: Context? = null): Set<String> {
    val checkBackground = context != null && BackgroundWatch.enabled.value
    val granted = checkNotNull(withTimeoutOrNull(10_000L) { getGrantedPermissions() })
    if (checkBackground && HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND !in granted) {
        BackgroundWatch.setEnabled(context, false)
    }
    return granted.intersect(watchPermissions)
}

private suspend fun readWatch(context: Context): WatchState {
    val client = HealthConnectClient.getOrCreate(context)
    val granted = client.permissionController.currentPermissions(context)
    val now = Instant.now()
    val interval = TimeRangeFilter.between(now.minus(14, ChronoUnit.DAYS), now)
    val failures = mutableSetOf<String>()
    suspend fun <T> optional(permission: String, load: suspend () -> List<T>): List<T> {
        if (permission !in granted) return emptyList()
        return try {
            withTimeoutOrNull(15_000L) { load() } ?: emptyList<T>().also { failures += permission }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failures += permission
            emptyList()
        }
    }
    val sleep = optional(sleepPermission) {
        selectSessions(client.collect(SleepSessionRecord::class, interval) { record ->
            if (record.endTime > now) null else record.sample()
        })
    }
    val activity = optional(stepsPermission) {
        selectSteps(client.collect(StepsRecord::class, interval) { record ->
            if (record.endTime > now) null else record.sample()
        })
    }
    // A short lead-in can recover the screen-on event preceding a video.
    // Never let an unavailable usage log hide a valid Health Connect result.
    val reviews = SleepStore.state.value?.reviews.orEmpty()
    val pending = sleep.filterNot { "watch-" + it.id in reviews }
    val navigation = if (pending.isEmpty()) emptyList() else withTimeoutOrNull(5_000L) {
        readPhoneEvidence(context, pending.minOf { it.start } - 2 * HOUR, pending.maxOf { it.end })
            .filter { range -> pending.any { it.start < range.end && it.end > range.start } }
    }.orEmpty()
    val result = watchResult(granted, client.permissionController.currentPermissions(context),
        failures, sleep, activity, System.currentTimeMillis())
    return if (result.sessions.isEmpty()) result else result.copy(navigation = navigation)
}

internal suspend fun <R : Record, T : Any> HealthConnectClient.collect(
    type: KClass<R>, range: TimeRangeFilter, convert: (R) -> T?,
): List<T> {
    val rows = mutableListOf<T>()
    val seen = mutableSetOf<String>()
    var token: String? = null
    do {
        currentCoroutineContext().ensureActive()
        val page = readRecords(ReadRecordsRequest(recordType = type, timeRangeFilter = range, pageToken = token))
        page.records.mapNotNullTo(rows, convert)
        token = page.pageToken
        if (!token.isNullOrEmpty()) check(seen.add(token))
    } while (!token.isNullOrEmpty())
    return rows
}

private fun Metadata.label(source: Origin): UiText {
    val model = device?.model?.trim()?.take(42).orEmpty()
    val type = UiText(source.title)
    return if (model.isEmpty() || source == Origin.UNKNOWN) type else UiText(R.string.health_device_model, type, model)
}

internal fun SleepSessionRecord.sample(): Sample<WatchSession>? {
    val source = origin(metadata.device?.type, metadata.recordingMethod) ?: return null
    val start = startTime.toEpochMilli()
    val end = endTime.toEpochMilli()
    val phases = stages.map { Stage(it.startTime.toEpochMilli(), it.endTime.toEpochMilli(), it.stage) }
    val asleep = sleepSpans(start, end, phases)
    val id = sessionId(metadata.dataOrigin.packageName, metadata.clientRecordId, metadata.id, start)
    val device = metadata.label(source)
    val label = if (stages.isEmpty()) UiText(R.string.health_no_stages, device) else device
    return Sample(WatchSession(start, end, asleep, source.label, id, label, phases,
        startZoneOffset = startZoneOffset, endZoneOffset = endZoneOffset),
        source, metadata.lastModifiedTime.toEpochMilli())
}

private fun StepsRecord.sample(): Sample<WatchSteps>? {
    val source = origin(metadata.device?.type, metadata.recordingMethod) ?: return null
    if (source == Origin.UNKNOWN || count <= 0) return null
    val activity = WatchSteps(startTime.toEpochMilli(), endTime.toEpochMilli(), count, source.label)
    return Sample(activity, source, metadata.lastModifiedTime.toEpochMilli())
}
