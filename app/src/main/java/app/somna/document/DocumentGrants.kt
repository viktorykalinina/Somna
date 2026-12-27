package app.somna.document

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.UriPermission
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.sync.Mutex

internal const val READ = Intent.FLAG_GRANT_READ_URI_PERMISSION
internal const val ACCESS = READ or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

internal fun offered(flags: Int, mode: Int): Boolean =
    (flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION) != 0 && (flags and mode) == mode

internal fun unusedModes(held: Int, needed: Int): Int = held and ACCESS and needed.inv()

internal suspend fun retainIfConnected(
    acquire: () -> Unit,
    release: () -> Unit,
    connect: suspend () -> Unit,
) {
    acquire()
    var saved = false
    try {
        connect()
        saved = true
    } finally {
        if (!saved) release()
    }
}

private val UriPermission.modes: Int get() =
    (if (isReadPermission) READ else 0) or (if (isWritePermission) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)

// A provider can present one document in several folders. Its document ID is
// opaque, scoped to the provider and independent of query parameters or path escaping.
internal fun documentKey(authority: String, documentId: String): Pair<String, String> =
    authority.substringAfterLast('@').lowercase() to documentId

internal fun sameDocument(a: Uri, b: Uri): Boolean {
    if (a == b) return true
    if (a.scheme != b.scheme) return false
    return try {
        documentKey(a.authority ?: return false, DocumentsContract.getDocumentId(a)) ==
            documentKey(b.authority ?: return false, DocumentsContract.getDocumentId(b))
    } catch (_: IllegalArgumentException) {
        false
    }
}

internal object DocumentGrants {
    // Both pickers must reserve only after the other one has committed or rolled back.
    val changes = Mutex()

    fun canSelect(context: Context, uri: Uri, flags: Int, mode: Int): Boolean =
        offered(flags, mode) && uri.scheme == ContentResolver.SCHEME_CONTENT &&
            !DocumentsContract.isTreeUri(uri) && DocumentsContract.isDocumentUri(context, uri) &&
            context.contentResolver.persistedUriPermissions.none { sameDocument(it.uri, uri) }

    // A temporary picker grant must not mask a revoked persistent grant. For
    // someone else's report, even a successful read must never require write access.
    fun verify(resolver: ContentResolver, uri: Uri, mode: Int) {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT || uri.pathSegments.firstOrNull() != "document" ||
            resolver.persistedUriPermissions.none { it.uri == uri && it.modes == mode }) {
            throw SecurityException()
        }
    }

    suspend fun persist(resolver: ContentResolver, uri: Uri, mode: Int, connect: suspend () -> Unit) {
        retainIfConnected(
            acquire = { resolver.takePersistableUriPermission(uri, mode) },
            release = { release(resolver, uri, mode) },
        ) {
            verify(resolver, uri, mode)
            connect()
        }
    }

    fun release(resolver: ContentResolver, uri: Uri, mode: Int) {
        if (mode == 0) return
        try {
            resolver.releasePersistableUriPermission(uri, mode)
        } catch (_: SecurityException) {
            // A deleted document or a grant already revoked by the system.
        }
    }

    // Somna uses persistent document grants solely for the diary and daily
    // reports. Recover from a process death between taking a grant and saving
    // the link, or between removing a link and releasing its grant.
    fun reconcile(resolver: ContentResolver, needed: Map<Uri, Int>) {
        for (permission in resolver.persistedUriPermissions) {
            val uri = permission.uri
            if (uri.pathSegments.firstOrNull() != "document") continue
            release(resolver, uri, unusedModes(permission.modes, needed[uri] ?: 0))
        }
    }
}
