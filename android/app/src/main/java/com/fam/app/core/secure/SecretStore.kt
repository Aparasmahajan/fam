package com.fam.app.core.secure

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.fam.app.core.prefs.secretsDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

/**
 * Per-endpoint API tokens (ARCHITECTURE §3.1): AES-256-GCM with a non-exportable Android Keystore key,
 * ciphertext in a DataStore file that is excluded from backups (allowBackup=false + data_extraction_rules).
 */
@Singleton
class SecretStore @Inject constructor(@ApplicationContext private val context: Context) {

    suspend fun putToken(endpoint: String, token: String) {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val sealed = cipher.iv + cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        context.secretsDataStore.edit { it[prefKey(endpoint)] = Base64.encodeToString(sealed, Base64.NO_WRAP) }
    }

    /** null if absent or undecryptable (e.g. the Keystore key was wiped). */
    suspend fun token(endpoint: String): String? {
        val stored = context.secretsDataStore.data.first()[prefKey(endpoint)] ?: return null
        return runCatching {
            val sealed = Base64.decode(stored, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed, 0, IV_BYTES))
            String(cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES), Charsets.UTF_8)
        }.getOrNull()
    }

    suspend fun remove(endpoint: String) {
        context.secretsDataStore.edit { it.remove(prefKey(endpoint)) }
    }

    private fun prefKey(endpoint: String) = stringPreferencesKey("tok_" + sha256(endpoint).take(24))

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private fun sha256(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "fam_tokens"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
    }
}
