package com.apkzero.app.ui.screens

import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.apkzero.app.R
import com.apkzero.data.db.CleanupRecordEntity
import com.apkzero.data.db.ScanSessionEntity
import com.apkzero.data.storage.StorageUsageInfo
import com.apkzero.design.components.GlassBackdrop
import com.apkzero.design.components.GlassCard
import com.apkzero.design.components.GlowingButton
import com.apkzero.design.theme.IceBlue
import com.apkzero.design.theme.StatusModerate
import com.apkzero.design.theme.StatusSafe
import com.apkzero.model.AppSettings
import com.apkzero.model.CleanupMode
import com.apkzero.model.CleanupReport

@Composable
fun ResultsScreen(
    report: CleanupReport?,
    onExportCleaned: (String, String) -> Unit,
    onRestoreBackup: (String, String) -> Unit,
    onShare: (String) -> Unit,
    onInstall: (String, Boolean) -> Unit,
    onDone: () -> Unit
) {
    GlassBackdrop(modifier = Modifier.fillMaxSize()) {
        if (report == null) {
            Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
                Text("No cleanup report available.")
            }
            return@GlassBackdrop
        }
        val deltaKb = (report.originalSizeBytes - report.cleanedSizeBytes) / 1024L

        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Text("Cleanup Results", style = MaterialTheme.typography.headlineSmall)
                Text("${report.appName} (${report.packageName})", color = IceBlue)
            }

            item {
                GlassCard {
                    Text(
                        if (report.signatureVerified) "VERIFIED SIGNATURE (${report.signingSchemes.joinToString("+")})"
                        else "UNVERIFIED",
                        color = StatusSafe,
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(Modifier.height(6.dp))
                    Text("Mode: ${report.mode.name}")
                    Text("Before: ${report.originalSizeBytes / 1024} KB → After: ${report.cleanedSizeBytes / 1024} KB (Δ ${deltaKb} KB)")
                    Text("Findings removed: ${report.findingsRemoved} / ${report.findingsDetected}")
                    Text("Manifest: ${report.manifestComponentsRemoved} • Assets: ${report.assetsStripped} • DEX stubs: ${report.dexMethodsStubbed} • .so: ${report.nativeLibsRemoved}")
                    Spacer(Modifier.height(6.dp))
                    Text("Output SHA-256: ${report.outputSha256}", style = MaterialTheme.typography.labelMedium)
                }
            }

            item {
                GlassCard {
                    Text("Important Signature Notice", style = MaterialTheme.typography.titleMedium, color = StatusModerate)
                    Spacer(Modifier.height(4.dp))
                    Text(stringResource(R.string.signature_notice), style = MaterialTheme.typography.bodyMedium)
                }
            }

            item {
                GlowingButton(
                    text = "Install Rebuilt Package",
                    onClick = { onInstall(report.outputPath, report.isSplitPackage) },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = {
                            val ext = if (report.isSplitPackage) "apks" else "apk"
                            onExportCleaned(report.outputPath, "${report.packageName}_clean.$ext")
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("Export (SAF)") }

                    OutlinedButton(
                        onClick = { onShare(report.outputPath) },
                        modifier = Modifier.weight(1f)
                    ) { Text("Share") }
                }
            }

            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { onRestoreBackup(report.backupPath, "${report.packageName}_backup.apk") },
                        modifier = Modifier.weight(1f)
                    ) { Text("Restore Backup") }

                    OutlinedButton(
                        onClick = onDone,
                        modifier = Modifier.weight(1f)
                    ) { Text("Home") }
                }
            }
        }
    }
}

@Composable
fun HistoryScreen(
    scans: List<ScanSessionEntity>,
    cleanups: List<CleanupRecordEntity>,
    onBack: () -> Unit,
    onOpenScan: (String) -> Unit,
    onOpenResult: (String) -> Unit,
    onDeleteSession: (String) -> Unit
) {
    GlassBackdrop(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                    Text("History", style = MaterialTheme.typography.headlineSmall)
                }
            }

            item {
                Text("Completed Cleanups (${cleanups.size})", style = MaterialTheme.typography.titleMedium, color = IceBlue)
            }
            items(cleanups, key = { "c_${it.sessionId}" }) { rec ->
                GlassCard(modifier = Modifier.fillMaxWidth().clickable { onOpenResult(rec.sessionId) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(rec.appName, style = MaterialTheme.typography.titleMedium)
                            Text("${rec.mode} • ${rec.findingsRemoved} removed • Verified: ${rec.signatureVerified}")
                        }
                        IconButton(onClick = { onDeleteSession(rec.sessionId) }) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete")
                        }
                    }
                }
            }

            item {
                Text("Saved Scans (${scans.size})", style = MaterialTheme.typography.titleMedium, color = IceBlue)
            }
            items(scans, key = { "s_${it.sessionId}" }) { scan ->
                GlassCard(modifier = Modifier.fillMaxWidth().clickable { onOpenScan(scan.sessionId) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(scan.appName, style = MaterialTheme.typography.titleMedium)
                            Text("${scan.packageName} • ${scan.findingsCount} ad signals")
                        }
                        IconButton(onClick = { onDeleteSession(scan.sessionId) }) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete")
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsScreen(
    settings: AppSettings,
    storageUsage: StorageUsageInfo,
    canRollbackSignatures: Boolean,
    onBack: () -> Unit,
    onSetTheme: (String) -> Unit,
    onSetLanguage: (String) -> Unit,
    onSetDefaultMode: (CleanupMode) -> Unit,
    onImportSignatureDb: () -> Unit,
    onRollbackSignatureDb: () -> Unit,
    onClearTempFiles: () -> Unit
) {
    GlassBackdrop(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                    Text("Settings", style = MaterialTheme.typography.headlineSmall)
                }
            }

            item {
                GlassCard {
                    Text("Appearance", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("DARK", "LIGHT", "SYSTEM").forEach { mode ->
                            FilterChip(
                                selected = settings.themeMode == mode,
                                onClick = { onSetTheme(mode) },
                                label = { Text(mode) }
                            )
                        }
                    }
                }
            }

            item {
                GlassCard {
                    Text("Language (RTL / LTR)", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = settings.languageTag == "en",
                            onClick = { onSetLanguage("en") },
                            label = { Text("English (LTR)") }
                        )
                        FilterChip(
                            selected = settings.languageTag == "ar",
                            onClick = { onSetLanguage("ar") },
                            label = { Text("العربية (RTL)") }
                        )
                    }
                }
            }

            item {
                GlassCard {
                    Text("Default Cleanup Mode", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = settings.defaultCleanupMode == CleanupMode.SAFE,
                            onClick = { onSetDefaultMode(CleanupMode.SAFE) },
                            label = { Text("Safe") }
                        )
                        FilterChip(
                            selected = settings.defaultCleanupMode == CleanupMode.ADVANCED,
                            onClick = { onSetDefaultMode(CleanupMode.ADVANCED) },
                            label = { Text("Advanced") }
                        )
                    }
                }
            }

            item {
                GlassCard {
                    Text("Signing Key Manager", style = MaterialTheme.typography.titleMedium)
                    Text("Active Alias: ${settings.activeSigningAlias} (AES-256-GCM encrypted PKCS#12)")
                    Text(
                        "Passwords are encrypted using Android Keystore MasterKey and excluded from cloud backup.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            item {
                GlassCard {
                    Text("Signature Database (v${settings.signatureDbVersion})", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onClick = onImportSignatureDb) { Text("Update JSON") }
                        OutlinedButton(
                            onClick = onRollbackSignatureDb,
                            enabled = canRollbackSignatures
                        ) { Text("Rollback") }
                    }
                }
            }

            item {
                GlassCard {
                    Text("Storage & Diagnostics", style = MaterialTheme.typography.titleMedium)
                    Text("Backups: ${storageUsage.backupsBytes / 1024} KB • Exports: ${storageUsage.exportsBytes / 1024} KB • Temp: ${storageUsage.tempBytes / 1024} KB")
                    Text("Available Device Space: ${storageUsage.availableBytes / (1024 * 1024)} MB")
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = onClearTempFiles) { Text("Clear Temp Cache") }
                }
            }

            item {
                GlassCard {
                    Text("About APK ZERO", style = MaterialTheme.typography.titleMedium)
                    Text("v1.0.0 • Offline Local Developer & Privacy Tool • Min SDK 26 / Target SDK 35")
                    Text("Engine: ARSCLib 1.4.0 • smali-dexlib2 3.0.9 • apksig 8.7.3 • Pure-Kotlin 16KB Aligned ZIP")
                }
            }
        }
    }
}
