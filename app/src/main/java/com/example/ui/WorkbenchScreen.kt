package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FolderCopy
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.engine.ApkEngine
import com.example.engine.StorageHelper
import com.example.model.ApkProject
import com.example.model.AppSettings
import com.example.model.FailedSyncFile
import com.example.model.GitHubAuthState
import com.example.model.LogEntry
import com.example.model.LogLevel
import com.example.model.WorkStatus
import com.example.ui.theme.MintSuccess

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkbenchScreen(
    hasStoragePermission: Boolean,
    activeProject: ApkProject?,
    projectCount: Int,
    settings: AppSettings,
    aapt2Status: ApkEngine.Aapt2Status,
    authState: GitHubAuthState,
    workStatus: WorkStatus,
    logs: List<LogEntry>,
    onGrantStoragePermission: () -> Unit,
    onPickApkClick: () -> Unit,
    onUploadGitHubClick: () -> Unit,
    onPullGitHubClick: () -> Unit,
    onBuildAndSignClick: () -> Unit,
    onRetryFailedUploads: (List<FailedSyncFile>) -> Unit,
    onCancelWork: () -> Unit,
    onClearLogs: () -> Unit,
    onCopyText: (label: String, text: String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onShareSignedApk: (String) -> Unit,
    onOpenProjects: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val isRunning = workStatus is WorkStatus.Running

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                title = {
                    Column {
                        Text("APK Çözücü", style = MaterialTheme.typography.titleLarge)
                        Text(
                            text = "Apktool 3.0.3 • GitHub • İmzalama",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = onOpenProjects,
                        modifier = Modifier.testTag("open_projects_button")
                    ) {
                        BadgedBox(
                            badge = {
                                if (projectCount > 0) {
                                    Badge { Text(projectCount.toString()) }
                                }
                            }
                        ) {
                            Icon(Icons.Outlined.FolderCopy, contentDescription = "Projeler")
                        }
                    }
                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.testTag("open_settings_button")
                    ) {
                        Icon(Icons.Outlined.Settings, contentDescription = "Ayarlar")
                    }
                }
            )
        }
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp)
        ) {
            val isTabletWide = maxWidth >= 820.dp

            if (isTabletWide) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .weight(0.47f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        LeftActionColumn(
                            hasStoragePermission = hasStoragePermission,
                            activeProject = activeProject,
                            settings = settings,
                            aapt2Status = aapt2Status,
                            authState = authState,
                            isRunning = isRunning,
                            onGrantStoragePermission = onGrantStoragePermission,
                            onPickApkClick = onPickApkClick,
                            onUploadGitHubClick = onUploadGitHubClick,
                            onPullGitHubClick = onPullGitHubClick,
                            onBuildAndSignClick = onBuildAndSignClick,
                            onCopyText = onCopyText,
                            onOpenUrl = onOpenUrl,
                            onShareSignedApk = onShareSignedApk,
                            onOpenProjects = onOpenProjects,
                            onOpenSettings = onOpenSettings
                        )
                    }
                    Column(
                        modifier = Modifier
                            .weight(0.53f)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        StatusAndConsoleColumn(
                            workStatus = workStatus,
                            logs = logs,
                            modifier = Modifier.fillMaxSize(),
                            onCancelWork = onCancelWork,
                            onRetryFailedUploads = onRetryFailedUploads,
                            onClearLogs = onClearLogs,
                            onCopyText = onCopyText,
                            onOpenUrl = onOpenUrl,
                            onShareSignedApk = onShareSignedApk
                        )
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    LeftActionColumn(
                        hasStoragePermission = hasStoragePermission,
                        activeProject = activeProject,
                        settings = settings,
                        aapt2Status = aapt2Status,
                        authState = authState,
                        isRunning = isRunning,
                        onGrantStoragePermission = onGrantStoragePermission,
                        onPickApkClick = onPickApkClick,
                        onUploadGitHubClick = onUploadGitHubClick,
                        onPullGitHubClick = onPullGitHubClick,
                        onBuildAndSignClick = onBuildAndSignClick,
                        onCopyText = onCopyText,
                        onOpenUrl = onOpenUrl,
                        onShareSignedApk = onShareSignedApk,
                        onOpenProjects = onOpenProjects,
                        onOpenSettings = onOpenSettings
                    )
                    StatusAndConsoleColumn(
                        workStatus = workStatus,
                        logs = logs,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 340.dp, max = 520.dp),
                        onCancelWork = onCancelWork,
                        onRetryFailedUploads = onRetryFailedUploads,
                        onClearLogs = onClearLogs,
                        onCopyText = onCopyText,
                        onOpenUrl = onOpenUrl,
                        onShareSignedApk = onShareSignedApk
                    )
                }
            }
        }
    }
}

@Composable
private fun LeftActionColumn(
    hasStoragePermission: Boolean,
    activeProject: ApkProject?,
    settings: AppSettings,
    aapt2Status: ApkEngine.Aapt2Status,
    authState: GitHubAuthState,
    isRunning: Boolean,
    onGrantStoragePermission: () -> Unit,
    onPickApkClick: () -> Unit,
    onUploadGitHubClick: () -> Unit,
    onPullGitHubClick: () -> Unit,
    onBuildAndSignClick: () -> Unit,
    onCopyText: (String, String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onShareSignedApk: (String) -> Unit,
    onOpenProjects: () -> Unit,
    onOpenSettings: () -> Unit
) {
    if (!hasStoragePermission) {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f)),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.width(8.dp))
                    Text("Tüm Dosyalara Erişim İzni Gerekli", style = MaterialTheme.typography.titleMedium)
                }
                Text(
                    text = "Çözülen APK klasörlerini Documents/ApkCozucu konumuna yazabilmek ve okuyabilmek için tüm dosyalara erişim izni verin.",
                    style = MaterialTheme.typography.bodySmall
                )
                Button(
                    onClick = onGrantStoragePermission,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("grant_storage_button")
                ) {
                    Text("Tüm Dosyalara Erişim İzni Ver")
                }
            }
        }
    }

    // Active Project Card
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Android, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text("Aktif Proje", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = onOpenProjects) {
                    Text("Değiştir")
                }
            }

            if (activeProject == null) {
                Text(
                    text = "Henüz aktif proje yok. 'APK Seç ve Çöz' butonuna dokunarak başlayın.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Konum: ${settings.workspacePath}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Text(
                    text = activeProject.folderName,
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                val pkgLine = listOfNotNull(activeProject.packageName, activeProject.versionName).joinToString(" • ")
                if (pkgLine.isNotBlank()) {
                    Text(
                        text = pkgLine,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
                Text(
                    text = "${activeProject.fileCount} dosya • ${StorageHelper.formatBytes(activeProject.totalSizeBytes)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = activeProject.folderPath,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = { onCopyText("Proje Klasörü", activeProject.folderPath) },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(Icons.Outlined.ContentCopy, contentDescription = "Klasör Yolunu Kopyala", modifier = Modifier.size(16.dp))
                        }
                    }
                }

                if (!activeProject.githubFolderUrl.isNullOrBlank()) {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.35f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = activeProject.githubFolderUrl,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = { onCopyText("GitHub Linki", activeProject.githubFolderUrl) },
                                modifier = Modifier
                                    .size(36.dp)
                                    .testTag("copy_github_link_button")
                            ) {
                                Icon(Icons.Outlined.ContentCopy, contentDescription = "GitHub Linkini Kopyala", modifier = Modifier.size(16.dp))
                            }
                            IconButton(
                                onClick = { onOpenUrl(activeProject.githubFolderUrl) },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = "Tarayıcıda Aç", modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }

                if (!activeProject.signedApkPath.isNullOrBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Son İmzalı APK hazır",
                            style = MaterialTheme.typography.labelMedium,
                            color = MintSuccess,
                            modifier = Modifier.weight(1f)
                        )
                        FilledTonalButton(
                            onClick = { onShareSignedApk(activeProject.signedApkPath) },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Aç / Paylaş")
                        }
                    }
                }
            }
        }
    }

    // 4 Primary Action Buttons
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("İşlemler", style = MaterialTheme.typography.titleMedium)

            ActionPrimaryButton(
                text = "APK Seç ve Çöz",
                subtitle = "1. Aşama • smali, XML, res, assets ve lib çıkarılır",
                icon = Icons.Filled.FolderOpen,
                enabled = hasStoragePermission && !isRunning,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                testTag = "btn_decode_apk",
                onClick = onPickApkClick
            )

            ActionPrimaryButton(
                text = "GitHub'a Yükle",
                subtitle = if (settings.githubRepoOwner.isNotBlank() && settings.githubRepoName.isNotBlank()) {
                    "2. Aşama • ${settings.githubRepoOwner}/${settings.githubRepoName}"
                } else {
                    "2. Aşama • Ayarlardan GitHub hesabı ve depo seçin"
                },
                icon = Icons.Filled.CloudUpload,
                enabled = hasStoragePermission && activeProject != null && !isRunning,
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                testTag = "btn_upload_github",
                onClick = {
                    if (authState !is GitHubAuthState.SignedIn || settings.githubRepoName.isBlank()) {
                        onOpenSettings()
                    } else {
                        onUploadGitHubClick()
                    }
                }
            )

            ActionPrimaryButton(
                text = "GitHub'dan Çek",
                subtitle = "Düzenlenmiş dosyaları GitHub'dan klasöre geri indir",
                icon = Icons.Filled.CloudDownload,
                enabled = hasStoragePermission && activeProject != null && !isRunning,
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                contentColor = MaterialTheme.colorScheme.onSurface,
                testTag = "btn_pull_github",
                onClick = {
                    if (authState !is GitHubAuthState.SignedIn || settings.githubRepoName.isBlank()) {
                        onOpenSettings()
                    } else {
                        onPullGitHubClick()
                    }
                }
            )

            ActionPrimaryButton(
                text = "Derle ve İmzala",
                subtitle = if (aapt2Status.available) {
                    "Apktool Build + ZipAlign + ApkSig (Otomatik Keystore)"
                } else {
                    "Uyarı: AAPT2 ikilisi eksik (Ayarlar'a bakın)"
                },
                icon = Icons.Filled.Build,
                enabled = hasStoragePermission && activeProject != null && !isRunning,
                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                testTag = "btn_build_sign",
                onClick = onBuildAndSignClick
            )
        }
    }
}

@Composable
private fun ActionPrimaryButton(
    text: String,
    subtitle: String,
    icon: ImageVector,
    enabled: Boolean,
    containerColor: Color,
    contentColor: Color,
    testTag: String,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = MaterialTheme.shapes.medium,
        colors = ButtonDefaults.buttonColors(
            containerColor = containerColor,
            contentColor = contentColor
        ),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag)
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = text, style = MaterialTheme.typography.titleMedium)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun StatusAndConsoleColumn(
    workStatus: WorkStatus,
    logs: List<LogEntry>,
    modifier: Modifier = Modifier,
    onCancelWork: () -> Unit,
    onRetryFailedUploads: (List<FailedSyncFile>) -> Unit,
    onClearLogs: () -> Unit,
    onCopyText: (String, String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onShareSignedApk: (String) -> Unit
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Status Card
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(
                1.dp,
                when (workStatus) {
                    is WorkStatus.Error -> MaterialTheme.colorScheme.error
                    is WorkStatus.Success -> MintSuccess.copy(alpha = 0.7f)
                    is WorkStatus.Running -> MaterialTheme.colorScheme.primary
                    WorkStatus.Idle -> MaterialTheme.colorScheme.outline
                }
            )
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when (workStatus) {
                    WorkStatus.Idle -> {
                        Text("İşlem Durumu", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Hazır. İşlemler arka planda ve bellek dostu şekilde yürütülür.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    is WorkStatus.Running -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = workStatus.operation.displayTitle,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "%${workStatus.progressPercent}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        LinearProgressIndicator(
                            progress = { (workStatus.progressPercent / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = workStatus.stepMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(8.dp))
                            OutlinedButton(
                                onClick = onCancelWork,
                                modifier = Modifier.testTag("cancel_work_button")
                            ) {
                                Icon(Icons.Outlined.Cancel, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("İptal")
                            }
                        }
                    }

                    is WorkStatus.Success -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = MintSuccess)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "${workStatus.operation.displayTitle} Tamamlandı",
                                style = MaterialTheme.typography.titleMedium,
                                color = MintSuccess
                            )
                        }
                        Text(text = workStatus.summary, style = MaterialTheme.typography.bodyMedium)

                        workStatus.resultPathOrUrl?.let { res ->
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                FilledTonalButton(
                                    onClick = { onCopyText("Sonuç", res) }
                                ) {
                                    Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(if (res.startsWith("http")) "Linki Kopyala" else "Yolu Kopyala")
                                }
                                if (res.startsWith("http")) {
                                    OutlinedButton(onClick = { onOpenUrl(res) }) {
                                        Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("GitHub'da Aç")
                                    }
                                } else if (res.endsWith(".apk")) {
                                    OutlinedButton(onClick = { onShareSignedApk(res) }) {
                                        Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("APK'yı Aç / Paylaş")
                                    }
                                }
                            }
                        }

                        if (workStatus.failedFiles.isNotEmpty()) {
                            FailedFilesBox(
                                failedFiles = workStatus.failedFiles,
                                onRetry = { onRetryFailedUploads(workStatus.failedFiles) }
                            )
                        }
                    }

                    is WorkStatus.Error -> {
                        var showTrace by remember(workStatus) { mutableStateOf(false) }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = workStatus.title,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = {
                                    onCopyText("Hata Detayı", "${workStatus.detail}\n\n${workStatus.stackTrace}")
                                }
                            ) {
                                Icon(Icons.Outlined.ContentCopy, contentDescription = "Hatayı Kopyala")
                            }
                        }
                        Text(
                            text = workStatus.detail,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        TextButton(onClick = { showTrace = !showTrace }) {
                            Text(if (showTrace) "Teknik İzlemeyi Gizle" else "Teknik Ayrıntıyı Göster")
                        }
                        AnimatedVisibility(visible = showTrace) {
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.background,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 160.dp)
                            ) {
                                Text(
                                    text = workStatus.stackTrace.take(3000),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier
                                        .verticalScroll(rememberScrollState())
                                        .padding(10.dp)
                                )
                            }
                        }
                        if (workStatus.failedFiles.isNotEmpty()) {
                            FailedFilesBox(
                                failedFiles = workStatus.failedFiles,
                                onRetry = { onRetryFailedUploads(workStatus.failedFiles) }
                            )
                        }
                    }
                }
            }
        }

        // Live Console Card
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("İşlem Günlüğü", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    IconButton(
                        onClick = {
                            val all = logs.joinToString("\n") { "[${it.timestamp}] ${it.message}" }
                            onCopyText("İşlem Günlüğü", all)
                        },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = "Günlüğü Kopyala", modifier = Modifier.size(18.dp))
                    }
                    IconButton(
                        onClick = onClearLogs,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(Icons.Outlined.DeleteSweep, contentDescription = "Günlüğü Temizle", modifier = Modifier.size(18.dp))
                    }
                }
                HorizontalDivider()

                val listState = rememberLazyListState()
                LaunchedEffect(logs.size) {
                    if (logs.isNotEmpty()) {
                        listState.animateScrollToItem(logs.lastIndex)
                    }
                }

                if (logs.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Gerçek apktool, zipalign, apksig ve GitHub kayıtları burada görünecek.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.65f))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(logs, key = { it.id }) { entry ->
                            val color = when (entry.level) {
                                LogLevel.ERROR -> MaterialTheme.colorScheme.error
                                LogLevel.WARN -> MaterialTheme.colorScheme.tertiary
                                LogLevel.SUCCESS -> MintSuccess
                                LogLevel.INFO -> MaterialTheme.colorScheme.onSurface
                            }
                            Text(
                                text = "[${entry.timestamp}] ${entry.message}",
                                style = MaterialTheme.typography.labelSmall,
                                color = color
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FailedFilesBox(
    failedFiles: List<FailedSyncFile>,
    onRetry: () -> Unit
) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.3f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Başarısız Dosyalar (${failedFiles.size})",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = onRetry,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("retry_failed_files_button")
                ) {
                    Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Yeniden Dene")
                }
            }
            failedFiles.take(12).forEach { failed ->
                Text(
                    text = "• ${failed.relativePath}: ${failed.reason}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            }
            if (failedFiles.size > 12) {
                Text(
                    text = "... ve ${failedFiles.size - 12} dosya daha",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
