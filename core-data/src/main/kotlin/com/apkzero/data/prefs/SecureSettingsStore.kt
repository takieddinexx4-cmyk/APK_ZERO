package com.apkzero.data.prefs

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.apkzero.model.AppSettings
import com.apkzero.model.CleanupMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val Context.settingsDataStore by preferencesDataStore(name = "apk_zero_settings")

class SecureSettingsStore(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val LANGUAGE_TAG = stringPreferencesKey("language_tag")
        val DEFAULT_MODE = stringPreferencesKey("default_cleanup_mode")
        val SIGNING_ALIAS = stringPreferencesKey("active_signing_alias")
        val SIG_DB_VERSION = stringPreferencesKey("sig_db_version")
        val AUTO_CLEAN_TEMP = booleanPreferencesKey("auto_clean_temp")
        val ENCRYPTED_KEYSTORE_PASS = stringPreferencesKey("enc_keystore_pass")
    }

    val settingsFlow: Flow<AppSettings> = context.settingsDataStore.data.map { prefs ->
        AppSettings(
            themeMode = prefs[Keys.THEME_MODE] ?: "DARK",
            languageTag = prefs[Keys.LANGUAGE_TAG] ?: "en",
            defaultCleanupMode = runCatching {
                CleanupMode.valueOf(prefs[Keys.DEFAULT_MODE] ?: CleanupMode.SAFE.name)
            }.getOrDefault(CleanupMode.SAFE),
            activeSigningAlias = prefs[Keys.SIGNING_ALIAS] ?: "apkzero_default",
            signatureDbVersion = prefs[Keys.SIG_DB_VERSION] ?: "2026.11.1",
            autoCleanTempFiles = prefs[Keys.AUTO_CLEAN_TEMP] ?: true
        )
    }

    suspend fun updateThemeMode(themeMode: String) {
        context.settingsDataStore.edit { it[Keys.THEME_MODE] = themeMode }
    }

    suspend fun updateLanguageTag(languageTag: String) {
        context.settingsDataStore.edit { it[Keys.LANGUAGE_TAG] = languageTag }
    }

    suspend fun updateDefaultCleanupMode(mode: CleanupMode) {
        context.settingsDataStore.edit { it[Keys.DEFAULT_MODE] = mode.name }
    }

    suspend fun updateActiveSigningAlias(alias: String) {
        context.settingsDataStore.edit { it[Keys.SIGNING_ALIAS] = alias }
    }

    suspend fun updateSignatureDbVersion(version: String) {
        context.settingsDataStore.edit { it[Keys.SIG_DB_VERSION] = version }
    }

    suspend fun saveEncryptedSecret(keyId: String, secretChars: CharArray) {
        val encrypted = encryptWithKeystore(String(secretChars).toByteArray(Charsets.UTF_8))
        val prefKey = stringPreferencesKey("secret_$keyId")
        context.settingsDataStore.edit { it[prefKey] = encrypted }
    }

    suspend fun readEncryptedSecret(keyId: String): CharArray? {
        val prefKey = stringPreferencesKey("secret_$keyId")
        val encoded = context.settingsDataStore.data.first()[prefKey] ?: return null
        return runCatching {
            String(decryptWithKeystore(encoded), Charsets.UTF_8).toCharArray()
        }.getOrNull()
    }

    private fun getOrCreateMasterKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getKey(MASTER_KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            MASTER_KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    private fun encryptWithKeystore(plainBytes: ByteArray): String {
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateMasterKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plainBytes)
        val combined = ByteArray(iv.size + ciphertext.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(ciphertext, 0, combined, iv.size, ciphertext.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decryptWithKeystore(encoded: String): ByteArray {
        val combined = Base64.decode(encoded, Base64.NO_WRAP)
        val iv = combined.copyOfRange(0, GCM_IV_LENGTH)
        val ciphertext = combined.copyOfRange(GCM_IV_LENGTH, combined.size)
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateMasterKey(), GCMParameterSpec(128, iv))
        return cipher.doFinal(ciphertext)
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val MASTER_KEY_ALIAS = "apkzero_aes_gcm_master_v1"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_IV_LENGTH = 12
    }
}
