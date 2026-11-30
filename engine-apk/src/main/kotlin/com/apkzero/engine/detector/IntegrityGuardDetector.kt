package com.apkzero.engine.detector

import com.apkzero.model.ApkMetadata
import com.apkzero.model.IntegrityWarning

class IntegrityGuardDetector {

    private data class ProtectedRule(
        val sdkName: String,
        val prefix: String,
        val category: String,
        val message: String,
        val protectedFromMod: Boolean
    )

    private val rules = listOf(
        ProtectedRule(
            sdkName = "Google Play Integrity API",
            prefix = "com.google.android.play.core.integrity",
            category = "INTEGRITY",
            message = "Play Integrity verification detected. Left strictly untouched; re-signing may cause server-side integrity checks to fail.",
            protectedFromMod = true
        ),
        ProtectedRule(
            sdkName = "Google Play Licensing (LVL)",
            prefix = "com.android.vending.licensing",
            category = "LICENSING",
            message = "Play Licensing (LVL) detected. APK ZERO never bypasses or modifies licensing checks.",
            protectedFromMod = true
        ),
        ProtectedRule(
            sdkName = "Google Play Billing",
            prefix = "com.android.billingclient",
            category = "BILLING",
            message = "In-app billing SDK detected. Strictly protected and excluded from all modifications.",
            protectedFromMod = true
        ),
        ProtectedRule(
            sdkName = "SafetyNet Attestation",
            prefix = "com.google.android.gms.safetynet",
            category = "INTEGRITY",
            message = "SafetyNet attestation code detected. Left untouched.",
            protectedFromMod = true
        ),
        ProtectedRule(
            sdkName = "Huawei IAP / DRM",
            prefix = "com.huawei.hms.iap",
            category = "BILLING",
            message = "Huawei IAP detected. Left strictly untouched.",
            protectedFromMod = true
        ),
        ProtectedRule(
            sdkName = "Google Sign-In / OAuth",
            prefix = "com.google.android.gms.auth",
            category = "CERT_PINNED",
            message = "Google Sign-In relies on the app's SHA-1 signing certificate. Re-signing with a new key may break login.",
            protectedFromMod = true
        ),
        ProtectedRule(
            sdkName = "Google Maps SDK",
            prefix = "com.google.android.gms.maps",
            category = "CERT_PINNED",
            message = "Google Maps API keys are often restricted by SHA-1 certificate fingerprint and may fail after re-signing.",
            protectedFromMod = true
        ),
        ProtectedRule(
            sdkName = "Firebase App Check",
            prefix = "com.google.firebase.appcheck",
            category = "INTEGRITY",
            message = "Firebase App Check verifies app attestation and signing certificate. Left untouched.",
            protectedFromMod = true
        )
    )

    fun detect(metadata: ApkMetadata, observedDexPrefixes: Set<String>): List<IntegrityWarning> {
        val combinedSymbols = buildList {
            addAll(metadata.activities)
            addAll(metadata.services)
            addAll(metadata.receivers)
            addAll(metadata.providers)
            addAll(metadata.metaDataKeys)
            addAll(metadata.permissions)
            addAll(observedDexPrefixes)
        }
        val warnings = mutableListOf<IntegrityWarning>()
        for (rule in rules) {
            val matched = combinedSymbols.any { sym ->
                sym.contains(rule.prefix, ignoreCase = true)
            }
            if (matched) {
                warnings.add(
                    IntegrityWarning(
                        sdkName = rule.sdkName,
                        packagePrefix = rule.prefix,
                        category = rule.category,
                        message = rule.message,
                        isProtectedFromModification = rule.protectedFromMod
                    )
                )
            }
        }
        return warnings
    }

    fun isProtectedSymbol(symbol: String): Boolean {
        val normalized = symbol.removePrefix("L").replace('/', '.').removeSuffix(";")
        return rules.any { normalized.startsWith(it.prefix, ignoreCase = true) }
    }
}
