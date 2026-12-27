package app.somna.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

private object DeviceKey {
    private const val STORE = "AndroidKeyStore"
    private const val ALIAS = "app.somna.private.v1"

    @Synchronized
    fun load(create: Boolean): SecretKey {
        val store = KeyStore.getInstance(STORE).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        if (!create || store.containsAlias(ALIAS)) throw GeneralSecurityException("Device key unavailable")
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).run {
            init(spec)
            generateKey()
        }
    }
}

internal class AndroidRecordFile(base: File) : RecordFile {
    private val file = AtomicFile(base)
    private val backup = File(base.path + ".bak")
    override fun read(): ByteArray? = try {
        file.readFully()
    } catch (e: FileNotFoundException) {
        if (file.baseFile.exists() || backup.exists()) throw e
        null
    }

    override fun replace(data: ByteArray) {
        val stream = file.startWrite()
        try {
            stream.write(data)
            stream.fd.sync()
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
    }

    fun removeLegacy() {
        if (!file.baseFile.exists() && !backup.exists() && !File(file.baseFile.path + ".new").exists()) return
        file.delete()
        // Android 9 and 10 also used a .bak during writes.
        check(!file.baseFile.exists() && !backup.exists())
    }
}

internal fun protectedRecord(context: Context, name: String): ProtectedRecord {
    val file = AndroidRecordFile(File(context.noBackupFilesDir, "$name.sealed"))
    return ProtectedRecord(name, file, RecordCipher(DeviceKey::load))
}
