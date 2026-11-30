package com.apkzero.engine.dependency

import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.apkzero.model.AdFinding
import com.apkzero.model.Confidence
import com.apkzero.model.DependencyGraph
import com.apkzero.model.DependencyNode
import com.apkzero.model.EvidenceType
import com.apkzero.model.RiskLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.util.zip.ZipFile

class DependencyGraphAnalyzer {

    /**
     * Ad-scoped reverse-reference index: streams each DEX sequentially and tracks ONLY
     * external app callers that reference detected ad symbols, preventing OOM on 200MB+ APKs.
     */
    suspend fun analyze(
        apkFile: File,
        findings: List<AdFinding>,
        targetSdk: Int = 35
    ): Pair<List<AdFinding>, DependencyGraph> = withContext(Dispatchers.IO) {
        if (findings.isEmpty()) return@withContext findings to DependencyGraph(emptyList(), 0)

        val candidatePrefixes = findings
            .filter { it.evidenceType in setOf(EvidenceType.MANIFEST_COMPONENT, EvidenceType.DEX_CLASS, EvidenceType.DEX_INIT_HOOK) }
            .associate { f ->
                val pkgPrefix = f.location.substringBeforeLast('.', f.location)
                f.id to pkgPrefix
            }

        val callersByFindingId = LinkedHashMap<String, MutableSet<String>>()
        findings.forEach { callersByFindingId[it.id] = LinkedHashSet() }

        ZipFile(apkFile).use { zip ->
            val dexEntries = zip.entries().asSequence()
                .filter { it.name.matches(Regex("^classes[0-9]*\\.dex$")) }
                .sortedBy { it.name }
                .toList()

            for (dexEntry in dexEntries) {
                currentCoroutineContext().ensureActive()
                runCatching {
                    zip.getInputStream(dexEntry).use { raw ->
                        val dex = DexBackedDexFile.fromInputStream(
                            Opcodes.forApi(targetSdk.coerceIn(26, 35)),
                            BufferedInputStream(raw, 64 * 1024)
                        )
                        for (classDef in dex.classes) {
                            currentCoroutineContext().ensureActive()
                            val callerDot = classDef.type.removePrefix("L").removeSuffix(";").replace('/', '.')
                            // Ignore internal self-references within the same ad SDK package
                            val isCallerItselfAd = candidatePrefixes.values.any { callerDot.startsWith(it) }
                            if (isCallerItselfAd) continue

                            for (method in classDef.methods) {
                                val impl = method.implementation ?: continue
                                for (ins in impl.instructions) {
                                    if (ins !is ReferenceInstruction) continue
                                    val targetDot = when (val ref = ins.reference) {
                                        is MethodReference -> ref.definingClass.removePrefix("L").removeSuffix(";").replace('/', '.')
                                        is TypeReference -> ref.type.removePrefix("L").removeSuffix(";").replace('/', '.')
                                        else -> null
                                    } ?: continue

                                    for ((findingId, prefix) in candidatePrefixes) {
                                        if (targetDot.startsWith(prefix)) {
                                            val set = callersByFindingId[findingId]!!
                                            if (set.size < 30) set.add(callerDot)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        val updatedFindings = mutableListOf<AdFinding>()
        val nodes = mutableListOf<DependencyNode>()
        var totalEdges = 0

        for (finding in findings) {
            val callers = callersByFindingId[finding.id]?.toList().orEmpty()
            totalEdges += callers.size
            val computedRisk = scoreRisk(finding, callers.size)
            updatedFindings.add(
                finding.copy(
                    riskLevel = computedRisk,
                    dependentCount = callers.size,
                    dependents = callers
                )
            )
            nodes.add(
                DependencyNode(
                    symbol = finding.location,
                    findingId = finding.id,
                    callers = callers,
                    riskLevel = computedRisk
                )
            )
        }

        updatedFindings to DependencyGraph(nodes = nodes, totalEdges = totalEdges)
    }

    fun scoreRisk(finding: AdFinding, externalCallerCount: Int): RiskLevel {
        if (finding.isProtected) return RiskLevel.HIGH
        return when (finding.evidenceType) {
            EvidenceType.NATIVE_LIBRARY -> RiskLevel.HIGH
            EvidenceType.DEX_CLASS -> RiskLevel.HIGH
            EvidenceType.MANIFEST_METADATA -> {
                if (finding.location == "com.google.android.gms.ads.APPLICATION_ID") RiskLevel.MODERATE
                else RiskLevel.SAFE
            }
            EvidenceType.MANIFEST_COMPONENT, EvidenceType.PERMISSION -> {
                when {
                    externalCallerCount == 0 -> RiskLevel.SAFE
                    externalCallerCount <= 2 -> RiskLevel.MODERATE
                    else -> RiskLevel.HIGH
                }
            }
            EvidenceType.ASSET_FILE -> {
                if (externalCallerCount == 0) RiskLevel.SAFE else RiskLevel.MODERATE
            }
            EvidenceType.RESOURCE_FILE, EvidenceType.AD_DOMAIN -> RiskLevel.MODERATE
            EvidenceType.DEX_INIT_HOOK -> {
                if (externalCallerCount <= 2) RiskLevel.MODERATE else RiskLevel.HIGH
            }
        }
    }

    fun isSafeModeEligible(finding: AdFinding): Boolean {
        return !finding.isProtected &&
            finding.confidence == Confidence.HIGH &&
            finding.riskLevel == RiskLevel.SAFE &&
            finding.dependentCount == 0 &&
            finding.evidenceType in setOf(
                EvidenceType.MANIFEST_COMPONENT,
                EvidenceType.PERMISSION,
                EvidenceType.ASSET_FILE
            )
    }
}
