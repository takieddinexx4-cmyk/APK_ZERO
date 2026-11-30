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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.apkzero.app.R
import com.apkzero.data.LoadedScanSession
import com.apkzero.design.components.GlassBackdrop
import com.apkzero.design.components.GlassCard
import com.apkzero.design.components.GlowingButton
import com.apkzero.design.components.RiskBadge
import com.apkzero.design.theme.IceBlue
import com.apkzero.design.theme.StatusHighRisk
import com.apkzero.design.theme.StatusModerate
import com.apkzero.model.CleanupMode
import com.apkzero.model.CleanupPlan
import com.apkzero.model.ProcessingStage
import com.apkzero.model.ProcessingState
import com.apkzero.model.RiskLevel

@Composable
fun CleanupSetupScreen(
    session: LoadedScanSession?,
    defaultMode: CleanupMode,
    isSafeEligible: (String) -> Boolean,
    onBack: () -> Unit,
    onStartCleanup: (CleanupPlan) -> Unit
) {
    GlassBackdrop(modifier = Modifier.fillMaxSize()) {
        if (session == null) return@GlassBackdrop

        var mode by remember { mutableStateOf(defaultMode) }
        var selectedIds by remember(session.metadata.sessionId) {
            mutableStateOf(session.findings.filter { isSafeEligible(it.id) }.map { it.id }.toSet())
        }
        var highRiskConfirmed by remember { mutableStateOf(false) }
        var showConsentDialog by remember { mutableStateOf(false) }

        val activeList = if (mode == CleanupMode.SAFE) {
            session.findings.filter { isSafeEligible(it.id) }
        } else {
            session.findings.filter { it.id in selectedIds && !it.isProtected }
        }
        val hasHighRiskSelected = mode == CleanupMode.ADVANCED && activeList.any { it.riskLevel == RiskLevel.HIGH }

        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                    Text("Cleanup Setup", style = MaterialTheme.typography.headlineSmall)
                }
            }

            item {
                GlassCard {
                    Text("Cleanup Mode", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FilterChip(
                            selected = mode == CleanupMode.SAFE,
                            onClick = { mode = CleanupMode.SAFE },
                            label = { Text(stringResource(R.string.safe_mode)) }
                        )
                        FilterChip(
                            selected = mode == CleanupMode.ADVANCED,
                            onClick = { mode = CleanupMode.ADVANCED },
                            label = { Text(stringResource(R.string.advanced_mode)) }
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (mode == CleanupMode.SAFE)
                            "Removes only HIGH-confidence, SAFE-risk ad components & unreferenced assets with zero external dependents."
                        else
                            "Inspect dependency callers and toggle individual findings, including HIGH-risk .so removal and DEX stubbing.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            item {
                GlassCard {
                    Text("Before / After Preview", style = MaterialTheme.typography.titleMedium)
                    Text("Total detected findings: ${session.findings.size}")
                    Text("Scheduled for cleanup: ${activeList.size}")
                    Text("Dependency graph edges scanned: ${session.dependencyGraph.totalEdges}")
                    Text("Original backup preserved at all times.", color = IceBlue)
                }
            }

            if (mode == CleanupMode.ADVANCED) {
                items(session.findings, key = { it.id }) { finding ->
                    val checked = finding.id in selectedIds
                    GlassCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = checked,
                                enabled = !finding.isProtected,
                                onCheckedChange = { isChecked ->
                                    selectedIds = if (isChecked) selectedIds + finding.id else selectedIds - finding.id
                                }
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(finding.networkName, style = MaterialTheme.typography.titleMedium)
                                    RiskBadge(finding.riskLevel)
                                }
                                Text(finding.location, style = MaterialTheme.typography.labelMedium)
                                if (finding.dependents.isNotEmpty()) {
                                    Text(
                                        "Referenced by (${finding.dependentCount}): ${finding.dependents.take(3).joinToString()}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = StatusModerate
                                    )
                                }
                            }
                        }
                    }
                }

                if (hasHighRiskSelected) {
                    item {
                        GlassCard {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = highRiskConfirmed, onCheckedChange = { highRiskConfirmed = it })
                                Text(
                                    "I understand HIGH-risk actions (.so removal / DEX method stubbing) may affect app stability; backup restore is available.",
                                    color = StatusHighRisk,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        }
                    }
                }
            }

            item {
                GlowingButton(
                    text = "Build, Align & Sign Clean APK",
                    enabled = !hasHighRiskSelected || highRiskConfirmed,
                    onClick = { showConsentDialog = true },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        if (showConsentDialog) {
            AlertDialog(
                onDismissRequest = { showConsentDialog = false },
                title = { Text(stringResource(R.string.consent_title)) },
                text = { Text(stringResource(R.string.consent_body)) },
                confirmButton = {
                    TextButton(onClick = {
                        showConsentDialog = false
                        onStartCleanup(
                            CleanupPlan(
                                sessionId = session.metadata.sessionId,
                                mode = mode,
                                selectedFindingIds = activeList.map { it.id }.toSet(),
                                userConsentConfirmed = true,
                                highRiskConfirmed = highRiskConfirmed
                            )
                        )
                    }) {
                        Text(stringResource(R.string.consent_confirm))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showConsentDialog = false }) {
                        Text("Cancel")
                    }
                }
            )
        }
    }
}

@Composable
fun ProcessingScreen(
    state: ProcessingState,
    onCancel: () -> Unit,
    onCompleted: () -> Unit,
    onBack: () -> Unit
) {
    LaunchedEffect(state.stage) {
        if (state.stage == ProcessingStage.COMPLETED) {
            onCompleted()
        }
    }

    GlassBackdrop(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("Live Processing Pipeline", style = MaterialTheme.typography.headlineSmall)
            GlassCard {
                Text("Stage: ${state.stage.name}", style = MaterialTheme.typography.titleMedium, color = IceBlue)
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { state.progressFraction.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                    color = IceBlue
                )
                Spacer(Modifier.height(8.dp))
                Text(state.statusMessage, style = MaterialTheme.typography.bodyMedium)
                state.errorMessage?.let { err ->
                    Spacer(Modifier.height(6.dp))
                    Text("Error: $err", color = StatusHighRisk)
                }
            }

            GlassCard(modifier = Modifier.weight(1f)) {
                Text("Engine Log", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(state.logs) { line ->
                        Text("› $line", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                if (state.stage !in setOf(ProcessingStage.COMPLETED, ProcessingStage.FAILED, ProcessingStage.CANCELLED)) {
                    OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) {
                        Text("Cancel")
                    }
                } else {
                    OutlinedButton(onClick = onBack, modifier = Modifier.weight(1f)) {
                        Text("Back")
                    }
                }
            }
        }
    }
}
