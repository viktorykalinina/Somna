package app.somna.sharing

import app.somna.sync.AccountMismatch
import app.somna.sync.Drive
import app.somna.sync.DriveError
import app.somna.sync.DriveUser
import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class ProgressDriveTest {
    private var selected = true
    private val calls = mutableListOf<Request>()

    private fun client(answer: (Request) -> String): OkHttpClient =
        OkHttpClient.Builder().addInterceptor {
            val req = it.request()
            calls += req
            assertEquals("www.googleapis.com", req.url.host)
            assertEquals("Bearer fake", req.header("Authorization"))
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(answer(req).toResponseBody()).build()
        }.build()

    private fun fake(answer: (Request) -> String) =
        ProgressDrive("fake", { if (!selected) throw AccountMismatch() }, client(answer))

    private fun Request.payload() = Buffer().also { body!!.writeTo(it) }.readUtf8()

    @Test
    fun emailGrantCreatesAnEmptyPrivateFileThenUploadsOnlyAfterBinding() = runBlocking {
        val sender = DriveUser("100", "sender@example.invalid")
        val recipient = "reader@example.invalid"
        val grant = """{"id":"200","type":"user","role":"reader","emailAddress":"$recipient"}"""
        var invited = false
        var bound = false
        var uploaded = false
        val drive = fake { request ->
            when (request.method to request.url.encodedPath) {
                "GET" to "/drive/v3/files" -> """{"files":[]}"""
                "POST" to "/drive/v3/files" -> {
                    assertTrue(request.payload().contains(""""writersCanShare":false"""))
                    assertFalse(request.payload().contains("days\":{"))
                    """{"id":"summary"}"""
                }
                "GET" to "/drive/v3/files/summary" -> {
                    val binding = if (bound) ""","reader":"200"""" else ""
                    val grants = if (invited) ",$grant" else ""
                    """{"id":"summary","ownedByMe":true,"writersCanShare":false,"mimeType":"application/json",
                       "size":"0","owners":[{"permissionId":"100","emailAddress":"${sender.emailAddress}"}],
                       "appProperties":{"author":"100","somnaDaily":"1"$binding},
                       "permissions":[{"id":"100","type":"user","role":"owner"}$grants]}"""
                }
                "POST" to "/drive/v3/files/summary/permissions" -> {
                    assertFalse(invited || bound || uploaded)
                    assertEquals("true", request.url.queryParameter("sendNotificationEmail"))
                    assertEquals(InviteLink.url("summary"), request.url.queryParameter("emailMessage"))
                    invited = true
                    grant
                }
                "PATCH" to "/drive/v3/files/summary" -> {
                    assertTrue(invited && !uploaded)
                    assertEquals("""{"appProperties":{"reader":"200"}}""", request.payload())
                    bound = true
                    ""
                }
                "PATCH" to "/upload/drive/v3/files/summary" -> {
                    assertTrue(bound && invited)
                    assertEquals("""{"version":1,"days":{"2026-01-01":1}}""", request.payload())
                    uploaded = true
                    ""
                }
                else -> error("Unexpected request")
            }
        }
        val exchange = ProgressExchange(drive, sender)
        val binding = exchange.grant(recipient)
        assertTrue(invited && bound && !uploaded)
        exchange.publish(mapOf(binding), mapOf("2026-01-01" to 1L), mapOf(binding.first to recipient))
        assertTrue(uploaded)
    }

    @Test
    fun invitationEmailsOnlyTheNamedReaderWithAnAppLinkAndNoSleepData() = runBlocking {
        val drive = fake { request ->
            when (request.method) {
                "POST" -> {
                    assertEquals("true", request.url.queryParameter("sendNotificationEmail"))
                    val message = request.url.queryParameter("emailMessage")
                    assertEquals(InviteLink.url("totals"), message)
                    assertEquals("totals", InviteLink.parse(checkNotNull(message)))
                    assertEquals("""{"type":"user","role":"reader","emailAddress":"two@example.invalid"}""", request.payload())
                    """{"id":"2","type":"user","role":"reader","emailAddress":"two@example.invalid"}"""
                }
                "DELETE" -> {
                    assertEquals("/drive/v3/files/totals/permissions/2", request.url.encodedPath)
                    ""
                }
                else -> error("Unexpected request")
            }
        }
        val reader = drive.invite("totals", "two@example.invalid")
        drive.revoke("totals", reader.id)
        assertEquals(2, calls.size)
    }

    @Test
    fun partialInviteResponseIsCheckedWithoutSendingAnotherEmail() = runBlocking {
        val drive = fake { request ->
            when (request.method) {
                "POST" -> """{"id":"2"}"""
                "GET" -> {
                    assertEquals("/drive/v3/files/totals/permissions/2", request.url.encodedPath)
                    assertNull(request.url.queryParameter("emailMessage"))
                    """{"id":"2","type":"user","role":"reader","emailAddress":"two@example.invalid"}"""
                }
                else -> error("Unexpected request")
            }
        }
        assertTrue(drive.invite("totals", "two@example.invalid").reader)
        assertEquals(listOf("POST", "GET"), calls.map { it.method })
    }

    @Test
    fun pickerMustReturnTheInvitedFileAndTheSameAccount() {
        assertEquals(setOf("a", "b"), pickedIds("a, b,a"))
        assertTrue(matchesInvitation(null, pickedIds("a,b")))
        assertTrue(matchesInvitation("a", pickedIds("a")))
        assertFalse(matchesInvitation("a", pickedIds("b")))
        assertFalse(matchesInvitation("a", pickedIds("a,b")))
        assertFalse(matchesInvitation("a", pickedIds("a,..")))
        assertFalse(matchesInvitation("a", pickedIds(null)))
        verifySharingOwner("one", null, "one")
        assertThrows(AccountMismatch::class.java) { verifySharingOwner("one", "two", "one") }
    }

    @Test
    fun discoveryExcludesPrivateDriveDataAndHandlesPagination() = runBlocking {
        val drive = fake {
            assertEquals("drive", it.url.queryParameter("spaces"))
            assertTrue(it.url.queryParameter("q")!!.contains("somnaDaily"))
            assertFalse(it.url.queryParameter("q")!!.contains("trashed=false"))
            assertTrue(it.url.queryParameter("fields")!!.contains("writersCanShare"))
            assertTrue(it.url.queryParameter("fields")!!.contains("permissionDetails(inherited)"))
            if (it.url.queryParameter("pageToken") == null) """{"nextPageToken":"second","files":[]}"""
            else """{"files":[{"id":"2","appProperties":{"somnaDaily":"1"}}]}"""
        }
        assertEquals("2", drive.files().single().id)
        assertEquals(2, calls.size)
    }

    @Test
    fun hiddenOwnerEmailDoesNotBlockOtherFilesOnThePage() = runBlocking {
        val hidden = """{"id":"hidden","owners":[{"permissionId":"100"}],"mimeType":"application/json",
            "appProperties":{"somnaDaily":"1","author":"100","reader":"200"}}"""
        val visible = """{"id":"visible","owners":[{"permissionId":"300","emailAddress":"owner@example.invalid"}],
            "mimeType":"application/json","appProperties":{"somnaDaily":"1","author":"300","reader":"200"}}"""
        val drive = fake { request ->
            when (request.url.encodedPath) {
                "/drive/v3/files" -> """{"files":[$hidden,$visible]}"""
                "/drive/v3/files/visible" -> if (request.url.queryParameter("alt") == "media")
                    """{"version":1,"days":{"2026-05-19":120000}}""" else visible
                else -> error("The hidden owner's file must not be read")
            }
        }
        val listed = drive.files()
        assertNull(listed.first().author())
        val reader = ProgressExchange(drive, DriveUser("200", "reader@example.invalid"))
        assertEquals(listOf(Person("300", "owner@example.invalid", mapOf("2026-05-19" to 120000L))), reader.people(listed))
        assertEquals(3, calls.size)
    }

    @Test
    fun activeAccountStillRequiresAnEmail() {
        val drive = Drive("fake", client = client { """{"user":{"permissionId":"100"}}""" })
        assertThrows(AccountMismatch::class.java) { runBlocking { drive.owner() } }
    }

    @Test
    fun partialSearchOrLoopCannotConfirmAbsenceOfPermissions() {
        for (response in listOf("""{"incompleteSearch":true}""", """{"nextPageToken":"same"}""")) {
            val drive = fake { response }
            assertThrows(IOException::class.java) { runBlocking { drive.files() } }
        }
        assertEquals(3, calls.size)
    }

    @Test
    fun invalidIdentifiersCannotAlterRequestPath() {
        val drive = fake { error("No HTTP expected") }
        for (id in listOf("", " ", ".", "..")) {
            assertThrows(ChangedPermissions::class.java) { runBlocking { drive.revoke("totals", id) } }
            assertThrows(ChangedPermissions::class.java) { runBlocking { drive.file(id) } }
            assertThrows(ChangedPermissions::class.java) { runBlocking { drive.upload(id, byteArrayOf()) } }
        }
        assertTrue(calls.isEmpty())
    }

    @Test
    fun rateLimitDoesNotLookLikeLostPermission() {
        val client = OkHttpClient.Builder().addInterceptor {
            Response.Builder().request(it.request()).protocol(Protocol.HTTP_1_1)
                .code(403).message("Forbidden")
                .body("""{"error":{"errors":[{"reason":"userRateLimitExceeded"}]}}""".toResponseBody()).build()
        }.build()
        val drive = ProgressDrive("fake", {}, client)
        val error = assertThrows(DriveError::class.java) {
            runBlocking { drive.file("test") }
        }
        assertTrue(error.rateLimited)
    }

    @Test
    fun accountSwitchBlocksPendingCallsBeforeNetwork() {
        val drive = fake { error("No HTTP expected") }
        selected = false
        assertThrows(AccountMismatch::class.java) {
            runBlocking { drive.upload("totals", progressBytes(emptyMap())) }
        }
        assertThrows(AccountMismatch::class.java) { runBlocking { drive.invite("totals", "a@example.invalid") } }
        assertThrows(AccountMismatch::class.java) { runBlocking { drive.revoke("totals", "reader") } }
        assertTrue(calls.isEmpty())
    }
}
