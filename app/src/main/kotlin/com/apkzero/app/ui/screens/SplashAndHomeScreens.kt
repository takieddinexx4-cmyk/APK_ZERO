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
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.apkzero.app.R
import com.apkzero.data.db.ScanSessionEntity
import com.apkzero.design.brand.ApkZeroLogo
import com.apkzero.design.components.GlassBackdrop
import com.apkzero.design.components.GlassCard
import com.apkzero.design.components.GlowingButton
import com.apkzero.design.components.SectionHeaderRow
import com.apkzero.design.components.StatMetricTile
import com.apkzero.design.theme.IceBlue
import com.apkzero.model.DashboardStats
import kotlinx.coroutines.delay

@Composable
fun SplashScreen(onFinished: () -> Unit) {
    LaunchedEffect(Unit) {
        delay(1200)
        onFinished()
    }
    GlassBackdrop(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            ApkZeroLogo(size = 116.dp, animated = true)
            Spacer(modifier = Modifier.height(20.dp))
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineLarge,
                color = IceBlue
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.tagline),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun HomeScreen(
    stats: DashboardStats,
    recentScans: List<ScanSessionEntity>,
    isImporting: Boolean,
    onPickApk: () -> Unit,
    onOpenSession: (String) -> Unit,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit
) {
    GlassBackdrop(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ApkZeroLogo(size = 40.dp)
                        Column {
                            Text("APK ZERO", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                            Text(
                                stringResource(R.string.tagline),
                                style = MaterialTheme.typography.labelMedium,
                                color = IceBlue
                            )
                        }
                    }
                    Row {
                        IconButton(onClick = onOpenHistory) {
                            Icon(Icons.Default.History, contentDescription = "History")
                        }
                        IconButton(onClick = onOpenSettings) {
                            Icon(Icons.Default.Settings, contentDescription = "Settings")
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    StatMetricTile("Total Scans", stats.totalScans.toString(), Modifier.weight(1f))
                    StatMetricTile("Cleaned APKs", stats.totalCleaned.toString(), Modifier.weight(1f))
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    StatMetricTile("Ads Removed", stats.totalAdsRemoved.toString(), Modifier.weight(1f))
                    StatMetricTile("Space Saved", "${stats.totalBytesSaved / 1024} KB", Modifier.weight(1f))
                }
            }

            item {
                GlassCard {
                    Text("Local Offline APK Auditor & Cleaner", style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        "Inspects APKs, APKS, and XAPK bundles on-device with zero uploads. Never touches licensing, billing, or DRM.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    if (isImporting) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            CircularProgressIndicator(color = IceBlue)
                            Text("Importing & scanning APK locally...")
                        }
                    } else {
                        GlowingButton(
                            text = stringResource(R.string.import_apk),
                            onClick = onPickApk,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            item {
                SectionHeaderRow(
                    title = "Recent Analyses",
                    subtitle = "${recentScans.size} saved locally"
                )
            }

            if (recentScans.isEmpty()) {
                item {
                    GlassCard {
                        Text(
                            "No APKs analyzed yet. Tap '${stringResource(R.string.import_apk)}' to inspect your first package.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                items(recentScans.take(5), key = { it.sessionId }) { scan ->
                    GlassCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenSession(scan.sessionId) }
                    ) {
                        Text(scan.appName, style = MaterialTheme.typography.titleMedium)
                        Text(
                            "${scan.packageName} • v${scan.versionName} • ${scan.findingsCount} ad signals",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
