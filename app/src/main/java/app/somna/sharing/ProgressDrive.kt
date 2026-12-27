package app.somna.sharing

import app.somna.sync.awaitDrive
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

internal class ProgressDrive(
    private val token: String,
    private val checkSession: () -> Unit,
    private val client: OkHttpClient = defaultClient,
    private val newFileName: String = "Somna-days.json",
    private val invitationMessage: (String) -> String = { it },
) : ProgressStore {
    private companion object {
        const val FILES = "https://www.googleapis.com/drive/v3/files"
        const val UPLOAD = "https://www.googleapis.com/upload/drive/v3/files"
        const val GRANT = "id,type,role,emailAddress,deleted,permissionDetails(inherited)"
        const val FIELDS = "id,ownedByMe,owners(permissionId,emailAddress),appProperties,permissions($GRANT)," +
            "trashed,sha256Checksum,modifiedTime,mimeType,writersCanShare,size,permissionIds"
        val defaultClient = OkHttpClient.Builder().followRedirects(false)
            .retryOnConnectionFailure(false).callTimeout(40, TimeUnit.SECONDS).build()
        val json = Json { ignoreUnknownKeys = true }
        val mime = "application/json".toMediaType()
    }

    @Serializable
    private data class Page(
        val files: List<SharedFile> = emptyList(),
        val incompleteSearch: Boolean = false,
        val nextPageToken: String? = null,
    )

    @Serializable
    private data class Created(val id: String)

    private fun checkedId(id: String): String {
        if (id.isBlank() || id == "." || id == "..") throw ChangedPermissions()
        return id
    }
    private fun url(id: String) = FILES.toHttpUrl().newBuilder().addPathSegment(checkedId(id))
    private fun JsonObject.body() = toString().toRequestBody(mime)

    private suspend fun <T> send(builder: Request.Builder, read: (Response) -> T): T {
        val request = builder.header("Authorization", "Bearer $token").build()
        return client.newCall(request).awaitDrive(checkSession, read)
    }

    override suspend fun files(): List<SharedFile> {
        var pageToken: String? = null
        val seen = mutableSetOf<String>()
        val files = mutableListOf<SharedFile>()
        do {
            val url = FILES.toHttpUrl().newBuilder()
                .addQueryParameter("spaces", "drive")
                // Readers can still access a file in its owner's trash.
                // Discover it for revocation, never for publication or comparison.
                .addQueryParameter("q", "appProperties has { key='$MARK' and value='$VERSION' }")
                .addQueryParameter("fields", "nextPageToken,incompleteSearch,files($FIELDS)")
                .apply { pageToken?.let { addQueryParameter("pageToken", it) } }
                .build()
            val page = send(Request.Builder().url(url)) { json.decodeFromString<Page>(it.body!!.string()) }
            if (page.incompleteSearch) throw IOException()
            files += page.files
            pageToken = page.nextPageToken
            if (pageToken != null && !seen.add(pageToken)) throw IOException()
        } while (pageToken != null)
        return files.distinctBy { it.id }
    }

    override suspend fun file(id: String): SharedFile {
        val url = url(id).addQueryParameter("fields", FIELDS).build()
        return send(Request.Builder().url(url)) { json.decodeFromString<SharedFile>(it.body!!.string()) }
    }

    override suspend fun create(owner: String): String {
        val body = buildJsonObject {
            put("name", newFileName)
            put("mimeType", "application/json")
            put("writersCanShare", false)
            putJsonObject("appProperties") {
                put(MARK, VERSION)
                put("author", owner)
            }
        }
        return send(Request.Builder().url("$FILES?fields=id").post(body.body())) {
            json.decodeFromString<Created>(it.body!!.string()).id
        }
    }

    override suspend fun invite(file: String, email: String): Grant {
        val url = url(file).addPathSegment("permissions")
            .addQueryParameter("sendNotificationEmail", "true")
            .addQueryParameter("emailMessage", invitationMessage(InviteLink.url(file)))
            .addQueryParameter("fields", GRANT).build()
        val body = buildJsonObject {
            put("type", "user")
            put("role", "reader")
            put("emailAddress", email)
        }
        val grant = send(Request.Builder().url(url).post(body.body())) { json.decodeFromString<Grant>(it.body!!.string()) }
        if (grant.type.isNotEmpty() && grant.role.isNotEmpty() && grant.emailAddress != null) return grant
        // Never resend the invitation when a permission response is incomplete.
        val verify = url(file).addPathSegment("permissions").addPathSegment(checkedId(grant.id))
            .addQueryParameter("fields", GRANT).build()
        return send(Request.Builder().url(verify)) { json.decodeFromString<Grant>(it.body!!.string()) }
            .also { if (it.id != grant.id) throw ChangedPermissions() }
    }

    override suspend fun bind(file: String, reader: String) {
        val body = buildJsonObject { putJsonObject("appProperties") { put("reader", reader) } }
        send(Request.Builder().url(url(file).build()).patch(body.body())) { Unit }
    }

    override suspend fun revoke(file: String, permission: String) {
        val url = url(file).addPathSegment("permissions").addPathSegment(checkedId(permission)).build()
        send(Request.Builder().url(url).delete()) { Unit }
    }

    override suspend fun upload(file: String, bytes: ByteArray) {
        val url = UPLOAD.toHttpUrl().newBuilder().addPathSegment(checkedId(file))
            .addQueryParameter("uploadType", "media").build()
        send(Request.Builder().url(url).patch(bytes.toRequestBody(mime))) { Unit }
    }

    override suspend fun download(file: String): ByteArray {
        val url = url(file).addQueryParameter("alt", "media").build()
        return send(Request.Builder().url(url)) { response ->
            val body = response.body!!
            if (body.contentLength() > MAX_PROGRESS || body.source().request(MAX_PROGRESS + 1L)) {
                throw UnreadableProgress()
            }
            body.bytes()
        }
    }
}
