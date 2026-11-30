package com.apkzero.engine

import com.apkzero.engine.dependency.DependencyGraphAnalyzer
import com.apkzero.engine.detector.FalsePositiveFilter
import com.apkzero.engine.detector.IntegrityGuardDetector
import com.apkzero.model.AdFinding
import com.apkzero.model.Confidence
import com.apkzero.model.EvidenceType
import com.apkzero.model.RecommendedAction
import com.apkzero.model.RiskLevel
import com.apkzero.model.SignatureDatabase
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DetectionAndDependencyTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun signatureDatabaseParsesAndContainsAtLeast20Networks() {
        val assetFile = listOf(File("../core-data/src/main/assets/ad_signatures_v1.json"), File("core-data/src/main/assets/ad_signatures_v1.json")).first { it.exists() }
        assertTrue("Expected bundled ad_signatures_v1.json", assetFile.exists())
        val db = json.decodeFromString(SignatureDatabase.serializer(), assetFile.readText())
        assertEquals(1, db.schemaVersion)
        assertTrue("Expected >= 20 networks, got ${db.networks.size}", db.networks.size >= 20)
    }

    @Test
    fun falsePositiveFilterProtectsAnalyticsBillingAuthAndNetworking() {
        val filter = FalsePositiveFilter(emptyList())
        val raw = listOf(
            AdFinding(
                id = "1",
                networkId = "admob",
                networkName = "Google AdMob",
                evidenceType = EvidenceType.MANIFEST_COMPONENT,
                location = "com.google.android.gms.ads.AdActivity",
                evidenceSnippet = "AdActivity",
                confidence = Confidence.HIGH,
                riskLevel = RiskLevel.SAFE,
                recommendedAction = RecommendedAction.REMOVE_COMPONENT
            ),
            AdFinding(
                id = "2",
                networkId = "unknown",
                networkName = "FalsePositive",
                evidenceType = EvidenceType.DEX_CLASS,
                location = "com.google.firebase.analytics.FirebaseAnalytics",
                evidenceSnippet = "Analytics",
                confidence = Confidence.LOW,
                riskLevel = RiskLevel.HIGH,
                recommendedAction = RecommendedAction.REVIEW_MANUALLY
            ),
            AdFinding(
                id = "3",
                networkId = "unknown",
                networkName = "FalsePositive",
                evidenceType = EvidenceType.DEX_CLASS,
                location = "com.android.billingclient.api.BillingClient",
                evidenceSnippet = "Billing",
                confidence = Confidence.LOW,
                riskLevel = RiskLevel.HIGH,
                recommendedAction = RecommendedAction.REVIEW_MANUALLY
            ),
            AdFinding(
                id = "4",
                networkId = "unknown",
                networkName = "FalsePositive",
                evidenceType = EvidenceType.DEX_CLASS,
                location = "okhttp3.OkHttpClient",
                evidenceSnippet = "Networking",
                confidence = Confidence.LOW,
                riskLevel = RiskLevel.HIGH,
                recommendedAction = RecommendedAction.REVIEW_MANUALLY
            )
        )
        val filtered = filter.filterFindings(raw)
        assertEquals(1, filtered.size)
        assertEquals("1", filtered.first().id)
    }

    @Test
    fun dependencyScoringAndSafeModeEligibilityWorkCorrectly() {
        val analyzer = DependencyGraphAnalyzer()
        val manifestAd = AdFinding(
            id = "mf_1",
            networkId = "admob",
            networkName = "AdMob",
            evidenceType = EvidenceType.MANIFEST_COMPONENT,
            location = "com.google.android.gms.ads.AdActivity",
            evidenceSnippet = "AdActivity",
            confidence = Confidence.HIGH,
            riskLevel = RiskLevel.SAFE,
            recommendedAction = RecommendedAction.REMOVE_COMPONENT,
            dependentCount = 0
        )
        assertEquals(RiskLevel.SAFE, analyzer.scoreRisk(manifestAd, 0))
        assertEquals(RiskLevel.MODERATE, analyzer.scoreRisk(manifestAd, 2))
        assertEquals(RiskLevel.HIGH, analyzer.scoreRisk(manifestAd, 5))
        assertTrue(analyzer.isSafeModeEligible(manifestAd))

        val nativeSo = manifestAd.copy(
            id = "so_1",
            evidenceType = EvidenceType.NATIVE_LIBRARY,
            riskLevel = RiskLevel.HIGH
        )
        assertEquals(RiskLevel.HIGH, analyzer.scoreRisk(nativeSo, 0))
        assertFalse(analyzer.isSafeModeEligible(nativeSo))
    }

    @Test
    fun integrityGuardMarksPlayIntegrityAndLvlProtected() {
        val guard = IntegrityGuardDetector()
        assertTrue(guard.isProtectedSymbol("com.google.android.play.core.integrity.IntegrityManager"))
        assertTrue(guard.isProtectedSymbol("com.android.vending.licensing.LicenseChecker"))
        assertTrue(guard.isProtectedSymbol("com.android.billingclient.api.BillingClient"))
        assertFalse(guard.isProtectedSymbol("com.google.android.gms.ads.AdActivity"))
    }
}
