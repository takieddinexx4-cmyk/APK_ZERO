package com.apkzero.data.signatures

import android.content.Context
import android.net.Uri
import com.apkzero.data.prefs.SecureSettingsStore
import com.apkzero.model.SignatureDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

class SignatureRepository(
    private val context: Context,
    private val settingsStore: SecureSettingsStore,
    private val json: Json = Json { ignoreUnknownKeys = true }
) {
    private val sigDir: File
        get() = File(context.filesDir, "signatures").apply { mkdirs() }

    private val activeFile: File
        get() = File(sigDir, "active_signatures.json")

    private val previousFile: File
        get() = File(sigDir, "previous_signatures.json")

    suspend fun loadActiveDatabase(): SignatureDatabase = withContext(Dispatchers.IO) {
        if (activeFile.exists()) {
            runCatching {
                json.decodeFromString(SignatureDatabase.serializer(), activeFile.readText())
            }.getOrNull()?.let { return@withContext it }
        }
        val bundledJson = context.assets.open(BUNDLED_ASSET_NAME).bufferedReader().use { it.readText() }
        json.decodeFromString(SignatureDatabase.serializer(), bundledJson)
    }

    suspend fun updateFromUri(uri: Uri): Result<SignatureDatabase> = withContext(Dispatchers.IO) {
        runCatching {
            val rawJson = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use {
                it.readText()
            } ?: throw IOException("Cannot read signature JSON file.")
            applyRawJsonUpdate(rawJson)
        }
    }

    suspend fun applyRawJsonUpdate(rawJson: String): SignatureDatabase = withContext(Dispatchers.IO) {
        val parsed = json.decodeFromString(SignatureDatabase.serializer(), rawJson)
        require(parsed.schemaVersion == SUPPORTED_SCHEMA_VERSION) {
            "Unsupported signature schema version: ${parsed.schemaVersion}"
        }
        require(parsed.networks.isNotEmpty()) {
            "Signature database must contain at least one network entry."
        }
        if (activeFile.exists()) {
            activeFile.copyTo(previousFile, overwrite = true)
        } else {
            val bundled = context.assets.open(BUNDLED_ASSET_NAME).bufferedReader().use { it.readText() }
            previousFile.writeText(bundled)
        }
        val tmpFile = File(sigDir, "active_signatures.json.tmp")
        tmpFile.writeText(rawJson)
        if (!tmpFile.renameTo(activeFile)) {
            tmpFile.copyTo(activeFile, overwrite = true)
            tmpFile.delete()
        }
        settingsStore.updateSignatureDbVersion(parsed.dbVersion)
        parsed
    }

    suspend fun rollback(): Result<SignatureDatabase> = withContext(Dispatchers.IO) {
        runCatching {
            if (!previousFile.exists()) {
                throw IllegalStateException("No previous signature version available for rollback.")
            }
            val prevText = previousFile.readText()
            val parsed = json.decodeFromString(SignatureDatabase.serializer(), prevText)
            activeFile.writeText(prevText)
            settingsStore.updateSignatureDbVersion(parsed.dbVersion)
            parsed
        }
    }

    fun canRollback(): Boolean = previousFile.exists()

    companion object {
        const val BUNDLED_ASSET_NAME = "ad_signatures_v1.json"
        const val SUPPORTED_SCHEMA_VERSION = 1
    }
}
