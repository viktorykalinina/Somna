package app.somna.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.work.Constraints
import androidx.work.NetworkType
import app.somna.R
import app.somna.i18n.UiText
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first

class NetworkUnavailable : IOException()

enum class Route { OFFLINE, ROAMING, READY }

internal fun classify(internet: Boolean, validated: Boolean, nonRoaming: Boolean): Route = when {
    !internet || !validated -> Route.OFFLINE
    !nonRoaming -> Route.ROAMING
    else -> Route.READY
}

private fun NetworkCapabilities?.route(): Route = classify(
    this?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true,
    this?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true,
    this?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING) == true
)

internal fun localAuthority(scheme: String?, authority: String?) =
    scheme == "content" && (authority == "com.android.externalstorage.documents" ||
        authority == "com.android.providers.downloads.documents")

internal suspend fun awaitRoute(routes: StateFlow<Route>, timeout: Long = 8000, read: () -> Route) {
    // WorkManager can dispatch NOT_ROAMING before Android validates the route or
    // grants background network access to this job. Wait for the callback in the
    // same attempt and recheck the live route before allowing any provider I/O.
    when (read()) {
        Route.READY -> return
        Route.ROAMING -> throw NetworkUnavailable()
        Route.OFFLINE -> withTimeoutOrNull(timeout) {
            routes.first { it == Route.READY && read() == Route.READY }
        } ?: throw NetworkUnavailable()
    }
}

private class LostRoute : CancellationException()

// Track changes even if the network becomes eligible again before a slow provider returns.
internal suspend fun <T> guardGeneration(
    generation: StateFlow<Long>, expected: Long, block: suspend () -> T
): T = supervisorScope {
    if (generation.value != expected) throw NetworkUnavailable()
    val work = async(start = CoroutineStart.LAZY) { block() }
    val monitor = launch(start = CoroutineStart.UNDISPATCHED) {
        generation.first { it != expected }
        work.cancel(LostRoute())
    }
    try {
        work.await().also {
            if (generation.value != expected) throw NetworkUnavailable()
        }
    } catch (_: LostRoute) {
        throw NetworkUnavailable()
    } finally {
        monitor.cancel()
    }
}

object SyncNetwork {
    val constraints: Constraints by lazy {
        Constraints.Builder().setRequiredNetworkType(NetworkType.NOT_ROAMING).build()
    }
    private val generation = MutableStateFlow(0L)
    private val status = MutableStateFlow(Route.OFFLINE)
    val state = status.asStateFlow()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun local(uri: Uri): Boolean = localAuthority(uri.scheme, uri.authority)

    @Volatile private var blockedNetwork: Network? = null

    private fun read(context: Context): Route = try {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val active = manager?.activeNetwork
        if (active == null || active == blockedNetwork) Route.OFFLINE
        else manager.getNetworkCapabilities(active).route()
    } catch (_: RuntimeException) {
        Route.OFFLINE
    }

    fun allowed(context: Context): Boolean = read(context) == Route.READY

    fun waiting(context: Context): UiText = when (read(context)) {
        Route.ROAMING -> UiText(R.string.exchange_roaming)
        Route.OFFLINE -> UiText(R.string.exchange_offline)
        Route.READY -> UiText(R.string.exchange_sync_waiting)
    }

    fun requireAllowed(context: Context) {
        if (!allowed(context)) throw NetworkUnavailable()
    }

    suspend fun <T> guarded(context: Context, block: suspend () -> T): T {
        awaitRoute(status) { read(context) }
        val expected = generation.value
        return guardGeneration(generation, expected) {
            requireAllowed(context)
            block()
        }
    }

    // Only the default route matters. A validated non-roaming Wi-Fi network is
    // usable even when an idle SIM is registered abroad.
    fun observe(context: Context, reconnected: () -> Unit) {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return
        status.value = read(context)
        val callback = object : ConnectivityManager.NetworkCallback() {
            private var current: Network? = null
            private var route: Route = Route.OFFLINE
            private var blocked = false
            private fun change(next: Route) {
                val old = status.value
                if (old == next) return
                status.value = next
                if (next != Route.READY) {
                    generation.value++
                } else {
                    scope.launch { if (allowed(context)) reconnected() }
                }
            }
            override fun onAvailable(network: Network) {
                if (current != null && current != network) change(Route.OFFLINE)
                current = network
                blockedNetwork = null
                blocked = false
                route = Route.OFFLINE
            }
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                if (network != current) return
                route = capabilities.route()
                if (!blocked) change(route)
            }
            override fun onLost(network: Network) {
                if (current == network) {
                    current = null
                    change(Route.OFFLINE)
                }
            }
            override fun onBlockedStatusChanged(network: Network, blocked: Boolean) {
                if (network != current) return
                blockedNetwork = if (blocked) network else null
                this.blocked = blocked
                change(if (blocked) Route.OFFLINE else route)
            }
        }
        try {
            manager.registerDefaultNetworkCallback(callback)
        } catch (_: RuntimeException) {
            // WorkManager constraints and per-operation checks still apply.
        }
    }
}
