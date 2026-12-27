package app.somna.sync

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

// An interceptor answers every call before OkHttp reaches the network.
class DriveTest {
    private val requests = mutableListOf<Request>()

    private fun drive(respond: (Request) -> Response.Builder): Drive {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            assertEquals("Bearer test", request.header("Authorization"))
            assertEquals("www.googleapis.com", request.url.host)
            respond(request).request(request).build()
        }.build()
        return Drive("test", client = client)
    }

    private fun answer(body: String = "{}") = Response.Builder()
        .protocol(Protocol.HTTP_1_1).code(200).message("OK").body(body.toResponseBody())

    @Test
    fun aBlockedRoutePreventsAllRequestsAndAChangedRouteStopsTheUpload() {
        var allowed = false
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            requests += chain.request()
            allowed = false
            answer().header("Location", "https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable&upload_id=session")
                .request(chain.request()).build()
        }.build()
        val drive = Drive("test", { if (!allowed) throw IOException("blocked") }, client)
        assertThrows(IOException::class.java) { runBlocking { drive.owner() } }
        assertTrue(requests.isEmpty())
        allowed = true
        assertThrows(IOException::class.java) { runBlocking { drive.upload(null, "file", byteArrayOf(1)) } }
        assertEquals(listOf("POST"), requests.map { it.method })
    }

    @Test
    fun networkGuardCancellationClosesAnActiveCall() = runBlocking {
        val started = CompletableDeferred<Call>()
        val finish = CountDownLatch(1)
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            started.complete(chain.call())
            finish.await(5, TimeUnit.SECONDS)
            answer().request(chain.request()).build()
        }.build()
        val transfer = launch { Drive("test", client = client).files() }
        try {
            val call = withTimeout(5000) { started.await() }
            transfer.cancelAndJoin()
            assertTrue(call.isCanceled())
        } finally {
            finish.countDown()
        }
    }

    @Test
    fun identifiesOwnerAndReadsAllPages() = runBlocking {
        val drive = drive { request ->
            if (request.url.encodedPath.endsWith("about")) {
                answer("""{"user":{"permissionId":"1","emailAddress":"user@example.invalid"}}""")
            } else {
                assertEquals("appDataFolder", request.url.queryParameter("spaces"))
                if (request.url.queryParameter("pageToken") == null) {
                    answer("""{"nextPageToken":"a/b+","files":[{"name":"unrelated","id":"0"}]}""")
                } else {
                    assertEquals("a/b+", request.url.queryParameter("pageToken"))
                    answer("""{"files":[{"id":"1","name":"somna-v1-abc.json.gz"}]}""")
                }
            }
        }
        assertEquals("1", drive.owner().permissionId)
        assertEquals("1", drive.files().single().id)
        assertEquals(3, requests.size)
    }

    @Test
    fun createsInAppDataAndUsesPatchForUpdates() = runBlocking {
        val drive = drive { request ->
            if (request.method == "PUT") {
                val content = Buffer().also { request.body!!.writeTo(it) }
                assertEquals("дневник", decompress(content.inputStream()))
                answer()
            } else {
                assertEquals("resumable", request.url.queryParameter("uploadType"))
                val metadata = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
                assertEquals(request.method == "POST", metadata.contains("appDataFolder"))
                answer().header("Location", "https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable&upload_id=session")
            }
        }
        drive.upload(null, "somna-v1-new.json.gz", compress("дневник"))
        drive.upload("record", "somna-v1-new.json.gz", compress("дневник"))
        assertEquals(listOf("POST", "PUT", "PATCH", "PUT"), requests.map { it.method })
        assertTrue(requests[2].url.encodedPath.endsWith("/files/record"))
    }

    @Test
    fun untrustedUploadSessionIsRejectedBeforeSendingBytes() {
        val drive = drive { answer().header("Location", "https://www.googleapis.com.example.invalid/") }
        assertThrows(IOException::class.java) {
            runBlocking { drive.upload(null, "somna-v1-new.json.gz", byteArrayOf(1)) }
        }
        assertEquals(1, requests.size)
    }

    @Test
    fun onlyDriveUploadSessionsReceiveDiaryData() {
        val path = "/upload/drive/v3/files?upload_id=session"
        for (location in listOf(
            "https://storage.googleapis.com$path",
            "https://www.googleapis.com:444$path",
            "http://www.googleapis.com$path",
            "https://name@www.googleapis.com$path",
            "https://www.googleapis.com$path#ref",
            "https://www.googleapis.com/upload/drive/v3/files",
            "https://www.googleapis.com/other?upload_id=session"
        )) {
            requests.clear()
            val drive = drive { answer().header("Location", location) }
            assertThrows(IOException::class.java) {
                runBlocking { drive.upload(null, "test", byteArrayOf(1)) }
            }
            assertEquals(listOf("POST"), requests.map { it.method })
        }
    }

    @Test
    fun repeatedPageTokenStopsTheTransfer() {
        val drive = drive { answer("""{"nextPageToken":"repeated"}""") }
        assertThrows(IOException::class.java) { runBlocking { drive.files() } }
        assertEquals(2, requests.size)
    }

    @Test
    fun incompleteSearchAndServerErrorsNeverLookLikeAnEmptyDrive() {
        val incomplete = drive { answer("""{"incompleteSearch":true}""") }
        assertThrows(IOException::class.java) { runBlocking { incomplete.files() } }
        val failed = drive { answer().code(503) }
        val error = assertThrows(DriveError::class.java) { runBlocking { failed.files() } }
        assertEquals(503, error.code)
    }
}
