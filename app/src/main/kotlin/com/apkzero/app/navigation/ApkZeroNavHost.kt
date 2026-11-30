package com.apkzero.app.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.apkzero.app.ui.screens.AnalyzerScreen
import com.apkzero.app.ui.screens.CleanupSetupScreen
import com.apkzero.app.ui.screens.DetectionScreen
import com.apkzero.app.ui.screens.HistoryScreen
import com.apkzero.app.ui.screens.HomeScreen
import com.apkzero.app.ui.screens.ProcessingScreen
import com.apkzero.app.ui.screens.ResultsScreen
import com.apkzero.app.ui.screens.SettingsScreen
import com.apkzero.app.ui.screens.SplashScreen
import com.apkzero.app.viewmodel.ApkZeroViewModel

object Routes {
    const val SPLASH = "splash"
    const val HOME = "home"
    const val ANALYZER = "analyzer/{sessionId}"
    const val DETECTION = "detection/{sessionId}"
    const val CLEANUP_SETUP = "cleanup_setup/{sessionId}"
    const val PROCESSING = "processing/{sessionId}"
    const val RESULTS = "results/{sessionId}"
    const val HISTORY = "history"
    const val SETTINGS = "settings"

    fun analyzer(id: String) = "analyzer/$id"
    fun detection(id: String) = "detection/$id"
    fun cleanupSetup(id: String) = "cleanup_setup/$id"
    fun processing(id: String) = "processing/$id"
    fun results(id: String) = "results/$id"
}

@Composable
fun ApkZeroNavHost(
    viewModel: ApkZeroViewModel,
    onPickApk: ((String) -> Unit) -> Unit,
    onExportFile: (sourcePath: String, suggestedName: String) -> Unit,
    onPickSignatureJson: () -> Unit
) {
    val navController = rememberNavController()
    val stats by viewModel.dashboardStats.collectAsStateWithLifecycle()
    val scanHistory by viewModel.scanHistory.collectAsStateWithLifecycle()
    val cleanupHistory by viewModel.cleanupHistory.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val currentSession by viewModel.currentSession.collectAsStateWithLifecycle()
    val currentReport by viewModel.currentReport.collectAsStateWithLifecycle()
    val isImporting by viewModel.isImporting.collectAsStateWithLifecycle()
    val filteredFp by viewModel.filteredFalsePositives.collectAsStateWithLifecycle()
    val processingState by viewModel.processingState.collectAsStateWithLifecycle()
    val storageUsage by viewModel.storageUsage.collectAsStateWithLifecycle()

    NavHost(navController = navController, startDestination = Routes.SPLASH) {
        composable(Routes.SPLASH) {
            SplashScreen(onFinished = {
                navController.navigate(Routes.HOME) {
                    popUpTo(Routes.SPLASH) { inclusive = true }
                }
            })
        }

        composable(Routes.HOME) {
            HomeScreen(
                stats = stats,
                recentScans = scanHistory,
                isImporting = isImporting,
                onPickApk = { onPickApk { sid -> navController.navigate(Routes.analyzer(sid)) } },
                onOpenSession = { sid ->
                    viewModel.loadSession(sid)
                    navController.navigate(Routes.analyzer(sid))
                },
                onOpenHistory = { navController.navigate(Routes.HISTORY) },
                onOpenSettings = {
                    viewModel.refreshStorageUsage()
                    navController.navigate(Routes.SETTINGS)
                }
            )
        }

        composable(
            route = Routes.ANALYZER,
            arguments = listOf(navArgument("sessionId") { type = NavType.StringType })
        ) { entry ->
            val sid = entry.arguments?.getString("sessionId").orEmpty()
            LaunchedEffect(sid) { viewModel.loadSession(sid) }
            AnalyzerScreen(
                session = currentSession,
                onBack = { navController.popBackStack() },
                onContinueToDetection = { navController.navigate(Routes.detection(sid)) }
            )
        }

        composable(
            route = Routes.DETECTION,
            arguments = listOf(navArgument("sessionId") { type = NavType.StringType })
        ) { entry ->
            val sid = entry.arguments?.getString("sessionId").orEmpty()
            DetectionScreen(
                session = currentSession,
                filteredFalsePositives = filteredFp,
                onBack = { navController.popBackStack() },
                onProceedToCleanup = { navController.navigate(Routes.cleanupSetup(sid)) }
            )
        }

        composable(
            route = Routes.CLEANUP_SETUP,
            arguments = listOf(navArgument("sessionId") { type = NavType.StringType })
        ) { entry ->
            val sid = entry.arguments?.getString("sessionId").orEmpty()
            CleanupSetupScreen(
                session = currentSession,
                defaultMode = settings.defaultCleanupMode,
                isSafeEligible = { viewModel.isSafeModeEligible(it) },
                onBack = { navController.popBackStack() },
                onStartCleanup = { plan ->
                    viewModel.startCleanup(plan) {
                        navController.navigate(Routes.processing(sid))
                    }
                }
            )
        }

        composable(
            route = Routes.PROCESSING,
            arguments = listOf(navArgument("sessionId") { type = NavType.StringType })
        ) { entry ->
            val sid = entry.arguments?.getString("sessionId").orEmpty()
            LaunchedEffect(sid) { viewModel.observeWork(sid) }
            ProcessingScreen(
                state = processingState,
                onCancel = { viewModel.cancelCleanup(sid) },
                onCompleted = {
                    navController.navigate(Routes.results(sid)) {
                        popUpTo(Routes.PROCESSING) { inclusive = true }
                    }
                },
                onBack = { navController.popBackStack() }
            )
        }

        composable(
            route = Routes.RESULTS,
            arguments = listOf(navArgument("sessionId") { type = NavType.StringType })
        ) { entry ->
            val sid = entry.arguments?.getString("sessionId").orEmpty()
            LaunchedEffect(sid) { viewModel.loadSession(sid) }
            ResultsScreen(
                report = currentReport,
                onExportCleaned = onExportFile,
                onRestoreBackup = onExportFile,
                onShare = { viewModel.shareOutputFile(it) },
                onInstall = { path, isSplit -> viewModel.installOutputFile(path, isSplit) },
                onDone = {
                    navController.navigate(Routes.HOME) {
                        popUpTo(Routes.HOME) { inclusive = true }
                    }
                }
            )
        }

        composable(Routes.HISTORY) {
            HistoryScreen(
                scans = scanHistory,
                cleanups = cleanupHistory,
                onBack = { navController.popBackStack() },
                onOpenScan = { sid ->
                    viewModel.loadSession(sid)
                    navController.navigate(Routes.analyzer(sid))
                },
                onOpenResult = { sid ->
                    viewModel.loadSession(sid)
                    navController.navigate(Routes.results(sid))
                },
                onDeleteSession = { viewModel.deleteSession(it) }
            )
        }

        composable(Routes.SETTINGS) {
            SettingsScreen(
                settings = settings,
                storageUsage = storageUsage,
                canRollbackSignatures = viewModel.canRollbackSignatures(),
                onBack = { navController.popBackStack() },
                onSetTheme = { viewModel.setThemeMode(it) },
                onSetLanguage = { viewModel.setLanguage(it) },
                onSetDefaultMode = { viewModel.setDefaultMode(it) },
                onImportSignatureDb = onPickSignatureJson,
                onRollbackSignatureDb = { viewModel.rollbackSignatureDatabase() },
                onClearTempFiles = { viewModel.clearTempStorage() }
            )
        }
    }
}
