package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.ui.MainViewModel
import com.example.ui.ProjectsScreen
import com.example.ui.SettingsScreen
import com.example.ui.WorkbenchScreen
import com.example.ui.theme.ApkWorkbenchTheme

private object Routes {
    const val WORKBENCH = "workbench"
    const val PROJECTS = "projects"
    const val SETTINGS = "settings"
}

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ApkWorkbenchTheme(darkTheme = true) {
                val navController = rememberNavController()
                val lifecycleOwner = LocalLifecycleOwner.current

                val hasStoragePermission by viewModel.hasStoragePermission.collectAsStateWithLifecycle()
                val projects by viewModel.projects.collectAsStateWithLifecycle()
                val activeProject by viewModel.activeProject.collectAsStateWithLifecycle()
                val settings by viewModel.settings.collectAsStateWithLifecycle()
                val aapt2Status by viewModel.aapt2Status.collectAsStateWithLifecycle()
                val authState by viewModel.authState.collectAsStateWithLifecycle()
                val authError by viewModel.authError.collectAsStateWithLifecycle()
                val repositories by viewModel.repositories.collectAsStateWithLifecycle()
                val isLoadingRepos by viewModel.isLoadingRepos.collectAsStateWithLifecycle()
                val workStatus by viewModel.workStatus.collectAsStateWithLifecycle()
                val logs by viewModel.logs.collectAsStateWithLifecycle()

                // APK File Picker
                val apkPickerLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument()
                ) { uri ->
                    if (uri != null) {
                        viewModel.decodeSelectedApk(uri)
                    }
                }

                // Legacy Storage Permission Launcher (Android <= 10)
                val legacyStorageLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestMultiplePermissions()
                ) {
                    viewModel.refreshPermissionsAndProjects()
                }

                // Notification Permission Launcher (Android 13+) for Foreground Service progress
                val notificationPermissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) { /* Foreground service still executes work even if notification is denied */ }

                LaunchedEffect(Unit) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        val granted = ContextCompat.checkSelfPermission(
                            this@MainActivity,
                            Manifest.permission.POST_NOTIFICATIONS
                        ) == PackageManager.PERMISSION_GRANTED
                        if (!granted) {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }
                }

                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME) {
                            viewModel.refreshPermissionsAndProjects()
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose {
                        lifecycleOwner.lifecycle.removeObserver(observer)
                    }
                }

                val requestStoragePermission: () -> Unit = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        val intent = Intent(
                            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.parse("package:$packageName")
                        )
                        runCatching { startActivity(intent) }.onFailure {
                            startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                        }
                    } else {
                        legacyStorageLauncher.launch(
                            arrayOf(
                                Manifest.permission.READ_EXTERNAL_STORAGE,
                                Manifest.permission.WRITE_EXTERNAL_STORAGE
                            )
                        )
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = Routes.WORKBENCH
                ) {
                    composable(Routes.WORKBENCH) {
                        WorkbenchScreen(
                            hasStoragePermission = hasStoragePermission,
                            activeProject = activeProject,
                            projectCount = projects.size,
                            settings = settings,
                            aapt2Status = aapt2Status,
                            authState = authState,
                            workStatus = workStatus,
                            logs = logs,
                            onGrantStoragePermission = requestStoragePermission,
                            onPickApkClick = {
                                apkPickerLauncher.launch(
                                    arrayOf("application/vnd.android.package-archive", "*/*")
                                )
                            },
                            onUploadGitHubClick = { viewModel.uploadActiveProjectToGitHub() },
                            onPullGitHubClick = { viewModel.pullActiveProjectFromGitHub() },
                            onBuildAndSignClick = { viewModel.buildAndSignActiveProject() },
                            onRetryFailedUploads = { failed ->
                                viewModel.uploadActiveProjectToGitHub(onlyRetryFiles = failed)
                            },
                            onCancelWork = { viewModel.cancelActiveWork() },
                            onClearLogs = { viewModel.clearLogs() },
                            onCopyText = { label, text -> viewModel.copyToClipboard(label, text) },
                            onOpenUrl = { url -> viewModel.openUrlInBrowser(url) },
                            onShareSignedApk = { path -> viewModel.installOrShareSignedApk(path) },
                            onOpenProjects = { navController.navigate(Routes.PROJECTS) },
                            onOpenSettings = { navController.navigate(Routes.SETTINGS) }
                        )
                    }

                    composable(Routes.PROJECTS) {
                        BackHandler { navController.popBackStack() }
                        ProjectsScreen(
                            projects = projects,
                            activeProject = activeProject,
                            workspacePath = settings.workspacePath,
                            onSelectProject = { viewModel.selectProject(it) },
                            onDeleteProject = { viewModel.deleteProject(it) },
                            onPullNamedFolder = { folderName ->
                                viewModel.pullActiveProjectFromGitHub(customFolderName = folderName)
                            },
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(Routes.SETTINGS) {
                        BackHandler { navController.popBackStack() }
                        SettingsScreen(
                            settings = settings,
                            hasStoragePermission = hasStoragePermission,
                            aapt2Status = aapt2Status,
                            authState = authState,
                            authError = authError,
                            repositories = repositories,
                            isLoadingRepos = isLoadingRepos,
                            onRequestStoragePermission = requestStoragePermission,
                            onStartDeviceFlow = { viewModel.startGitHubDeviceFlow(it) },
                            onCancelDeviceFlow = { viewModel.cancelDeviceFlow() },
                            onSignOutGitHub = { viewModel.signOutGitHub() },
                            onLoadRepositories = { viewModel.loadRepositories() },
                            onCreateRepository = { name, isPrivate ->
                                viewModel.createAndSelectRepository(name, isPrivate)
                            },
                            onSaveSettings = { clientId, owner, repo, branch, aapt2 ->
                                viewModel.saveSettings(clientId, owner, repo, branch, aapt2)
                            },
                            onCopyText = { label, text -> viewModel.copyToClipboard(label, text) },
                            onOpenUrl = { url -> viewModel.openUrlInBrowser(url) },
                            onBack = { navController.popBackStack() }
                        )
                    }
                }
            }
        }
    }
}
