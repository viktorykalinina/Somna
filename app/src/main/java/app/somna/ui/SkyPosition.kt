package app.somna.ui

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.viewmodel.compose.viewModel
import app.somna.R
import java.time.ZoneId
import kotlin.coroutines.resume
import kotlin.math.round
import kotlinx.coroutines.*

internal const val SKY_PERMISSION = Manifest.permission.ACCESS_COARSE_LOCATION
private const val MAX_AGE_MS = 6 * 60 * 60_000L

// The diagram needs only a rough direction. No Location object, provider
// extras or timestamped coordinate history are retained.
internal fun skyPoint(lat: Double, lon: Double, fix: Long, now: Long, since: Long): MoonLocation? {
    if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
    if (fix <= 0 || fix < since || fix > now || now - fix > MAX_AGE_MS) return null
    return MoonLocation(round(lat * 2) / 2, round(lon * 2) / 2)
}

private fun Location.point(since: Long) =
    skyPoint(latitude, longitude, elapsedRealtimeNanos / 1_000_000L, SystemClock.elapsedRealtime(), since)

internal fun Context.skyAllowed() = checkSelfPermission(SKY_PERMISSION) == PackageManager.PERMISSION_GRANTED

private suspend fun skyLookup(context: Context, since: Long, active: Boolean): MoonLocation? {
    val manager = context.getSystemService(LocationManager::class.java) ?: return null
    if (!manager.isLocationEnabled ||
        context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
        return null
    }
    // Reading a last known location does not activate any location sensors.
    val cached = listOf(LocationManager.PASSIVE_PROVIDER, LocationManager.NETWORK_PROVIDER)
        .mapNotNull { provider ->
            try { manager.getLastKnownLocation(provider) } catch (_: IllegalArgumentException) { null }
        }.maxByOrNull { it.elapsedRealtimeNanos }
    cached?.point(since)?.let { return it }
    if (!active || !manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) return null
    return withTimeoutOrNull(8_000) {
        suspendCancellableCoroutine<MoonLocation?> { continuation ->
            val signal = CancellationSignal()
            continuation.invokeOnCancellation { signal.cancel() }
            if (continuation.isActive) {
                LocationManagerCompat.getCurrentLocation(manager, LocationManager.NETWORK_PROVIDER,
                    signal, ContextCompat.getMainExecutor(context)) { value ->
                    if (continuation.isActive) continuation.resume(value?.point(since))
                }
            }
        }
    }
}

/** Activity memory only. No Context, saved state, database or sync fields. */
internal class SkyPosition : ViewModel() {
    var location by mutableStateOf<MoonLocation?>(null)
        private set
    var visible by mutableStateOf(false)
        private set
    var notice by mutableIntStateOf(0)
        private set
    var requested by mutableStateOf(false)
        private set
    var revision by mutableIntStateOf(0)
        private set
    private var zone = ZoneId.systemDefault()
    private var since = 0L
    private var lastRead: Long? = null

    fun show() { visible = true }

    fun dismiss() {
        visible = false
        requested = false
        notice = 0
    }

    fun permission(granted: Boolean) {
        if (!visible) return
        notice = if (granted) 0 else R.string.sky_denied
        if (!granted) clear()
        requested = granted
    }

    fun clear() {
        requested = false
        lastRead = null
        location = null
    }

    fun changed() {
        val current = ZoneId.systemDefault()
        if (zone != current) {
            since = SystemClock.elapsedRealtime()
            zone = current
        }
        clear()
        revision++
    }

    suspend fun refresh(context: Context) {
        if (zone != ZoneId.systemDefault()) {
            changed()
            return
        }
        if (!context.skyAllowed()) {
            clear()
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (!requested && lastRead?.let { now - it < 60_000 } == true) return
        val active = visible && requested
        val threshold = since
        val point = try {
            withContext(Dispatchers.IO) { skyLookup(context, threshold, active) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: RuntimeException) { null }
        if (threshold != since || !context.skyAllowed()) {
            clear()
        } else {
            lastRead = now
            location = point
            notice = if (active && point == null) R.string.sky_unavailable else 0
        }
        requested = false
    }
}

@Composable
internal fun rememberSkyPosition(): SkyPosition {
    val sky = viewModel<SkyPosition>()
    val context = LocalContext.current.applicationContext
    val state by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    DisposableEffect(context, sky) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = sky.changed()
        }
        val changes = IntentFilter(Intent.ACTION_TIMEZONE_CHANGED).apply {
            addAction(LocationManager.MODE_CHANGED_ACTION)
        }
        ContextCompat.registerReceiver(context, receiver, changes, ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose {
            context.unregisterReceiver(receiver)
            sky.dismiss()
        }
    }
    // Navigation between dates does not trigger another location lookup.
    LaunchedEffect(sky, state, sky.requested, sky.revision) {
        if (state == Lifecycle.State.RESUMED) sky.refresh(context)
        else if (state < Lifecycle.State.STARTED) sky.clear()
    }
    return sky
}
