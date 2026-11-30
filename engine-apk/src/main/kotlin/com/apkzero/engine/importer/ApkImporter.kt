package com.apkzero.engine.importer

import com.android.apksig.ApkVerifier
import com.apkzero.model.ApkMetadata
import com.apkzero.model.SplitApkInfo
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile

class ApkImporter {

    suspend fun inspectArchive(
        sessionId: String,
        archiveFile: File,
        workDir: File
    ): ApkMetadata = withContext(Dispatchers.IO) {
        ZipSecurityGuard.auditArchive(archiveFile)
        val lower = archiveFile.name.lowercase()
        val isSplitContainer = lower.endsWith(".apks") || lower.endsWith(".xapk") || lower.endsWith(".apkm")

        if (isSplitContainer) {
            inspectSplitContainer(sessionId, archiveFile, workDir)
        } else {
            inspectSingleApk(sessionId, archiveFile, isSplit = false, splits = emptyList(), obbs = emptyList())
        }
    }

    private fun inspectSplitContainer(
        sessionId: String,
        containerFile: File,
        workDir: File
    ): ApkMetadata {
        val splitsDir = File(workDir, "splits_$sessionId").apply { mkdirs() }
        val obbEntries = mutableListOf<String>()

        ZipFile(containerFile).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.name.endsWith(".obb", ignoreCase = true)) {
                    obbEntries.add(entry.name)
                }
            }
        }

        val extractedApks = ZipSecurityGuard.safeExtractAll(
            archiveFile = containerFile,
            destinationDir = splitsDir,
            filter = { !it.isDirectory && it.name.endsWith(".apk", ignoreCase = true) }
        )

        if (extractedApks.isEmpty()) {
            throw ZipSecurityException("Split container ${containerFile.name} contains no .apk files.")
        }

        val baseApk = extractedApks.firstOrNull {
            it.name.equals("base.apk", ignoreCase = true) ||
                it.name.contains("base", ignoreCase = true) ||
                hasMainManifestLauncher(it)
        } ?: extractedApks.maxBy { it.length() }

        val baseMeta = inspectSingleApk(
            sessionId = sessionId,
            apkFile = baseApk,
            isSplit = true,
            splits = emptyList(),
            obbs = obbEntries
        )

        val splitInfos = extractedApks.map { splitFile ->
            val splitManifest = readManifestBlock(splitFile)
            val splitPkg = splitManifest?.packageName
            if (!splitPkg.isNullOrBlank() && splitPkg != baseMeta.packageName) {
                throw ZipSecurityException(
                    "Split APK ${splitFile.name} package ($splitPkg) does not match base (${baseMeta.packageName})."
                )
            }
            val abi = detectAbiFromSplit(splitFile)
            SplitApkInfo(
                fileName = splitFile.name,
                filePath = splitFile.absolutePath,
                sizeBytes = splitFile.length(),
                isBase = splitFile.absolutePath == baseApk.absolutePath,
                splitName = splitManifest?.split,
                abi = abi
            )
        }

        return baseMeta.copy(
            originalPath = containerFile.absolutePath,
            backupPath = containerFile.absolutePath,
            fileSizeBytes = containerFile.length(),
            isSplitArchive = true,
            splits = splitInfos,
            obbEntries = obbEntries
        )
    }

    private fun inspectSingleApk(
        sessionId: String,
        apkFile: File,
        isSplit: Boolean,
        splits: List<SplitApkInfo>,
        obbs: List<String>
    ): ApkMetadata {
        val manifest = readManifestBlock(apkFile)
            ?: throw ZipSecurityException("APK is missing a readable binary AndroidManifest.xml.")

        val activities = mutableListOf<String>()
        val services = mutableListOf<String>()
        val receivers = mutableListOf<String>()
        val providers = mutableListOf<String>()
        val metaDataKeys = mutableListOf<String>()
        val permissions = mutableListOf<String>()
        var extractNativeLibs = true

        val manifestElement = manifest.manifestElement
        if (manifestElement != null) {
            manifestElement.getElements("uses-permission").forEach { elem ->
                elem.searchAttributeByName("name")?.valueAsString?.let { permissions.add(it) }
            }
            val appElement = manifestElement.getElement("application")
            if (appElement != null) {
                appElement.searchAttributeByName("extractNativeLibs")?.let { attr ->
                    extractNativeLibs = attr.valueAsBoolean
                }
                appElement.getElements("activity").forEach { el ->
                    el.searchAttributeByName("name")?.valueAsString?.let { activities.add(it) }
                }
                appElement.getElements("activity-alias").forEach { el ->
                    el.searchAttributeByName("name")?.valueAsString?.let { activities.add(it) }
                }
                appElement.getElements("service").forEach { el ->
                    el.searchAttributeByName("name")?.valueAsString?.let { services.add(it) }
                }
                appElement.getElements("receiver").forEach { el ->
                    el.searchAttributeByName("name")?.valueAsString?.let { receivers.add(it) }
                }
                appElement.getElements("provider").forEach { el ->
                    el.searchAttributeByName("name")?.valueAsString?.let { providers.add(it) }
                }
                appElement.getElements("meta-data").forEach { el ->
                    el.searchAttributeByName("name")?.valueAsString?.let { metaDataKeys.add(it) }
                }
            }
        }

        var dexCount = 0
        val abis = LinkedHashSet<String>()
        val nativeLibs = mutableListOf<String>()

        ZipFile(apkFile).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val name = entries.nextElement().name
                if (name.matches(Regex("^classes[0-9]*\\.dex$"))) {
                    dexCount++
                } else if (name.startsWith("lib/") && name.endsWith(".so")) {
                    nativeLibs.add(name)
                    val parts = name.split('/')
                    if (parts.size >= 3) abis.add(parts[1])
                }
            }
        }

        val packageName = manifest.packageName ?: apkFile.nameWithoutExtension
        val appLabel = manifest.applicationElement
            ?.searchAttributeByName("label")
            ?.valueAsString
            ?.takeIf { it.isNotBlank() && !it.startsWith("@") }
            ?: packageName.substringAfterLast('.')
        val versionName = manifest.versionName ?: "1.0"
        val versionCode = manifest.versionCode?.toLong() ?: 1L
        val minSdk = manifest.minSdkVersion ?: 26
        val targetSdk = manifest.targetSdkVersion ?: 35
        val certSha256 = extractCertificateSha256(apkFile)

        return ApkMetadata(
            sessionId = sessionId,
            appName = appLabel,
            packageName = packageName,
            versionName = versionName,
            versionCode = versionCode,
            minSdk = minSdk,
            targetSdk = targetSdk,
            fileSizeBytes = apkFile.length(),
            originalPath = apkFile.absolutePath,
            backupPath = apkFile.absolutePath,
            dexCount = dexCount,
            abis = abis.toList(),
            nativeLibs = nativeLibs,
            activities = activities,
            services = services,
            receivers = receivers,
            providers = providers,
            permissions = permissions,
            metaDataKeys = metaDataKeys,
            certSha256 = certSha256,
            isSplitArchive = isSplit,
            splits = splits,
            obbEntries = obbs,
            extractNativeLibs = extractNativeLibs
        )
    }

    private fun readManifestBlock(apkFile: File): AndroidManifestBlock? {
        return runCatching {
            ZipFile(apkFile).use { zip ->
                val entry = zip.getEntry("AndroidManifest.xml") ?: return null
                zip.getInputStream(entry).use { stream ->
                    AndroidManifestBlock().apply { readBytes(stream) }
                }
            }
        }.getOrNull()
    }

    private fun hasMainManifestLauncher(apkFile: File): Boolean {
        val manifest = readManifestBlock(apkFile) ?: return false
        return manifest.split.isNullOrBlank()
    }

    private fun detectAbiFromSplit(apkFile: File): String? {
        return runCatching {
            ZipFile(apkFile).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val name = entries.nextElement().name
                    if (name.startsWith("lib/") && name.endsWith(".so")) {
                        val parts = name.split('/')
                        if (parts.size >= 3) return parts[1]
                    }
                }
            }
            null
        }.getOrNull()
    }

    fun extractCertificateSha256(apkFile: File): String {
        return runCatching {
            val result = ApkVerifier.Builder(apkFile).build().verify()
            val cert = result.signerCertificates.firstOrNull() ?: return "UNSIGNED"
            val digest = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
            digest.joinToString(":") { "%02X".format(it) }
        }.getOrDefault("UNAVAILABLE")
    }
}
