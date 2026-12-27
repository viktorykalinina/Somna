package app.somna.document

import java.io.IOException
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

// Version 1 fixes the KDF and its cost. Do not accept an iteration count from
// an untrusted document. Every field preceding the ciphertext is authenticated.
private val prefix = byteArrayOf(83, 79, 77, 78, 65, 1) // SOMNA + version
private const val ROUNDS = 600_000
private const val SALT = 16
private const val KEY = 32
private const val IV = 12
private const val TAG = 16
private val random = SecureRandom()
private val headerSize = prefix.size + SALT + IV
internal val maxFileBytes = MAX_BYTES + headerSize + TAG
internal const val MIN_PASSWORD = 12
internal const val MAX_PASSWORD = 256
internal class UnlockFailed : IOException()

internal fun encryptedDocument(bytes: ByteArray): Boolean =
    bytes.size >= prefix.size && bytes.copyOfRange(0, prefix.size).contentEquals(prefix)

private fun saltOf(bytes: ByteArray): ByteArray {
    if (bytes.size > maxFileBytes) throw TooLarge()
    if (!encryptedDocument(bytes) || bytes.size <= headerSize + TAG) throw InvalidDocument()
    return bytes.copyOfRange(prefix.size, prefix.size + SALT)
}

internal class DocumentCipher private constructor(
    private val salt: ByteArray,
    private val key: SecretKeySpec,
) {
    // Only for the encrypted, device-local privatePreferences record.
    fun forPreferences(): String {
        val bytes = salt + key.encoded
        return try {
            Base64.getEncoder().encodeToString(bytes)
        } finally {
            bytes.fill(0)
        }
    }

    private fun cipher(mode: Int, header: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, key, GCMParameterSpec(TAG * 8, header, headerSize - IV, IV))
        updateAAD(header)
    }

    fun seal(plain: ByteArray): ByteArray {
        if (plain.size > MAX_BYTES) throw TooLarge()
        val header = prefix + salt + ByteArray(IV).also(random::nextBytes)
        val output = ByteArray(headerSize + plain.size + TAG)
        header.copyInto(output)
        val count = cipher(Cipher.ENCRYPT_MODE, header).doFinal(plain, 0, plain.size, output, headerSize)
        check(count == plain.size + TAG)
        return output
    }

    fun open(bytes: ByteArray): String {
        if (!saltOf(bytes).contentEquals(salt)) throw UnlockFailed()
        val plain = try {
            cipher(Cipher.DECRYPT_MODE, bytes.copyOf(headerSize))
                .doFinal(bytes, headerSize, bytes.size - headerSize)
        } catch (_: GeneralSecurityException) {
            throw UnlockFailed()
        }
        return try {
            plain.strictText()
        } finally {
            plain.fill(0)
        }
    }

    companion object {
        fun create(password: CharArray): DocumentCipher {
            require(password.size in MIN_PASSWORD..MAX_PASSWORD && password.any { !it.isWhitespace() })
            return derive(password, ByteArray(SALT).also(random::nextBytes))
        }

        fun unlock(password: CharArray, bytes: ByteArray): DocumentCipher {
            if (password.isEmpty() || password.size > MAX_PASSWORD) throw UnlockFailed()
            val cipher = derive(password, saltOf(bytes))
            checkDiaryFile(cipher.open(bytes))
            return cipher
        }

        private fun derive(password: CharArray, salt: ByteArray): DocumentCipher {
            val spec = PBEKeySpec(password, salt, ROUNDS, KEY * 8)
            val bytes = try {
                SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            } finally {
                spec.clearPassword()
            }
            return try {
                DocumentCipher(salt, SecretKeySpec(bytes, "AES"))
            } finally {
                bytes.fill(0)
            }
        }

        fun fromPreferences(value: String?): DocumentCipher {
            val bytes = try {
                Base64.getDecoder().decode(value ?: throw UnlockFailed())
            } catch (_: IllegalArgumentException) {
                throw UnlockFailed()
            }
            return try {
                if (bytes.size != SALT + KEY) throw UnlockFailed()
                DocumentCipher(bytes.copyOf(SALT), SecretKeySpec(bytes, SALT, KEY, "AES"))
            } finally {
                bytes.fill(0)
            }
        }
    }
}

// The merge engine only sees authenticated plaintext. A linked encrypted file
// cannot silently switch to JSON, and creation can never write a plaintext copy.
internal suspend fun transferFile(
    creating: Boolean,
    cipher: DocumentCipher?,
    read: () -> ByteArray,
    write: (ByteArray) -> Unit,
    export: suspend () -> String,
    merge: suspend (String) -> String,
) {
    if (creating && cipher == null) throw InvalidDocument()
    transfer(
        creating = creating,
        read = {
            val bytes = read()
            when {
                creating && bytes.isEmpty() -> ""
                cipher != null -> cipher.open(bytes)
                bytes.size > MAX_BYTES -> throw TooLarge()
                else -> bytes.strictText()
            }
        },
        write = { plain -> write(cipher?.seal(plain) ?: plain) },
        export = export,
        merge = merge,
    )
}
