package app.somna.sync

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

internal class DriveError(val code: Int, val rateLimited: Boolean = false) : IOException()

private fun Response.failure(): DriveError {
    // Drive also uses 403 for temporary rate limits. Do not revoke a local
    // sharing binding because of a transient quota response.
    val limited = code == 403 && peekBody(8192L).string().contains("rateLimitExceeded", ignoreCase = true)
    return DriveError(code, limited)
}

// A cancelled network guard must also close an in-flight upload or download.
// Keep the cancellation handler installed until the body has been consumed.
internal suspend fun <T> Call.awaitDrive(
    checkAccess: () -> Unit,
    read: (Response) -> T,
): T {
    currentCoroutineContext().ensureActive()
    checkAccess()
    return suspendCancellableCoroutine { task ->
        task.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                task.resumeWith(Result.failure(e))
            }

            override fun onResponse(call: Call, response: Response) {
                task.resumeWith(runCatching {
                    response.use {
                        task.context.ensureActive()
                        checkAccess()
                        if (!it.isSuccessful) throw it.failure()
                        read(it)
                    }
                })
            }
        })
    }
}

internal class Drive(
    private val token: String,
    private val checkAccount: () -> Unit = {},
    private val client: OkHttpClient = defaultClient,
) : ReplicaStore {
    private companion object {
        const val API = "https://www.googleapis.com/drive/v3"
        const val UPLOAD = "https://www.googleapis.com/upload/drive/v3/files"
        val defaultClient = OkHttpClient.Builder()
            .followRedirects(false)
            .retryOnConnectionFailure(false)
            .callTimeout(90, TimeUnit.SECONDS)
            .build()
        val json = Json { ignoreUnknownKeys = true }
    }

    @Serializable
    private data class About(val user: DriveUser)

    @Serializable
    private data class Page(
        val files: List<DriveFile> = emptyList(),
        val nextPageToken: String? = null,
        val incompleteSearch: Boolean = false,
    )

    private suspend fun <T> execute(builder: Request.Builder, read: (Response) -> T): T {
        val request = builder.header("Authorization", "Bearer $token").build()
        return client.newCall(request).awaitDrive(checkAccount, read)
    }

    override suspend fun owner(): DriveUser {
        val request = Request.Builder().url("$API/about?fields=user(permissionId,emailAddress)")
        return execute(request) { result ->
            json.decodeFromString<About>(result.body!!.string()).user.also {
                if (it.permissionId.isBlank() || it.emailAddress.isBlank()) throw AccountMismatch()
            }
        }
    }

    override suspend fun files(): List<DriveFile> {
        val files = mutableListOf<DriveFile>()
        val seenTokens = mutableSetOf<String>()
        var next: String? = null
        do {
            val url = "$API/files".toHttpUrl().newBuilder()
                .addQueryParameter("spaces", "appDataFolder")
                .addQueryParameter("q", "name contains 'somna-v1-' and trashed = false")
                .addQueryParameter("fields", "nextPageToken,incompleteSearch,files(id,name,sha256Checksum)")
                .apply { next?.let { addQueryParameter("pageToken", it) } }
                .build()
            val page = execute(Request.Builder().url(url)) { json.decodeFromString<Page>(it.body!!.string()) }
            if (page.incompleteSearch) throw IOException()
            files += page.files.filter { it.name.startsWith("somna-v1-") && it.name.endsWith(".json.gz") }
            next = page.nextPageToken
            if (next != null && !seenTokens.add(next)) throw IOException()
        } while (next != null)
        return files
    }

    override suspend fun download(file: DriveFile): String {
        val url = "$API/files".toHttpUrl().newBuilder()
            .addPathSegment(file.id).addQueryParameter("alt", "media").build()
        return execute(Request.Builder().url(url)) { decompress(it.body!!.byteStream()) }
    }

    override suspend fun upload(id: String?, name: String, content: ByteArray) {
        val url = UPLOAD.toHttpUrl().newBuilder()
            .apply { if (id != null) addPathSegment(id) }
            .addQueryParameter("uploadType", "resumable")
            .build()
        val metadata = buildJsonObject {
            if (id == null) {
                put("name", name)
                put("parents", JsonArray(listOf(JsonPrimitive("appDataFolder"))))
            }
            put("mimeType", "application/gzip")
        }
        val method = if (id == null) "POST" else "PATCH"
        val init = Request.Builder().url(url)
            .method(method, metadata.toString().toRequestBody("application/json".toMediaType()))
            .header("X-Upload-Content-Type", "application/gzip")
            .header("X-Upload-Content-Length", content.size.toString())
        val session = execute(init) { it.header("Location")?.toHttpUrlOrNull() } ?: throw IOException()
        // Never send an access token to an untrusted redirect or session URL.
        val path = session.encodedPath
        if (!session.isHttps || session.host != url.host || session.port != url.port ||
            session.username.isNotEmpty() || session.password.isNotEmpty() || session.fragment != null ||
            (path != url.encodedPath && path != UPLOAD.toHttpUrl().encodedPath) ||
            session.queryParameter("upload_id").isNullOrBlank()
        ) throw IOException()
        val put = Request.Builder().url(session).put(content.toRequestBody("application/gzip".toMediaType()))
        execute(put) { Unit }
    }
}
