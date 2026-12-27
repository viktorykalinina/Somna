package app.somna.sharing

import app.somna.sync.DriveError
import app.somna.sync.DriveUser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class ProgressExchangeTest {
    private val owner = DriveUser("100", "one@example.invalid")
    private val reader = DriveUser("200", "two@example.invalid")
    private val other = DriveUser("300", "three@example.invalid")
    private val days = mapOf("2026-05-19" to 0L, "2026-05-20" to 28800000L)

    private inner class Fake : ProgressStore {
        val metadata = mutableMapOf<String, SharedFile>()
        val data = mutableMapOf<String, ByteArray>()
        val downloads = mutableListOf<String>()
        var unauthorized = false
        var revokedFile = ""
        var hidden = emptySet<String>()
        var skipRevoke = false
        var declaredSize: String? = "0"
        var createdBytes = byteArrayOf()
        var invitations = 0
        var afterBind: (SharedFile) -> SharedFile = { it }
        var afterUpload: (SharedFile) -> SharedFile = { it }
        override suspend fun files() = metadata.values.filterNot { it.id in hidden }
        override suspend fun file(id: String) = metadata[id] ?: throw DriveError(404)
        override suspend fun create(owner: String): String {
            val file = metadata.size.toString()
            metadata[file] = SharedFile(file, true, listOf(this@ProgressExchangeTest.owner),
                mapOf("author" to owner, MARK to VERSION), listOf(Grant(owner, "user", "owner")),
                mimeType = "application/json", writersCanShare = false, size = declaredSize)
            return file
        }
        override suspend fun invite(file: String, email: String): Grant {
            invitations++
            val target = if (email == reader.emailAddress) reader else other
            val grant = Grant(target.permissionId, "user", "reader", email)
            val f = file(file)
            metadata[file] = f.copy(permissions = f.permissions + grant)
            return grant
        }
        override suspend fun bind(file: String, reader: String) {
            val f = file(file)
            metadata[file] = afterBind(f.copy(appProperties = f.appProperties + ("reader" to reader)))
        }
        override suspend fun revoke(file: String, permission: String) {
            if (skipRevoke) return
            val f = file(file)
            metadata[file] = f.copy(permissions = f.permissions.filterNot { it.id == permission })
        }
        override suspend fun upload(file: String, bytes: ByteArray) {
            if (unauthorized) throw DriveError(401)
            data[file] = bytes
            metadata[file] = afterUpload(file(file).copy(size = bytes.size.toString()))
        }
        override suspend fun download(file: String): ByteArray {
            downloads += file
            if (file == revokedFile) throw DriveError(403)
            return data[file] ?: createdBytes
        }
    }

    private val drive = Fake()
    private val exchange = ProgressExchange(drive, owner)

    @Test
    fun absentSizeRequiresProofOfEmptyContentBeforeTheInvitation() {
        drive.declaredSize = null
        drive.createdBytes = byteArrayOf(1)
        assertThrows(ChangedPermissions::class.java) { runBlocking { exchange.grant(reader.emailAddress) } }
        assertEquals(0, drive.invitations)
        drive.createdBytes = byteArrayOf()
        val binding = runBlocking { exchange.grant(reader.emailAddress) }
        assertEquals(1, drive.invitations)
        assertEquals(binding.first, exchange.recipients(drive.metadata.values.toList(), mapOf(binding)).single().invitation)
    }

    @Test
    fun invitationUsesTheSelectedIdEvenBeforeDriveIndexesTheFile() = runBlocking {
        val a = exchange.grant(reader.emailAddress)
        val b = exchange.grant(other.emailAddress)
        exchange.publish(mapOf(a, b), days)
        drive.metadata.replaceAll { _, file -> file.copy(ownedByMe = false) }
        drive.hidden = setOf(a.first, b.first)
        val incoming = ProgressExchange(drive, reader)
        assertTrue(drive.files().isEmpty())
        val selected = incoming.selectedFiles(setOf(a.first, b.first, "unavailable"))
        assertEquals(listOf(a.first), selected.map { it.id })
        assertEquals(days, incoming.people(selected).single().totals)
        assertEquals(listOf(a.first), drive.downloads)
    }

    @Test
    fun firstPickerResultDoesNotBindAnOwnerOrTheWrongReader() = runBlocking {
        val file = exchange.grant(reader.emailAddress).first
        val original = drive.file(file)
        val inbound = ProgressExchange(drive, reader)
        var connections = 0
        val bind: (Set<String>) -> Unit = { connections++ }
        assertFalse(verifyFirstInvitation(exchange, setOf(file), bind))
        drive.metadata[file] = original.copy(ownedByMe = false)
        assertFalse(verifyFirstInvitation(ProgressExchange(drive, other), setOf(file), bind))
        assertFalse(verifyFirstInvitation(inbound, setOf("missing"), bind))
        drive.metadata[file] = original.copy(ownedByMe = false, appProperties = emptyMap())
        assertFalse(verifyFirstInvitation(inbound, setOf(file), bind))
        drive.metadata[file] = original.copy(ownedByMe = false, owners = listOf(owner.copy(emailAddress = "")))
        assertFalse(verifyFirstInvitation(inbound, setOf(file), bind))
        drive.metadata[file] = original.copy(ownedByMe = false, permissions = original.permissions.map {
            if (it.id == reader.permissionId) it.copy(role = "writer") else it
        })
        assertFalse(verifyFirstInvitation(inbound, setOf(file), bind))
        assertEquals(0, connections)
        assertTrue(drive.downloads.isEmpty())
    }

    @Test
    fun firstInvitationChecksTheExactReaderBeforeBindingAndReadingTotals() = runBlocking {
        val file = exchange.grant(reader.emailAddress).first
        val otherFile = exchange.grant(other.emailAddress).first
        drive.metadata.replaceAll { _, record -> record.copy(ownedByMe = false, permissions = emptyList()) }
        drive.hidden = setOf(file, otherFile)
        val accepted = mutableListOf<Set<String>>()
        val inbound = ProgressExchange(drive, reader)
        assertTrue(verifyFirstInvitation(inbound, setOf(file, otherFile, "missing")) { ids -> accepted += ids })
        assertEquals(listOf(setOf(file)), accepted)
        assertTrue(drive.downloads.isEmpty())
    }

    @Test
    fun interruptedRevocationStaysPausedUntilExplicitConfirmation() {
        val before = Publication(mapOf("a" to reader.permissionId, "b" to other.permissionId))
        val paused = before.pause(reader.permissionId, reader.emailAddress)
        assertEquals(mapOf("b" to other.permissionId), paused.enabled)
        val visible = paused.visible(listOf(Recipient(reader.permissionId, reader.emailAddress, true)))
        assertTrue(visible.single().revocationPending)
        assertFalse(visible.single().updating)
        assertEquals(visible, paused.visible(emptyList()))
        assertThrows(PendingRevocation::class.java) { paused.allow("a" to reader.permissionId, reader.emailAddress) }
        val restored = Json.decodeFromString<Publication>(Json.encodeToString(paused))
        assertEquals(setOf("a"), restored.pausedFiles[reader.permissionId])
        assertThrows(PendingRevocation::class.java) { restored.allow("x" to "999", reader.emailAddress.uppercase()) }
        val confirmed = restored.confirmed(reader.permissionId)
        assertTrue(confirmed.visible(emptyList()).isEmpty())
        assertTrue(confirmed.pausedFiles.isEmpty())
        assertFalse(reader.permissionId in confirmed.enabled.values)
    }

    @Test
    fun pausingDuringAnUploadCancelsOnlyThatTransfer() = runBlocking {
        val guard = UploadGuard()
        val started = CompletableDeferred<Unit>()
        var allowed = true
        var sentOther = false
        val worker = launch {
            guard.send(reader.permissionId, { allowed }) {
                started.complete(Unit)
                awaitCancellation()
            }
            guard.send(other.permissionId, { true }) { sentOther = true }
        }
        started.await()
        guard.stop(other.permissionId)
        assertTrue(worker.isActive)
        allowed = false
        guard.stop(reader.permissionId)
        worker.join()
        assertTrue(sentOther)
    }

    @Test
    fun changedEmailOrReassignedGoogleAccountNeedsFreshConsent() {
        drive.afterBind = { f ->
            f.copy(permissions = f.permissions.map { if (it.reader) it.copy(emailAddress = other.emailAddress) else it })
        }
        assertThrows(ChangedPermissions::class.java) { runBlocking { exchange.grant(reader.emailAddress) } }
        assertThrows(ChangedPermissions::class.java) {
            runBlocking { exchange.grant(other.emailAddress, expectedReader = other.permissionId) }
        }
        assertEquals(1, drive.metadata.size)
        assertTrue(drive.data.isEmpty())
    }

    @Test
    fun changedAddressStopsAnAlreadyBoundPublication() = runBlocking {
        val binding = exchange.grant(reader.emailAddress)
        val state = Publication().allow(binding, reader.emailAddress)
        assertEquals(reader.emailAddress, state.visible(emptyList()).single().email)
        val f = drive.file(binding.first)
        drive.metadata[f.id] = f.copy(permissions = f.permissions.map {
            if (it.reader) it.copy(emailAddress = other.emailAddress) else it
        })
        assertEquals(setOf(f.id), exchange.publish(state.enabled, days, state.addresses))
        assertTrue(drive.data.isEmpty())
    }

    @Test
    fun revokeFindsATrashedFileWithAnElevatedRoleEvenIfListingIsStale() = runBlocking {
        val binding = exchange.grant(reader.emailAddress)
        val f = drive.file(binding.first)
        val elevated = f.copy(trashed = true, permissions = f.permissions.map {
            if (it.reader) it.copy(role = "writer") else it
        })
        drive.metadata[f.id] = elevated
        val recipient = exchange.recipients(drive.files(), mapOf(binding)).single()
        assertFalse(recipient.updating)
        drive.hidden = setOf(f.id)
        exchange.revoke(recipient.id, recipient.fileIds)
        assertTrue(drive.file(f.id).permissions.none { it.id == reader.permissionId })
    }

    @Test
    fun revokeIsUnconfirmedIfGrantRemainsOrAccessIsNotVerifiable() {
        val binding = runBlocking { exchange.grant(reader.emailAddress) }
        val f = drive.metadata.getValue(binding.first)
        drive.skipRevoke = true
        assertThrows(ChangedPermissions::class.java) { runBlocking { exchange.revoke(binding.second) } }
        drive.skipRevoke = false
        for (unsafe in listOf(
            f.copy(permissions = f.permissions + Grant("all", "anyone", "reader")),
            f.copy(permissions = f.permissions + Grant("group", "group", "reader")),
            f.copy(permissions = emptyList()), f.copy(ownedByMe = false), f.copy(id = "different"),
        )) {
            drive.metadata[f.id] = unsafe
            assertThrows(ChangedPermissions::class.java) {
                runBlocking { exchange.revoke(binding.second, setOf(f.id)) }
            }
        }
    }

    @Test
    fun revokingADifferentOwnerOrUnrelatedFileNeverChangesItsPermissions() {
        val binding = runBlocking { exchange.grant(reader.emailAddress) }
        val file = drive.metadata.getValue(binding.first)
        for (unsafe in listOf(file.copy(owners = listOf(other)), file.copy(appProperties = emptyMap()))) {
            drive.metadata[file.id] = unsafe
            assertThrows(ChangedPermissions::class.java) {
                runBlocking { exchange.revoke(binding.second, setOf(file.id)) }
            }
            assertEquals(unsafe, drive.metadata[file.id])
        }
    }

    @Test
    fun oneMissingFileDoesNotPreventRemovalFromTheOtherFile() {
        val binding = runBlocking { exchange.grant(reader.emailAddress) }
        assertThrows(ChangedPermissions::class.java) {
            runBlocking { exchange.revoke(reader.permissionId, setOf("missing", binding.first)) }
        }
        assertTrue(drive.metadata.getValue(binding.first).permissions.none { it.id == reader.permissionId })
    }

    @Test
    fun reassignedEmailDoesNotRevokeADifferentAccountOrReportSuccess() {
        val binding = runBlocking { exchange.grant(reader.emailAddress) }
        val file = drive.metadata.getValue(binding.first)
        val changed = file.copy(permissions = file.permissions.map {
            if (it.reader) it.copy(id = other.permissionId) else it
        })
        drive.metadata[file.id] = changed
        assertThrows(ChangedPermissions::class.java) {
            runBlocking { exchange.revoke(binding.second, setOf(file.id), reader.emailAddress) }
        }
        assertEquals(changed, drive.metadata[file.id])
    }

    @Test
    fun anAlreadyScheduledWriteRespectsANewerLocalPause() = runBlocking {
        val a = exchange.grant(reader.emailAddress)
        val b = exchange.grant(other.emailAddress)
        exchange.publish(mapOf(a, b), days) { _, id -> id != reader.permissionId }
        assertEquals(setOf(b.first), drive.data.keys)
    }

    @Test
    fun sendsOnlyValidatedDailyTotalsAndPreservesZeroDays() {
        val data = progressBytes(days)
        assertEquals("""{"version":1,"days":{"2026-05-19":0,"2026-05-20":28800000}}""", data.decodeToString())
        assertEquals(days, readProgress(data))
        assertThrows(IllegalArgumentException::class.java) {
            readProgress("""{"version":1,"days":{},"spans":[]}""".toByteArray())
        }
        assertThrows(IllegalArgumentException::class.java) { progressBytes(mapOf("2026-02-30" to 0L)) }
        assertThrows(IllegalArgumentException::class.java) { progressBytes(mapOf("2026-05-20" to -1L)) }
        assertThrows(IllegalArgumentException::class.java) { readProgress(ByteArray(MAX_PROGRESS + 1)) }
    }

    @Test
    fun rejectsSelfAndMultipleAddressesBeforeCreatingAnything() {
        for (address in listOf(owner.emailAddress.uppercase(), "a@b.c, d@e.f", "nobody")) {
            assertThrows(InvalidAddress::class.java) { runBlocking { exchange.grant(address) } }
        }
        assertTrue(drive.metadata.isEmpty())
    }

    @Test
    fun distinctReadOnlyFilesAndNoPublishingByDefault() = runBlocking {
        val a = exchange.grant(reader.emailAddress)
        val b = exchange.grant(other.emailAddress)
        assertEquals(a, exchange.grant(reader.emailAddress))
        assertEquals(2, drive.invitations)
        assertNotEquals(a.first, b.first)
        assertEquals(2, drive.files().size)
        assertTrue(drive.files().all { it.permissions.size == 2 })
        exchange.publish(emptyMap(), days)
        assertTrue(drive.data.isEmpty())
        exchange.publish(mapOf(a), days)
        assertEquals(setOf(a.first), drive.data.keys)
        val recipients = exchange.recipients(drive.files(), mapOf(a))
        assertEquals(setOf("200"), recipients.filter { it.updating }.map { it.id }.toSet())
    }

    @Test
    fun revokeStopsEvenAStalePhoneAndKeepsOtherRecipient() = runBlocking {
        val a = exchange.grant(reader.emailAddress)
        val b = exchange.grant(other.emailAddress)
        exchange.revoke(a.second)
        assertEquals(setOf(a.first), exchange.publish(mapOf(a, b), days))
        assertEquals(setOf(b.first), drive.data.keys)
        assertEquals(other.permissionId, exchange.recipients(drive.files(), mapOf(a, b)).single().id)
    }

    @Test
    fun unexpectedAudienceOrOwnerPreventsUpload() = runBlocking {
        val a = exchange.grant(reader.emailAddress)
        val initial = drive.file(a.first)
        val cases = listOf(
            initial.copy(permissions = initial.permissions + Grant("extra", "anyone", "reader")),
            initial.copy(owners = listOf(other)),
            initial.copy(permissions = initial.permissions.map { if (it.reader) it.copy(role = "writer") else it }),
            initial.copy(appProperties = emptyMap()),
            initial.copy(trashed = true),
            initial.copy(mimeType = "text/plain"),
            initial.copy(writersCanShare = true),
            initial.copy(writersCanShare = null),
            initial.copy(permissionIds = listOf(owner.permissionId, reader.permissionId, other.permissionId)),
            initial.copy(permissions = initial.permissions.map {
                if (it.reader) it.copy(permissionDetails = listOf(PermissionDetail(true))) else it
            }),
        )
        for (change in cases) {
            drive.metadata[a.first] = change
            assertEquals(setOf(a.first), exchange.publish(mapOf(a), days))
        }
        assertTrue(drive.data.isEmpty())
    }

    @Test
    fun changedPermissionsDuringUploadDisableFurtherPublication() = runBlocking {
        val binding = exchange.grant(reader.emailAddress)
        drive.afterUpload = { it.copy(writersCanShare = true) }
        val disabled = mutableSetOf<String>()
        exchange.publish(mapOf(binding), days, onDisabled = { disabled += it })
        assertEquals(setOf(binding.first), disabled)
    }

    @Test
    fun earlierDisabledFileStaysDisabledEvenWhenAnotherUploadFails() {
        val a = runBlocking { exchange.grant(reader.emailAddress) }
        val b = runBlocking { exchange.grant(other.emailAddress) }
        drive.metadata[a.first] = drive.metadata.getValue(a.first).copy(trashed = true)
        drive.unauthorized = true
        val disabled = mutableSetOf<String>()
        assertThrows(DriveError::class.java) {
            runBlocking { exchange.publish(mapOf(a, b), days, onDisabled = { disabled += it }) }
        }
        assertEquals(setOf(a.first), disabled)
    }

    @Test
    fun incomingOwnerComesFromDriveAndReaderMustMatch() = runBlocking {
        val a = exchange.grant(reader.emailAddress)
        val b = exchange.grant(other.emailAddress)
        exchange.publish(mapOf(a, b), days)
        val incoming = drive.files().map { it.copy(ownedByMe = false) }
        incoming.forEach { drive.metadata[it.id] = it }
        val people = ProgressExchange(drive, reader).people(incoming)
        assertEquals(listOf(Person(owner.permissionId, owner.emailAddress, days)), people)
        assertEquals(listOf(a.first), drive.downloads)
        assertTrue(exchange.people(drive.files()).isEmpty())
    }

    @Test
    fun incomingDownloadIsHiddenIfRecipientOrOwnerChangesMidTransfer() = runBlocking {
        val binding = exchange.grant(reader.emailAddress)
        val listed = drive.file(binding.first).copy(ownedByMe = false, permissions = emptyList(),
            permissionIds = listOf(owner.permissionId, reader.permissionId))
        drive.data[listed.id] = progressBytes(days)
        val inbound = ProgressExchange(drive, reader)
        drive.metadata[listed.id] = listed
        assertEquals(days, inbound.people(listOf(listed)).single().totals)
        for (updated in listOf(
            listed.copy(permissionIds = listOf(owner.permissionId, other.permissionId)),
            listed.copy(owners = listOf(other)),
            listed.copy(trashed = true),
            listed.copy(sha256Checksum = "different"),
            listed.copy(appProperties = listed.appProperties + ("reader" to other.permissionId)),
        )) {
            drive.metadata[listed.id] = updated
            assertTrue(inbound.people(listOf(listed)).isEmpty())
        }
        assertTrue(inbound.omitted)
    }

    @Test
    fun revokedOrInvalidFilesAreNotShownAndDoNotBlockOtherPeople() = runBlocking {
        val a = exchange.grant(reader.emailAddress)
        val ok = drive.file(a.first).copy(ownedByMe = false)
        val bad = ok.copy(id = "bad", owners = listOf(other), permissions = emptyList(),
            permissionIds = listOf(other.permissionId, reader.permissionId),
            appProperties = ok.appProperties + ("author" to other.permissionId))
        drive.metadata[ok.id] = ok
        drive.metadata[bad.id] = bad
        drive.data[ok.id] = progressBytes(days)
        drive.data[bad.id] = byteArrayOf(1, 2, 3)
        val inbound = ProgressExchange(drive, reader)
        assertEquals(owner.permissionId, inbound.people(listOf(bad, ok)).single().id)
        assertTrue(inbound.omitted)
        drive.revokedFile = ok.id
        assertTrue(inbound.people(listOf(bad, ok)).isEmpty())
        assertTrue(inbound.omitted)
    }

    @Test
    fun networkFailureDoesNotBecomeAPermissionRevocation() {
        drive.unauthorized = true
        val error = assertThrows(DriveError::class.java) {
            runBlocking { exchange.publish(mapOf(exchange.grant(reader.emailAddress)), days) }
        }
        assertEquals(401, error.code)
        assertTrue(drive.data.isEmpty())
    }
}
