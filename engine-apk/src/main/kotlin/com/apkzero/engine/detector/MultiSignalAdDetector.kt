package com.apkzero.engine.detector

import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.apkzero.model.AdFinding
import com.apkzero.model.AdNetworkSignature
import com.apkzero.model.ApkMetadata
import com.apkzero.model.Confidence
import com.apkzero.model.EvidenceType
import com.apkzero.model.IntegrityWarning
import com.apkzero.model.RecommendedAction
import com.apkzero.model.RiskLevel
import com.apkzero.model.SignatureDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.util.zip.ZipFile

data class DetectionResult(
    val findings: List<AdFinding>,
    val integrityWarnings: List<IntegrityWarning>,
    val filteredFalsePositives: Int
)

class MultiSignalAdDetector(
    private val integrityGuard: IntegrityGuardDetector = IntegrityGuardDetector()
) {

    suspend fun scanApk(
        apkFile: File,
        metadata: ApkMetadata,
        signatureDb: SignatureDatabase,
        onLog: (String) -> Unit = {}
    ): DetectionResult = withContext(Dispatchers.IO) {
        val rawFindings = mutableListOf<AdFinding>()
        val observedPrefixes = HashSet<String>()
        val falsePositiveFilter = FalsePositiveFilter(signatureDb.falsePositiveExclusions)
        var idCounter = 0

        fun nextId(prefix: String): String = "${prefix}_${++idCounter}"

        // Pass 1: Manifest components, meta-data, permissions
        onLog("Scanning AndroidManifest.xml components and permissions...")
        val allComponents = metadata.activities + metadata.services + metadata.receivers + metadata.providers
        for (net in signatureDb.networks) {
            for (comp in allComponents) {
                val exactMatch = net.manifestComponents.any { comp.equals(it, ignoreCase = true) }
                val prefixMatch = net.packagePrefixes.any { comp.startsWith(it, ignoreCase = true) }
                if ((exactMatch || prefixMatch) && !integrityGuard.isProtectedSymbol(comp)) {
                    rawFindings.add(
                        AdFinding(
                            id = nextId("mf"),
                            networkId = net.id,
                            networkName = net.name,
                            evidenceType = EvidenceType.MANIFEST_COMPONENT,
                            location = comp,
                            evidenceSnippet = "Manifest component: $comp",
                            confidence = if (exactMatch) Confidence.HIGH else Confidence.MEDIUM,
                            riskLevel = RiskLevel.SAFE,
                            recommendedAction = RecommendedAction.REMOVE_COMPONENT
                        )
                    )
                }
            }
            for (metaKey in metadata.metaDataKeys) {
                if (net.metaDataKeys.any { metaKey.equals(it, ignoreCase = true) }) {
                    val isAppId = metaKey == "com.google.android.gms.ads.APPLICATION_ID"
                    rawFindings.add(
                        AdFinding(
                            id = nextId("md"),
                            networkId = net.id,
                            networkName = net.name,
                            evidenceType = EvidenceType.MANIFEST_METADATA,
                            location = metaKey,
                            evidenceSnippet = "Manifest <meta-data>: $metaKey",
                            confidence = Confidence.HIGH,
                            riskLevel = if (isAppId) RiskLevel.MODERATE else RiskLevel.SAFE,
                            recommendedAction = if (isAppId) RecommendedAction.REVIEW_MANUALLY else RecommendedAction.REMOVE_COMPONENT
                        )
                    )
                }
            }
            for (perm in metadata.permissions) {
                if (net.permissions.any { perm.equals(it, ignoreCase = true) }) {
                    rawFindings.add(
                        AdFinding(
                            id = nextId("pm"),
                            networkId = net.id,
                            networkName = net.name,
                            evidenceType = EvidenceType.PERMISSION,
                            location = perm,
                            evidenceSnippet = "Manifest permission: $perm",
                            confidence = Confidence.HIGH,
                            riskLevel = RiskLevel.SAFE,
                            recommendedAction = RecommendedAction.REMOVE_COMPONENT
                        )
                    )
                }
            }
        }

        // Pass 2: Archive entries (.so, assets/, res/)
        onLog("Scanning archive assets, resources, and native .so libraries...")
        ZipFile(apkFile).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                currentCoroutineContext().ensureActive()
                val name = entries.nextElement().name
                for (net in signatureDb.networks) {
                    if (name.startsWith("lib/") && name.endsWith(".so")) {
                        val libName = name.substringAfterLast('/')
                        if (net.nativeLibs.any { libName.equals(it, ignoreCase = true) }) {
                            rawFindings.add(
                                AdFinding(
                                    id = nextId("so"),
                                    networkId = net.id,
                                    networkName = net.name,
                                    evidenceType = EvidenceType.NATIVE_LIBRARY,
                                    location = name,
                                    evidenceSnippet = "Native ad library: $name",
                                    confidence = Confidence.HIGH,
                                    riskLevel = RiskLevel.HIGH,
                                    recommendedAction = RecommendedAction.REMOVE_NATIVE_LIB
                                )
                            )
                        }
                    } else if (name.startsWith("assets/")) {
                        if (net.assetPatterns.any { name.contains(it, ignoreCase = true) }) {
                            rawFindings.add(
                                AdFinding(
                                    id = nextId("as"),
                                    networkId = net.id,
                                    networkName = net.name,
                                    evidenceType = EvidenceType.ASSET_FILE,
                                    location = name,
                                    evidenceSnippet = "Ad asset file: $name",
                                    confidence = Confidence.HIGH,
                                    riskLevel = RiskLevel.SAFE,
                                    recommendedAction = RecommendedAction.STRIP_ASSET
                                )
                            )
                        }
                    } else if (name.startsWith("res/raw/") || name.startsWith("res/xml/")) {
                        if (net.resourcePatterns.any { name.contains(it, ignoreCase = true) }) {
                            rawFindings.add(
                                AdFinding(
                                    id = nextId("rs"),
                                    networkId = net.id,
                                    networkName = net.name,
                                    evidenceType = EvidenceType.RESOURCE_FILE,
                                    location = name,
                                    evidenceSnippet = "Ad resource file: $name",
                                    confidence = Confidence.MEDIUM,
                                    riskLevel = RiskLevel.MODERATE,
                                    recommendedAction = RecommendedAction.REVIEW_MANUALLY
                                )
                            )
                        }
                    }
                }
            }
        }

        // Pass 3: Streaming per-DEX inspection via smali-dexlib2
        val dexClassHits = LinkedHashMap<String, MutableSet<String>>() // networkId -> sample classes
        val domainHits = LinkedHashSet<Pair<AdNetworkSignature, String>>()
        val initHookHits = LinkedHashSet<Pair<AdNetworkSignature, String>>()

        ZipFile(apkFile).use { zip ->
            val dexEntries = zip.entries().asSequence()
                .filter { it.name.matches(Regex("^classes[0-9]*\\.dex$")) }
                .sortedBy { it.name }
                .toList()

            for (dexEntry in dexEntries) {
                currentCoroutineContext().ensureActive()
                onLog("Inspecting ${dexEntry.name} (${dexEntry.size / 1024} KB)...")
                runCatching {
                    zip.getInputStream(dexEntry).use { rawStream ->
                        val buffered = BufferedInputStream(rawStream, 64 * 1024)
                        val dexFile = DexBackedDexFile.fromInputStream(Opcodes.forApi(metadata.targetSdk.coerceIn(26, 35)), buffered)
                        for (classDef in dexFile.classes) {
                            currentCoroutineContext().ensureActive()
                            val dotName = classDef.type.removePrefix("L").removeSuffix(";").replace('/', '.')
                            if (dotName.count { it == '.' } >= 2) {
                                observedPrefixes.add(dotName.split('.').take(4).joinToString("."))
                            }
                            if (integrityGuard.isProtectedSymbol(dotName)) continue

                            for (net in signatureDb.networks) {
                                if (net.packagePrefixes.any { dotName.startsWith(it) }) {
                                    val set = dexClassHits.getOrPut(net.id) { LinkedHashSet() }
                                    if (set.size < 25) set.add(dotName)
                                }
                            }

                            // Inspect method instructions for init hooks & ad domain strings
                            for (method in classDef.methods) {
                                val impl = method.implementation ?: continue
                                for (instruction in impl.instructions) {
                                    if (instruction is ReferenceInstruction) {
                                        when (val ref = instruction.reference) {
                                            is MethodReference -> {
                                                val sig = "${ref.definingClass}->${ref.name}"
                                                for (net in signatureDb.networks) {
                                                    if (net.initHooks.any { sig.startsWith(it) }) {
                                                        initHookHits.add(net to "$dotName.${method.name} -> $sig")
                                                    }
                                                }
                                            }
                                            is StringReference -> {
                                                val str = ref.string
                                                if (str.length in 6..180 && str.contains('.')) {
                                                    for (net in signatureDb.networks) {
                                                        if (net.domains.any { str.contains(it, ignoreCase = true) }) {
                                                            domainHits.add(net to str)
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }.onFailure { err ->
                    onLog("Warning: skipped ${dexEntry.name} due to parse error: ${err.message}")
                }
            }
        }

        val networkById = signatureDb.networks.associateBy { it.id }
        for ((netId, classes) in dexClassHits) {
            val net = networkById[netId] ?: continue
            val sample = classes.first()
            rawFindings.add(
                AdFinding(
                    id = nextId("dx"),
                    networkId = net.id,
                    networkName = net.name,
                    evidenceType = EvidenceType.DEX_CLASS,
                    location = sample,
                    evidenceSnippet = "Detected ${classes.size}+ SDK classes (e.g. $sample)",
                    confidence = Confidence.HIGH,
                    riskLevel = RiskLevel.HIGH,
                    recommendedAction = RecommendedAction.STUB_DEX_METHOD
                )
            )
        }
        for ((net, hook) in initHookHits) {
            rawFindings.add(
                AdFinding(
                    id = nextId("hk"),
                    networkId = net.id,
                    networkName = net.name,
                    evidenceType = EvidenceType.DEX_INIT_HOOK,
                    location = hook.substringBefore(" -> "),
                    evidenceSnippet = "SDK init hook: $hook",
                    confidence = Confidence.HIGH,
                    riskLevel = RiskLevel.MODERATE,
                    recommendedAction = RecommendedAction.STUB_DEX_METHOD
                )
            )
        }
        for ((net, domain) in domainHits) {
            rawFindings.add(
                AdFinding(
                    id = nextId("dm"),
                    networkId = net.id,
                    networkName = net.name,
                    evidenceType = EvidenceType.AD_DOMAIN,
                    location = domain,
                    evidenceSnippet = "Ad endpoint string: $domain",
                    confidence = Confidence.MEDIUM,
                    riskLevel = RiskLevel.MODERATE,
                    recommendedAction = RecommendedAction.REVIEW_MANUALLY
                )
            )
        }

        val filtered = falsePositiveFilter.filterFindings(rawFindings)
        val integrityWarnings = integrityGuard.detect(metadata, observedPrefixes)

        DetectionResult(
            findings = filtered,
            integrityWarnings = integrityWarnings,
            filteredFalsePositives = rawFindings.size - filtered.size
        )
    }
}
