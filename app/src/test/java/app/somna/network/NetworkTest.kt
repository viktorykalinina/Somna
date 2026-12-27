package app.somna.network

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test

class NetworkTest {
    @Test fun requiresValidatedInternetOutsideRoaming() {
        assertEquals(Route.OFFLINE, classify(false, false, true))
        assertEquals(Route.OFFLINE, classify(true, false, true))
        assertEquals(Route.ROAMING, classify(true, true, false))
        assertEquals(Route.READY, classify(true, true, true))
    }

    @Test fun workerCanStartBeforeAndroidValidatesTheConnection() = runBlocking {
        val status = MutableStateFlow(Route.OFFLINE)
        val worker = async(start = CoroutineStart.UNDISPATCHED) {
            runCatching { awaitRoute(status, 2000) { status.value } }
        }
        assertFalse(worker.isCompleted)
        status.value = Route.READY
        assertTrue(worker.await().isSuccess)
    }

    @Test fun validationNeverAllowsRoamingOrAStaleReadySignal() = runBlocking {
        val status = MutableStateFlow(Route.READY)
        val stale = runCatching { awaitRoute(status, 30) { Route.OFFLINE } }
        assertTrue(stale.exceptionOrNull() is NetworkUnavailable)
        status.value = Route.ROAMING
        val roaming = runCatching { awaitRoute(status, 30) { status.value } }
        assertTrue(roaming.exceptionOrNull() is NetworkUnavailable)
    }

    @Test fun onlyKnownDeviceProvidersCanBypassNetwork() {
        assertTrue(localAuthority("content", "com.android.externalstorage.documents"))
        assertTrue(localAuthority("content", "com.android.providers.downloads.documents"))
        assertFalse(localAuthority("content", "com.google.android.apps.docs.storage"))
        assertFalse(localAuthority("content", null))
        assertFalse(localAuthority("content", "unknown"))
    }

    @Test fun networkLossStopsWorkEvenIfItImmediatelyReturns() = runBlocking {
        val changes = MutableStateFlow(0L)
        val started = CompletableDeferred<Unit>()
        val result = async {
            runCatching { guardGeneration(changes, 0) { started.complete(Unit); awaitCancellation() } }
        }
        started.await()
        changes.value++
        changes.value++
        assertTrue(withTimeout(2000) { result.await() }.exceptionOrNull() is NetworkUnavailable)
        assertEquals("ok", guardGeneration(changes, 2) { "ok" })
    }

    @Test fun blockedRequestDoesNotReachItsDestination() {
        val route = MutableStateFlow(4L)
        assertThrows(NetworkUnavailable::class.java) {
            runBlocking { guardGeneration(route, 3) { fail("unexpected call") } }
        }
    }
}
