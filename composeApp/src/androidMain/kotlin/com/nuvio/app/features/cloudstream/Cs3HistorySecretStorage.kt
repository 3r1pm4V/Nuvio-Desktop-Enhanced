package com.nuvio.app.features.cloudstream

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal actual object Cs3HistorySecretStorage {
    private const val ALIAS = "nuvio.cs3.private.refresh.v1"
    private var context: Context? = null

    fun initialize(context: Context) { this.context = context.applicationContext }

    private fun file(scope: String): AtomicFile {
        val root = checkNotNull(context).noBackupFilesDir
        val name = MessageDigest.getInstance("SHA-256").digest(scope.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        return AtomicFile(File(root, "cs3-private-$name.enc"))
    }

    private fun key(create: Boolean): SecretKey? {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        if (!create) return null
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
        }.generateKey()
    }

    @Synchronized
    actual fun load(scope: String): String? {
        val target = file(scope)
        if (!target.baseFile.exists()) return null
        val bytes = target.readFully()
        if (bytes.size < 30 || bytes[0] != 1.toByte()) return null
        val iv = bytes.copyOfRange(1, 13)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(false) ?: return null, GCMParameterSpec(128, iv))
        cipher.updateAAD(scope.toByteArray(Charsets.UTF_8))
        return cipher.doFinal(bytes.copyOfRange(13, bytes.size)).toString(Charsets.UTF_8)
    }

    @Synchronized
    actual fun save(scope: String, payload: String): Boolean {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, checkNotNull(key(true)))
        cipher.updateAAD(scope.toByteArray(Charsets.UTF_8))
        val iv = cipher.iv
        check(iv.size == 12)
        val bytes = byteArrayOf(1) + iv + cipher.doFinal(payload.toByteArray(Charsets.UTF_8))
        val target = file(scope)
        val out = target.startWrite()
        try {
            out.write(bytes)
            target.finishWrite(out)
        } catch (e: Exception) {
            target.failWrite(out)
            throw e
        }
        return true
    }

    @Synchronized
    actual fun clear(scope: String): Boolean {
        val target = file(scope)
        target.delete()
        return !target.baseFile.exists()
    }
}
