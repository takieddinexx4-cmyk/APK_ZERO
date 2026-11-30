package com.apkzero.model

import kotlinx.serialization.Serializable

@Serializable
enum class RiskLevel {
    SAFE,
    MODERATE,
    HIGH
}

@Serializable
enum class Confidence {
    HIGH,
    MEDIUM,
    LOW
}

@Serializable
enum class RecommendedAction {
    REMOVE_COMPONENT,
    DISABLE_COMPONENT,
    STRIP_ASSET,
    STRIP_RESOURCE,
    STUB_DEX_METHOD,
    REMOVE_NATIVE_LIB,
    KEEP_PROTECTED,
    REVIEW_MANUALLY
}

@Serializable
enum class EvidenceType {
    MANIFEST_COMPONENT,
    MANIFEST_METADATA,
    PERMISSION,
    DEX_CLASS,
    DEX_INIT_HOOK,
    AD_DOMAIN,
    ASSET_FILE,
    RESOURCE_FILE,
    NATIVE_LIBRARY
}

@Serializable
enum class CleanupMode {
    SAFE,
    ADVANCED
}

@Serializable
enum class ProcessingStage {
    IDLE,
    VALIDATING_STORAGE,
    BACKING_UP,
    IMPORTING_ARCHIVE,
    ANALYZING_MANIFEST,
    SCANNING_AD_SDKS,
    BUILDING_DEPENDENCY_GRAPH,
    APPLYING_MODIFICATIONS,
    REBUILDING_ALIGNED_ZIP,
    SIGNING_APK,
    VERIFYING_SIGNATURE,
    COMPLETED,
    FAILED,
    CANCELLED
}

@Serializable
data class SplitApkInfo(
    val fileName: String,
    val filePath: String,
    val sizeBytes: Long,
    val isBase: Boolean,
    val splitName: String? = null,
    val abi: String? = null
)

@Serializable
data class IntegrityWarning(
    val sdkName: String,
    val packagePrefix: String,
    val category: String,
    val message: String,
    val isProtectedFromModification: Boolean = true
)

@Serializable
data class ApkMetadata(
    val sessionId: String,
    val appName: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val minSdk: Int,
    val targetSdk: Int,
    val fileSizeBytes: Long,
    val originalPath: String,
    val backupPath: String,
    val dexCount: Int,
    val abis: List<String>,
    val nativeLibs: List<String>,
    val activities: List<String>,
    val services: List<String>,
    val receivers: List<String>,
    val providers: List<String>,
    val permissions: List<String>,
    val metaDataKeys: List<String>,
    val certSha256: String,
    val isSplitArchive: Boolean = false,
    val splits: List<SplitApkInfo> = emptyList(),
    val obbEntries: List<String> = emptyList(),
    val extractNativeLibs: Boolean = true,
    val integrityWarnings: List<IntegrityWarning> = emptyList()
)

@Serializable
data class AdFinding(
    val id: String,
    val networkId: String,
    val networkName: String,
    val evidenceType: EvidenceType,
    val location: String,
    val evidenceSnippet: String,
    val confidence: Confidence,
    val riskLevel: RiskLevel,
    val recommendedAction: RecommendedAction,
    val dependentCount: Int = 0,
    val dependents: List<String> = emptyList(),
    val isProtected: Boolean = false
)

@Serializable
data class DependencyNode(
    val symbol: String,
    val findingId: String,
    val callers: List<String>,
    val riskLevel: RiskLevel
)

@Serializable
data class DependencyGraph(
    val nodes: List<DependencyNode>,
    val totalEdges: Int
)

@Serializable
data class CleanupPlan(
    val sessionId: String,
    val mode: CleanupMode,
    val selectedFindingIds: Set<String>,
    val userConsentConfirmed: Boolean,
    val highRiskConfirmed: Boolean = false,
    val signingAlias: String = "apkzero_default"
)

@Serializable
data class ProcessingState(
    val sessionId: String,
    val stage: ProcessingStage,
    val progressFraction: Float,
    val statusMessage: String,
    val logs: List<String> = emptyList(),
    val errorMessage: String? = null
)

@Serializable
data class CleanupReport(
    val sessionId: String,
    val appName: String,
    val packageName: String,
    val mode: CleanupMode,
    val originalSizeBytes: Long,
    val cleanedSizeBytes: Long,
    val findingsDetected: Int,
    val findingsRemoved: Int,
    val manifestComponentsRemoved: Int,
    val assetsStripped: Int,
    val dexMethodsStubbed: Int,
    val nativeLibsRemoved: Int,
    val outputPath: String,
    val backupPath: String,
    val outputSha256: String,
    val signatureVerified: Boolean,
    val signingSchemes: List<String>,
    val isSplitPackage: Boolean,
    val completedAtEpochMs: Long,
    val warnings: List<String> = emptyList()
)

@Serializable
data class SigningConfig(
    val alias: String,
    val keystorePath: String,
    val keystoreType: String = "PKCS12",
    val isCustomUserKey: Boolean = false,
    val certSha256: String = ""
)

@Serializable
data class AdNetworkSignature(
    val id: String,
    val name: String,
    val category: String = "AD_NETWORK",
    val packagePrefixes: List<String> = emptyList(),
    val manifestComponents: List<String> = emptyList(),
    val metaDataKeys: List<String> = emptyList(),
    val permissions: List<String> = emptyList(),
    val nativeLibs: List<String> = emptyList(),
    val assetPatterns: List<String> = emptyList(),
    val resourcePatterns: List<String> = emptyList(),
    val domains: List<String> = emptyList(),
    val initHooks: List<String> = emptyList()
)

@Serializable
data class SignatureDatabase(
    val schemaVersion: Int,
    val dbVersion: String,
    val updatedAt: String,
    val networks: List<AdNetworkSignature>,
    val falsePositiveExclusions: List<String> = emptyList()
)

@Serializable
data class AppSettings(
    val themeMode: String = "DARK",
    val languageTag: String = "en",
    val defaultCleanupMode: CleanupMode = CleanupMode.SAFE,
    val activeSigningAlias: String = "apkzero_default",
    val signatureDbVersion: String = "2026.11.1",
    val autoCleanTempFiles: Boolean = true
)

@Serializable
data class DashboardStats(
    val totalScans: Int = 0,
    val totalCleaned: Int = 0,
    val totalAdsRemoved: Int = 0,
    val totalBytesSaved: Long = 0L
)
