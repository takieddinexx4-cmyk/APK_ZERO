package com.apkzero.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.apkzero.data.LoadedScanSession
import com.apkzero.design.components.ConfidenceChip
import com.apkzero.design.components.GlassBackdrop
import com.apkzero.design.components.GlassCard
import com.apkzero.design.components.GlowingButton
import com.apkzero.design.components.RiskBadge
import com.apkzero.design.theme.IceBlue
import com.apkzero.design.theme.StatusModerate

@Composable
fun AnalyzerScreen(
    session: LoadedScanSession?,
    onBack: () -> Unit,
    onContinueToDetection: () -> Unit
) {
    GlassBackdrop(modifier = Modifier.fillMaxSize()) {
        if (session == null) {
            Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
                Text("Loading APK analysis...")
            }
            return@GlassBackdrop
        }
        val meta = session.metadata
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                    Column {
                        Text(meta.appName, style = MaterialTheme.typography.headlineSmall)
                        Text(meta.packageName, style = MaterialTheme.typography.labelMedium, color = IceBlue)
                    }
                }
            }

            item {
                GlassCard {
                    Text("Package Metadata", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Text("Version: ${meta.versionName} (${meta.versionCode})")
                    Text("SDK Levels: minSdk ${meta.minSdk} / targetSdk ${meta.targetSdk}")
                    Text("Size: ${"%.2f".format(meta.fileSizeBytes / (1024.0 * 1024.0))} MB")
                    Text("DEX Files: ${meta.dexCount} • Native Libs: ${meta.nativeLibs.size}")
                    Text("ABIs: ${meta.abis.ifEmpty { listOf("universal/none") }.joinToString(", ")}")
                    Text("Components: ${meta.activities.size} activities, ${meta.services.size} services, ${meta.receivers.size} receivers, ${meta.providers.size} providers")
                    Text("Permissions: ${meta.permissions.size}")
                    Spacer(Modifier.height(6.dp))
                    Text("Cert SHA-256: ${meta.certSha256}", style = MaterialTheme.typography.labelMedium)
                }
            }

            if (meta.isSplitArchive) {
                item {
                    GlassCard {
                        Text("Split Archive (${meta.splits.size} APKs)", style = MaterialTheme.typography.titleMedium)
                        meta.splits.forEach { split ->
                            Text("• ${split.fileName} (${split.sizeBytes / 1024} KB)${if (split.isBase) " [BASE]" else ""}")
                        }
                        if (meta.obbEntries.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "Notice: ${meta.obbEntries.size} OBB file(s) detected. Android 11+ Scoped Storage prevents auto-installing OBBs.",
                                color = StatusModerate
                            )
                        }
                    }
                }
            }

            if (meta.integrityWarnings.isNotEmpty()) {
                item {
                    GlassCard {
                        Text("Protected Integrity / Licensing / Pinning Warnings", style = MaterialTheme.typography.titleMedium, color = StatusModerate)
                        Spacer(Modifier.height(6.dp))
                        meta.integrityWarnings.forEach { warn ->
                            Text("• ${warn.sdkName}: ${warn.message}", style = MaterialTheme.typography.bodyMedium)
                            Spacer(Modifier.height(4.dp))
                        }
                    }
                }
            }

            item {
                GlowingButton(
                    text = "Inspect ${session.findings.size} Ad SDK Findings",
                    onClick = onContinueToDetection,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
fun DetectionScreen(
    session: LoadedScanSession?,
    filteredFalsePositives: Int,
    onBack: () -> Unit,
    onProceedToCleanup: () -> Unit
) {
    GlassBackdrop(modifier = Modifier.fillMaxSize()) {
        if (session == null) return@GlassBackdrop
        val grouped = session.findings.groupBy { it.networkName }

        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                    Column {
                        Text("Ad SDK Detection", style = MaterialTheme.typography.headlineSmall)
                        Text(
                            "${session.findings.size} findings across ${grouped.size} networks • $filteredFalsePositives false positives excluded",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            grouped.forEach { (networkName, findings) ->
                item {
                    Text(
                        text = "$networkName (${findings.size})",
                        style = MaterialTheme.typography.titleMedium,
                        color = IceBlue
                    )
                }
                items(findings, key = { it.id }) { finding ->
                    GlassCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(finding.evidenceType.name, style = MaterialTheme.typography.labelMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                ConfidenceChip(finding.confidence)
                                RiskBadge(finding.riskLevel)
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(finding.location, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            finding.evidenceSnippet,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "Action: ${finding.recommendedAction.name} • Callers: ${finding.dependentCount}",
                            style = MaterialTheme.typography.labelMedium,
                            color = IceBlue
                        )
                    }
                }
            }

            item {
                GlowingButton(
                    text = "Configure Cleanup (Safe / Advanced)",
                    onClick = onProceedToCleanup,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}
