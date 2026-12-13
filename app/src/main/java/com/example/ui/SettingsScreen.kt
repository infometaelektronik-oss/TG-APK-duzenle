package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Login
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.engine.ApkEngine
import com.example.github.GitHubAuthClient
import com.example.model.AppSettings
import com.example.model.GitHubAuthState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    hasStoragePermission: Boolean,
    aapt2Status: ApkEngine.Aapt2Status,
    authState: GitHubAuthState,
    authError: String?,
    repositories: List<GitHubAuthClient.GitHubRepoSummary>,
    isLoadingRepos: Boolean,
    onRequestStoragePermission: () -> Unit,
    onStartDeviceFlow: (clientId: String) -> Unit,
    onCancelDeviceFlow: () -> Unit,
    onSignOutGitHub: () -> Unit,
    onLoadRepositories: () -> Unit,
    onCreateRepository: (name: String, isPrivate: Boolean) -> Unit,
    onSaveSettings: (clientId: String, owner: String, repo: String, branch: String, aapt2: String) -> Unit,
    onCopyText: (label: String, text: String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onBack: () -> Unit
) {
    var clientId by remember(settings.githubClientId) { mutableStateOf(settings.githubClientId) }
    var repoOwner by remember(settings.githubRepoOwner) { mutableStateOf(settings.githubRepoOwner) }
    var repoName by remember(settings.githubRepoName) { mutableStateOf(settings.githubRepoName) }
    var branch by remember(settings.githubBranch) { mutableStateOf(settings.githubBranch) }
    var customAapt2 by remember(settings.customAapt2Path) { mutableStateOf(settings.customAapt2Path) }
    var showCreateRepoDialog by remember { mutableStateOf(false) }

    LaunchedEffect(authState) {
        if (authState is GitHubAuthState.SignedIn && repositories.isEmpty()) {
            onLoadRepositories()
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("settings_back_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Geri")
                    }
                },
                title = { Text("Ayarlar ve Bağlantılar", style = MaterialTheme.typography.titleLarge) },
                actions = {
                    TextButton(
                        onClick = {
                            onSaveSettings(clientId, repoOwner, repoName, branch, customAapt2)
                            onBack()
                        },
                        modifier = Modifier.testTag("save_settings_button")
                    ) {
                        Text("Kaydet")
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 760.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // 1. Storage & Workspace Location Card
                SettingsSectionCard(
                    title = "Depolama ve Klasör Konumu",
                    icon = Icons.Outlined.Folder
                ) {
                    Text(
                        text = "Çözülen APK klasörleri ve imzalı APK dosyaları burada saklanır:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = settings.workspacePath,
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = { onCopyText("Klasör Yolu", settings.workspacePath) }
                            ) {
                                Icon(Icons.Outlined.ContentCopy, contentDescription = "Yolu Kopyala")
                            }
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = if (hasStoragePermission) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline,
                            contentDescription = null,
                            tint = if (hasStoragePermission) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                        )
                        Text(
                            text = if (hasStoragePermission) {
                                "Tüm dosyalara erişim izni aktif"
                            } else {
                                "Tüm dosyalara erişim izni verilmemiş"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        if (!hasStoragePermission) {
                            Button(
                                onClick = onRequestStoragePermission,
                                modifier = Modifier.testTag("settings_grant_storage_button")
                            ) {
                                Text("İzin Ver")
                            }
                        }
                    }
                }

                // 2. GitHub Device Flow Authentication Card
                SettingsSectionCard(
                    title = "GitHub Hesabı (OAuth Device Flow)",
                    icon = Icons.Outlined.Storage
                ) {
                    OutlinedTextField(
                        value = clientId,
                        onValueChange = { clientId = it },
                        label = { Text("GitHub OAuth App Client ID") },
                        placeholder = { Text("Örn: Ov23liXXXXXXXXXXXXXX") },
                        supportingText = {
                            Text("GitHub Developer Settings > OAuth Apps içinde 'Enable Device Flow' kutusunu işaretleyip Client ID alın (secret gerekmez).")
                        },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("github_client_id_input")
                    )

                    when (authState) {
                        is GitHubAuthState.SignedOut -> {
                            Button(
                                onClick = { onStartDeviceFlow(clientId) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("github_login_button")
                            ) {
                                Icon(Icons.AutoMirrored.Outlined.Login, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("GitHub ile giriş yap")
                            }
                        }

                        is GitHubAuthState.AwaitingCode -> {
                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.35f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Text(
                                        text = "Tarayıcıda GitHub Onayı Bekleniyor",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.secondary
                                    )
                                    Text(
                                        text = "Aşağıdaki kodu kopyalayıp GitHub doğrulama sayfasına girin:",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Text(
                                            text = authState.userCode,
                                            style = MaterialTheme.typography.headlineMedium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        OutlinedButton(
                                            onClick = { onCopyText("GitHub Kodu", authState.userCode) }
                                        ) {
                                            Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Kodu Kopyala")
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Button(
                                            onClick = {
                                                onCopyText("GitHub Kodu", authState.userCode)
                                                onOpenUrl(authState.verificationUri)
                                            }
                                        ) {
                                            Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Tarayıcıyı Aç")
                                        }
                                        TextButton(onClick = onCancelDeviceFlow) {
                                            Text("İptal")
                                        }
                                    }
                                }
                            }
                        }

                        is GitHubAuthState.SignedIn -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    Icons.Outlined.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Spacer(Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Bağlı hesap: @${authState.username}",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "OAuth token Android Keystore ile şifreli saklanıyor.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                OutlinedButton(
                                    onClick = onSignOutGitHub,
                                    modifier = Modifier.testTag("github_logout_button")
                                ) {
                                    Icon(Icons.AutoMirrored.Outlined.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Çıkış")
                                }
                            }
                        }
                    }

                    if (!authError.isNullOrBlank()) {
                        Text(
                            text = authError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }

                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                    Text("Tek Ana Depo (Repository) Ayarı", style = MaterialTheme.typography.titleMedium)

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = repoOwner,
                            onValueChange = { repoOwner = it },
                            label = { Text("Kullanıcı / Org") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = repoName,
                            onValueChange = { repoName = it },
                            label = { Text("Depo Adı") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    OutlinedTextField(
                        value = branch,
                        onValueChange = { branch = it },
                        label = { Text("Dal (Branch)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (authState is GitHubAuthState.SignedIn) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = onLoadRepositories,
                                enabled = !isLoadingRepos
                            ) {
                                if (isLoadingRepos) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                } else {
                                    Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                }
                                Spacer(Modifier.width(6.dp))
                                Text("Depolarımı Getir")
                            }
                            OutlinedButton(onClick = { showCreateRepoDialog = true }) {
                                Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Yeni Depo Oluştur")
                            }
                        }

                        if (repositories.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = "Hızlı Depo Seçimi:",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                repositories.take(8).forEach { repo ->
                                    val selected = repo.owner == repoOwner && repo.name == repoName
                                    Surface(
                                        shape = MaterialTheme.shapes.small,
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
                                        } else {
                                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                                        },
                                        border = BorderStroke(
                                            1.dp,
                                            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                repoOwner = repo.owner
                                                repoName = repo.name
                                                branch = repo.defaultBranch
                                                onSaveSettings(clientId, repo.owner, repo.name, repo.defaultBranch, customAapt2)
                                            }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = repo.fullName,
                                                style = MaterialTheme.typography.labelMedium,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Text(
                                                text = if (repo.isPrivate) "Gizli" else "Açık",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 3. Engine & Keystore Card
                SettingsSectionCard(
                    title = "Apktool Motoru ve İmzalama Anahtarı",
                    icon = Icons.Outlined.Key
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (aapt2Status.available) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline,
                            contentDescription = null,
                            tint = if (aapt2Status.available) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (aapt2Status.available) "AAPT2 Hazır (${aapt2Status.sourceLabel})" else "AAPT2 Bulunamadı",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = aapt2Status.path ?: aapt2Status.sourceLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    OutlinedTextField(
                        value = customAapt2,
                        onValueChange = { customAapt2 = it },
                        label = { Text("Özel AAPT2 Yolu (İsteğe Bağlı)") },
                        placeholder = { Text("Boş bırakılırsa gömülü libaapt2.so kullanılır") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                    Text(
                        text = if (settings.hasKeystore) {
                            "Otomatik PKCS12 Keystore: Hazır (takma ad: ${settings.keystoreAlias})"
                        } else {
                            "Otomatik PKCS12 Keystore: İlk imzalamada otomatik oluşturulacak"
                        },
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (settings.keystoreSha256.isNotBlank()) {
                        Text(
                            text = "SHA-256: ${settings.keystoreSha256}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }

    if (showCreateRepoDialog) {
        var newName by remember { mutableStateOf("apk-cozucu-projeler") }
        var isPrivate by remember { mutableStateOf(true) }
        AlertDialog(
            onDismissRequest = { showCreateRepoDialog = false },
            title = { Text("Yeni GitHub Deposu Oluştur") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        label = { Text("Depo Adı") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable { isPrivate = !isPrivate }
                    ) {
                        Checkbox(checked = isPrivate, onCheckedChange = { isPrivate = it })
                        Text("Gizli (Private) depo olarak oluştur")
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = newName.trim().isNotBlank(),
                    onClick = {
                        showCreateRepoDialog = false
                        onCreateRepository(newName.trim(), isPrivate)
                    }
                ) { Text("Oluştur") }
            },
            dismissButton = {
                TextButton(onClick = { showCreateRepoDialog = false }) { Text("İptal") }
            }
        )
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    content: @Composable () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(title, style = MaterialTheme.typography.titleMedium)
            }
            content()
        }
    }
}
