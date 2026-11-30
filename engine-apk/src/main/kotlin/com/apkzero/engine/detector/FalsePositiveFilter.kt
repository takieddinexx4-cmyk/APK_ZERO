package com.apkzero.engine.detector

import com.apkzero.model.AdFinding
import com.apkzero.model.EvidenceType

class FalsePositiveFilter(
    private val excludedPrefixes: List<String>
) {
    private val defaultProtectedPrefixes = listOf(
        "com.google.firebase.analytics",
        "com.google.firebase.crashlytics",
        "com.google.firebase.auth",
        "com.google.firebase.messaging",
        "com.google.firebase.appcheck",
        "com.google.android.gms.auth",
        "com.google.android.gms.maps",
        "com.google.android.play.core.integrity",
        "com.android.vending.licensing",
        "com.android.billingclient",
        "io.sentry",
        "com.amplitude",
        "com.mixpanel",
        "okhttp3",
        "retrofit2"
    )

    private val allExcluded: List<String> = (defaultProtectedPrefixes + excludedPrefixes).distinct()

    fun isExcludedSymbol(symbol: String): Boolean {
        val normalized = symbol.removePrefix("L").replace('/', '.').removeSuffix(";")
        return allExcluded.any { prefix ->
            normalized.startsWith(prefix, ignoreCase = true)
        }
    }

    fun filterFindings(rawFindings: List<AdFinding>): List<AdFinding> {
        val signalsByNetwork: Map<String, Set<EvidenceType>> = rawFindings
            .groupBy { it.networkId }
            .mapValues { (_, list) -> list.map { it.evidenceType }.toSet() }

        return rawFindings.filter { finding ->
            if (!isExcludedSymbol(finding.location) && !isExcludedSymbol(finding.evidenceSnippet)) {
                true
            } else {
                // Only keep if corroborated by >= 2 independent ad signal categories and not protected
                val signalCount = signalsByNetwork[finding.networkId]?.size ?: 0
                !finding.isProtected && signalCount >= 2 && finding.evidenceType == EvidenceType.AD_DOMAIN
            }
        }
    }
}
