package com.apkzero.engine.builder

import com.apkzero.engine.dependency.DependencyGraphAnalyzer
import com.apkzero.engine.modifier.DexAdStubber
import com.apkzero.engine.modifier.ManifestAdModifier
import com.apkzero.model.AdFinding
import com.apkzero.model.ApkMetadata
import com.apkzero.model.CleanupMode
import com.apkzero.model.CleanupPlan
import com.apkzero.model.EvidenceType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

data class RebuildResult(
    val unsignedApkFile: File,
    val manifestComponentsRemoved: Int,
    val assetsStripped: Int,
    val dexMethodsStubbed: Int,
    val nativeLibsRemoved: Int
)

class StreamingApkRebuilder(
    private val manifestModifier: ManifestAdModifier = ManifestAdModifier(),
    private val dexStubber: DexAdStubber = DexAdStubber(),
    private val dependencyAnalyzer: DependencyGraphAnalyzer = DependencyGraphAnalyzer()
) {

    suspend fun rebuildSingleApk(
        inputApk: File,
        outputUnsignedApk: File,
        metadata: ApkMetadata,
        findings: List<AdFinding>,
        plan: CleanupPlan,
        tempDir: File,
        onLog: (String) -> Unit = {}
    ): RebuildResult = withContext(Dispatchers.IO) {
        require(plan.userConsentConfirmed) {
            "User ownership/permission consent is required before modifying any APK."
        }

        val activeFindings = when (plan.mode) {
            CleanupMode.SAFE -> findings.filter { dependencyAnalyzer.isSafeModeEligible(it) }
            CleanupMode.ADVANCED -> findings.filter { it.id in plan.selectedFindingIds && !it.isProtected }
        }

        val componentsToRemove = activeFindings
            .filter { it.evidenceType == EvidenceType.MANIFEST_COMPONENT }
            .map { it.location }.toSet()
        val permissionsToRemove = activeFindings
            .filter { it.evidenceType == EvidenceType.PERMISSION }
            .map { it.location }.toSet()
        val metaDataToRemove = activeFindings
            .filter { it.evidenceType == EvidenceType.MANIFEST_METADATA }
            .map { it.location }.toSet()
        val assetsToStrip = activeFindings
            .filter { it.evidenceType == EvidenceType.ASSET_FILE }
            .map { it.location }.toSet()
        val nativeLibsToRemove = if (plan.mode == CleanupMode.ADVANCED && plan.highRiskConfirmed) {
            activeFindings.filter { it.evidenceType == EvidenceType.NATIVE_LIBRARY }.map { it.location }.toSet()
        } else emptySet()
        val dexPrefixesToStub = if (plan.mode == CleanupMode.ADVANCED && plan.highRiskConfirmed) {
            activeFindings
                .filter { it.evidenceType in setOf(EvidenceType.DEX_CLASS, EvidenceType.DEX_INIT_HOOK) }
                .map { it.location.substringBeforeLast('.', it.location) }
                .toSet()
        } else emptySet()

        var manifestRemoved = 0
        var assetsStripped = 0
        var dexMethodsStubbed = 0
        var nativeLibsRemoved = 0

        val tmpOut = File(tempDir, "${outputUnsignedApk.name}.tmp")
        try {
            ZipFile(inputApk).use { zip ->
                AlignedZipWriter(tmpOut).use { writer ->
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        currentCoroutineContext().ensureActive()
                        val entry = entries.nextElement()
                        val name = entry.name

                        // Drop old APK signature entries before re-signing
                        if (isOldSignatureEntry(name)) continue

                        // Strip targeted ad assets
                        if (name in assetsToStrip) {
                            assetsStripped++
                            onLog("Stripped ad asset: $name")
                            continue
                        }

                        // Remove targeted native .so libs (Advanced + HIGH-risk confirmed only)
                        if (name in nativeLibsToRemove) {
                            nativeLibsRemoved++
                            onLog("Removed ad native library: $name")
                            continue
                        }

                        // Patch AndroidManifest.xml via ARSCLib
                        if (name == "AndroidManifest.xml" &&
                            (componentsToRemove.isNotEmpty() || permissionsToRemove.isNotEmpty() || metaDataToRemove.isNotEmpty())
                        ) {
                            val rawManifest = zip.getInputStream(entry).use { it.readBytes() }
                            val patched = manifestModifier.patchManifest(
                                manifestBytes = rawManifest,
                                componentsToRemove = componentsToRemove,
                                permissionsToRemove = permissionsToRemove,
                                metaDataToRemove = metaDataToRemove
                            )
                            manifestRemoved = patched.removedComponents + patched.removedPermissions
                            onLog("Patched AndroidManifest.xml ($manifestRemoved entries removed)")
                            writer.writeDeflatedBytes(name, patched.patchedBytes)
                            continue
                        }

                        // Optional DEX method stubbing (Advanced + HIGH-risk confirmed only)
                        if (dexPrefixesToStub.isNotEmpty() && name.matches(Regex("^classes[0-9]*\\.dex$"))) {
                            val inDexTmp = File.createTempFile("in_dex_", ".dex", tempDir)
                            val outDexTmp = File.createTempFile("out_dex_", ".dex", tempDir)
                            try {
                                zip.getInputStream(entry).use { input ->
                                    FileOutputStream(inDexTmp).use { input.copyTo(it, 64 * 1024) }
                                }
                                val res = dexStubber.stubDexFile(inDexTmp, outDexTmp, dexPrefixesToStub, metadata.targetSdk)
                                dexMethodsStubbed += res.methodsStubbed
                                if (res.methodsStubbed > 0) {
                                    onLog("Stubbed ${res.methodsStubbed} ad methods in $name")
                                }
                                val keepStored = entry.method == ZipEntry.STORED
                                outDexTmp.inputStream().use { stream ->
                                    writer.writeEntryFromStream(
                                        entryName = name,
                                        inputStream = stream,
                                        stored = keepStored,
                                        tempDir = tempDir
                                    )
                                }
                            } finally {
                                inDexTmp.delete()
                                outDexTmp.delete()
                            }
                            continue
                        }

                        // Preserve alignment and compression flags for all untouched entries
                        val isArsc = name == "resources.arsc"
                        val isSo = name.endsWith(".so", ignoreCase = true)
                        val storeEntry = when {
                            isArsc -> true
                            isSo && (entry.method == ZipEntry.STORED || !metadata.extractNativeLibs) -> true
                            else -> entry.method == ZipEntry.STORED
                        }
                        val align = AlignedZipWriter.defaultAlignmentFor(name, storeEntry)
                        zip.getInputStream(entry).use { stream ->
                            writer.writeEntryFromStream(
                                entryName = name,
                                inputStream = stream,
                                stored = storeEntry,
                                knownSize = if (storeEntry && entry.method == ZipEntry.STORED) entry.size else -1L,
                                knownCrc = if (storeEntry && entry.method == ZipEntry.STORED) entry.crc else -1L,
                                alignmentBytes = align,
                                tempDir = tempDir
                            )
                        }
                    }
                }
            }

            if (outputUnsignedApk.exists()) outputUnsignedApk.delete()
            if (!tmpOut.renameTo(outputUnsignedApk)) {
                tmpOut.copyTo(outputUnsignedApk, overwrite = true)
                tmpOut.delete()
            }

            RebuildResult(
                unsignedApkFile = outputUnsignedApk,
                manifestComponentsRemoved = manifestRemoved,
                assetsStripped = assetsStripped,
                dexMethodsStubbed = dexMethodsStubbed,
                nativeLibsRemoved = nativeLibsRemoved
            )
        } catch (t: Throwable) {
            tmpOut.delete()
            throw t
        }
    }

    private fun isOldSignatureEntry(name: String): Boolean {
        if (!name.startsWith("META-INF/")) return false
        val upper = name.uppercase()
        return upper == "META-INF/MANIFEST.MF" ||
            upper.endsWith(".SF") ||
            upper.endsWith(".RSA") ||
            upper.endsWith(".DSA") ||
            upper.endsWith(".EC")
    }
}
