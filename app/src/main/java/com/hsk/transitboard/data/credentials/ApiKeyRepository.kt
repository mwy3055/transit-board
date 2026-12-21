package com.hsk.transitboard.data.credentials

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import com.hsk.transitboard.traffic.live.TrafficCredentials
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal class ApiKeyRepository(context: Context) {
    private val appContext = context.applicationContext
    private val additionalFile: AtomicFile
        get() = AtomicFile(File(appContext.noBackupFilesDir, "api-credentials-extra.bin"))

    suspend fun load(): TrafficCredentials = withStorage { file ->
        val primary = file.readCredentials() ?: TrafficCredentials()
        val extra = additionalFile.readCredentials() ?: return@withStorage primary
        primary.withAdditionalKeys(extra)
    }

    private fun AtomicFile.readCredentials(): TrafficCredentials? {
        val stored = readIfPresent() ?: return null
        val key = checkNotNull(keyStore().credentialKey())
        check(stored.size >= 1 + IV_BYTES + TAG_BITS / Byte.SIZE_BITS)
        check(stored[0] == FORMAT_VERSION)

        val params = GCMParameterSpec(TAG_BITS, stored, 1, IV_BYTES)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, params)
        val offset = 1 + IV_BYTES
        val plaintext = cipher.doFinal(stored, offset, stored.size - offset)
        return try {
            Json.decodeFromString<TrafficCredentials>(plaintext.decodeToString(throwOnInvalidSequence = true))
        } finally {
            plaintext.fill(0)
        }
    }

    suspend fun save(credentials: TrafficCredentials) = save(credentials, requireEmpty = false)

    suspend fun initialize(credentials: TrafficCredentials) = save(credentials, requireEmpty = true)

    // Keep the original ciphertext intact. Validate all four values before creating a file.
    suspend fun initializeAdditional(extra: TrafficCredentials) = withStorage { file ->
        val primary = checkNotNull(file.readCredentials())
        val expected = primary.withAdditionalKeys(extra)
        val target = additionalFile
        check(target.readIfPresent() == null)
        target.writeCredentials(extra, checkNotNull(keyStore().credentialKey()))
        check(primary.withAdditionalKeys(checkNotNull(target.readCredentials())) == expected)
    }

    private suspend fun save(credentials: TrafficCredentials, requireEmpty: Boolean) = withStorage { file ->
        check(additionalFile.readIfPresent() == null)
        if (requireEmpty) check(file.readIfPresent() == null)
        val keyStore = keyStore()
        val key = keyStore.credentialKey() ?: run {
            check(file.readIfPresent() == null)
            generateCredentialKey()
        }
        file.writeCredentials(credentials, key)
    }

    private fun AtomicFile.writeCredentials(credentials: TrafficCredentials, key: SecretKey) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        check(cipher.iv.size == IV_BYTES)

        val plaintext = Json.encodeToString(credentials).encodeToByteArray()
        val encrypted = try {
            cipher.doFinal(plaintext)
        } finally {
            plaintext.fill(0)
        }
        val stored = byteArrayOf(FORMAT_VERSION) + cipher.iv + encrypted
        val stream = startWrite()
        try {
            stream.write(stored)
            stream.fd.sync()
        } catch (failure: Exception) {
            failWrite(stream)
            throw failure
        }
        finishWrite(stream)
        if (!readFully().contentEquals(stored)) throw IOException()
    }

    private suspend fun <T> withStorage(block: (AtomicFile) -> T): T =
        withContext(Dispatchers.IO) {
            synchronized(storageLock) {
                try {
                    block(AtomicFile(File(appContext.noBackupFilesDir, "api-credentials.bin")))
                } catch (_: IOException) {
                    throw ApiKeyStorageException()
                } catch (_: GeneralSecurityException) {
                    throw ApiKeyStorageException()
                } catch (_: RuntimeException) {
                    // Provider and serialization errors can include input. Report only a fixed error.
                    throw ApiKeyStorageException()
                }
            }
        }

    private fun AtomicFile.readIfPresent(): ByteArray? = try {
        readFully()
    } catch (failure: FileNotFoundException) {
        if (baseFile.exists()) throw failure
        null
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    private fun KeyStore.credentialKey(): SecretKey? =
        getKey(KEY_ALIAS, null)?.let { it as SecretKey }

    private fun generateCredentialKey(): SecretKey {
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()

        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).run {
            init(spec)
            generateKey()
        }
    }

    private companion object {
        val storageLock = Any()
        const val KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "transit-board-api-credentials-v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
        const val FORMAT_VERSION: Byte = 1
    }
}

internal class ApiKeyStorageException : IOException("Unable to access stored API credentials.")
