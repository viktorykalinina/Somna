package app.somna.security

import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** One versioned, authenticated record. Android Keystore supplies a fresh IV on every write. */
internal class RecordCipher(private val key: (create: Boolean) -> SecretKey) {
    private companion object {
        const val ALGORITHM = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
        const val TAG_BITS = 128
        val FORMAT = "Somna01".toByteArray()
    }

    private fun domain(name: String) = FORMAT + name.toByteArray()

    fun encrypt(name: String, plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(ALGORITHM)
        cipher.init(Cipher.ENCRYPT_MODE, key(true))
        val iv = cipher.iv
        check(iv.size == IV_SIZE)
        cipher.updateAAD(domain(name))
        return FORMAT + iv + cipher.doFinal(plain)
    }

    fun decrypt(name: String, record: ByteArray): ByteArray {
        val offset = FORMAT.size + IV_SIZE
        if (record.size < offset + TAG_BITS / 8 || !FORMAT.indices.all { record[it] == FORMAT[it] }) {
            throw GeneralSecurityException("Invalid local record")
        }
        val cipher = Cipher.getInstance(ALGORITHM)
        cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(TAG_BITS, record, FORMAT.size, IV_SIZE))
        cipher.updateAAD(domain(name))
        return cipher.doFinal(record, offset, record.size - offset)
    }
}

internal interface RecordFile {
    fun read(): ByteArray?
    fun replace(data: ByteArray)
}

/** Callers serialize writes. Never substitute a legacy or empty copy for an unreadable encrypted record. */
internal class ProtectedRecord(
    private val name: String,
    private val file: RecordFile,
    private val cipher: RecordCipher
) {
    fun write(bytes: ByteArray) {
        val sealed = cipher.encrypt(name, bytes)
        file.replace(sealed)
        check(sealed.contentEquals(file.read())) { "Local write incomplete" }
    }

    fun <T> open(
        decode: (ByteArray) -> T,
        legacy: () -> ByteArray?,
        clearLegacy: () -> Unit,
        empty: () -> T
    ): T {
        val sealed = file.read()
        if (sealed != null) {
            val value = decode(cipher.decrypt(name, sealed))
            // Also handles interruption after the verified write and before cleanup.
            clearLegacy()
            return value
        }
        val old = legacy() ?: return empty()
        val result = decode(old)
        write(old)
        val verified = cipher.decrypt(name, checkNotNull(file.read()))
        check(verified.contentEquals(old))
        clearLegacy()
        return result
    }
}
