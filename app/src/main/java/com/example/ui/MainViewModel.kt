package com.example.ui

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.SecurePreferencesRepository
import com.example.engine.ApkEngine
import com.example.engine.AutoKeystoreManager
import com.example.engine.StorageHelper
import com.example.github.GitHubAuthClient
import com.example.github.GitHubSyncEngine
import com.example.model.ApkProject
import com.example.model.AppSettings
import com.example.model.FailedSyncFile
import com.example.model.GitHubAuthState
import com.example.model.LogEntry
import com.example.model.LogLevel
import com.example.model.WorkOperation
import com.example.model.WorkStatus
import com.example.service.WorkCoordinator
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.io.File

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val prefsRepo = SecurePreferencesRepository(appContext)
    private val keystoreManager = AutoKeystoreManager(appContext, prefsRepo)
    private val apkEngine = ApkEngine(appContext, keystoreManager)
    private val authClient = GitHubAuthClient()
    private val syncEngine = GitHubSyncEngine(authClient.httpClient)

    private val _hasStoragePermission = MutableStateFlow(StorageHelper.hasAllFilesAccess(appContext))
    val hasStoragePermission: StateFlow<Boolean> = _hasStoragePermission.asStateFlow()

    private val _projects = MutableStateFlow<List<ApkProject>>(emptyList())
    val projects: StateFlow<List<ApkProject>> = _projects.asStateFlow()

    private val _activeProject = MutableStateFlow<ApkProject?>(null)
    val activeProject: StateFlow<ApkProject?> = _activeProject.asStateFlow()

    private val _settings = MutableStateFlow(
        AppSettings(
            workspacePath = StorageHelper.getWorkspaceRootDir().absolutePath,
            hasKeystore = keystoreManager.keystoreFile().exists()
        )
    )
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _aapt2Status = MutableStateFlow(apkEngine.inspectAapt2(null))
    val aapt2Status: StateFlow<ApkEngine.Aapt2Status> = _aapt2Status.asStateFlow()

    private val _authState = MutableStateFlow<GitHubAuthState>(GitHubAuthState.SignedOut)
    val authState: StateFlow<GitHubAuthState> = _authState.asStateFlow()

    private val _repositories = MutableStateFlow<List<GitHubAuthClient.GitHubRepoSummary>>(emptyList())
    val repositories: StateFlow<List<GitHubAuthClient.GitHubRepoSummary>> = _repositories.asStateFlow()

    private val _isLoadingRepos = MutableStateFlow(false)
    val isLoadingRepos: StateFlow<Boolean> = _isLoadingRepos.asStateFlow()

    private val _authError = MutableStateFlow<String?>(null)
    val authError: StateFlow<String?> = _authError.asStateFlow()

    val workStatus: StateFlow<WorkStatus> = WorkCoordinator.status
    val logs: StateFlow<List<LogEntry>> = WorkCoordinator.logs

    private var deviceFlowJob: Job? = null

    init {
        viewModelScope.launch {
            prefsRepo.stateFlow.collectLatest { stored ->
                _settings.value = AppSettings(
                    workspacePath = StorageHelper.getWorkspaceRootDir().absolutePath,
                    githubClientId = stored.githubClientId,
                    githubRepoOwner = stored.repoOwner,
                    githubRepoName = stored.repoName,
                    githubBranch = stored.repoBranch,
                    customAapt2Path = stored.customAapt2Path,
                    keystoreAlias = AutoKeystoreManager.KEY_ALIAS,
                    keystoreSha256 = stored.keystoreSha256,
                    hasKeystore = keystoreManager.keystoreFile().exists()
                )
                _aapt2Status.value = apkEngine.inspectAapt2(stored.customAapt2Path)

                if (stored.hasToken && stored.githubUsername.isNotBlank() && _authState.value !is GitHubAuthState.AwaitingCode) {
                    _authState.value = GitHubAuthState.SignedIn(
                        username = stored.githubUsername,
                        avatarUrl = stored.githubAvatarUrl.takeIf { it.isNotBlank() }
                    )
                } else if (!stored.hasToken && _authState.value is GitHubAuthState.SignedIn) {
                    _authState.value = GitHubAuthState.SignedOut
                }

                refreshProjects(preferredName = stored.activeProjectName)
            }
        }
    }

    fun refreshPermissionsAndProjects() {
        _hasStoragePermission.value = StorageHelper.hasAllFilesAccess(appContext)
        viewModelScope.launch {
            refreshProjects(preferredName = _activeProject.value?.folderName)
        }
    }

    private suspend fun refreshProjects(preferredName: String? = null) {
        if (!StorageHelper.hasAllFilesAccess(appContext)) {
            _projects.value = emptyList()
            _activeProject.value = null
            return
        }
        val metaMap = prefsRepo.getAllProjectMeta()
        val scanned = StorageHelper.scanProjects(metaMap)
        _projects.value = scanned
        val target = preferredName?.takeIf { it.isNotBlank() }
        _activeProject.value = scanned.firstOrNull { it.folderName == target } ?: scanned.firstOrNull()
    }

    fun selectProject(project: ApkProject) {
        _activeProject.value = project
        viewModelScope.launch {
            prefsRepo.saveActiveProject(project.folderName)
        }
    }

    fun deleteProject(project: ApkProject) {
        viewModelScope.launch {
            val dir = File(project.folderPath)
            if (dir.exists()) {
                dir.deleteRecursively()
                WorkCoordinator.appendLog(LogLevel.INFO, "Proje klasörü silindi: ${project.folderName}")
            }
            refreshProjects()
        }
    }

    fun decodeSelectedApk(uri: Uri) {
        if (!StorageHelper.hasAllFilesAccess(appContext)) {
            WorkCoordinator.appendLog(LogLevel.ERROR, "Tüm dosyalara erişim izni verilmeden APK çözülemez.")
            return
        }

        WorkCoordinator.launchWork(
            context = appContext,
            operation = WorkOperation.DECODE,
            onCompleted = { refreshProjects(preferredName = _activeProject.value?.folderName) }
        ) { updateProgress, log ->
            updateProgress(2, "APK önbelleğe kopyalanıyor...", 0, 1)
            val (tempApk, originalName) = StorageHelper.copyUriToTempApk(appContext, uri) { copied, total ->
                val pct = if (total > 0) ((copied * 12) / total).toInt().coerceIn(2, 14) else 8
                updateProgress(
                    pct,
                    "APK okunuyor: ${StorageHelper.formatBytes(copied)}",
                    0,
                    1
                )
            }

            try {
                val root = StorageHelper.ensureWorkspaceRoot()
                val folderName = StorageHelper.sanitizeFolderName(
                    originalName.removeSuffix(".apk").removeSuffix(".APK")
                )
                val outputDir = File(root, folderName)

                apkEngine.decodeApk(
                    apkFile = tempApk,
                    outputDir = outputDir,
                    onProgress = { pct, step ->
                        updateProgress(pct.coerceIn(15, 99), step, 0, 1)
                    },
                    onLog = log
                )

                val manifestInfo = StorageHelper.parseManifestInfo(File(outputDir, "AndroidManifest.xml"))
                prefsRepo.updateProjectMeta(folderName) { meta ->
                    meta.copy(
                        packageName = manifestInfo.first ?: meta.packageName,
                        versionName = manifestInfo.second ?: meta.versionName
                    )
                }
                prefsRepo.saveActiveProject(folderName)
                refreshProjects(preferredName = folderName)

                WorkStatus.Success(
                    operation = WorkOperation.DECODE,
                    summary = "$originalName başarıyla '${outputDir.name}' klasörüne çözüldü.",
                    resultPathOrUrl = outputDir.absolutePath
                )
            } finally {
                tempApk.delete()
            }
        }
    }

    fun buildAndSignActiveProject() {
        val project = _activeProject.value
        if (project == null) {
            WorkCoordinator.appendLog(LogLevel.ERROR, "Derlenecek aktif bir proje seçili değil.")
            return
        }
        if (!StorageHelper.hasAllFilesAccess(appContext)) {
            WorkCoordinator.appendLog(LogLevel.ERROR, "Tüm dosyalara erişim izni gerekli.")
            return
        }

        val customAapt2 = _settings.value.customAapt2Path
        WorkCoordinator.launchWork(
            context = appContext,
            operation = WorkOperation.BUILD_SIGN,
            onCompleted = { refreshProjects(preferredName = project.folderName) }
        ) { updateProgress, log ->
            val root = StorageHelper.ensureWorkspaceRoot()
            val projectDir = File(project.folderPath)
            val signedOut = File(root, "${project.folderName}_signed.apk")

            val resultFile = apkEngine.buildAndSignApk(
                projectDir = projectDir,
                outputSignedApk = signedOut,
                customAapt2Path = customAapt2,
                onProgress = { pct, step ->
                    updateProgress(pct, step, 0, 1)
                },
                onLog = log
            )

            prefsRepo.updateProjectMeta(project.folderName) { meta ->
                meta.copy(signedApkPath = resultFile.absolutePath)
            }
            _settings.value = _settings.value.copy(
                hasKeystore = keystoreManager.keystoreFile().exists()
            )
            refreshProjects(preferredName = project.folderName)

            WorkStatus.Success(
                operation = WorkOperation.BUILD_SIGN,
                summary = "Yeni imzalı APK oluşturuldu (${StorageHelper.formatBytes(resultFile.length())}).",
                resultPathOrUrl = resultFile.absolutePath
            )
        }
    }

    fun uploadActiveProjectToGitHub(onlyRetryFiles: List<FailedSyncFile>? = null) {
        val project = _activeProject.value
        if (project == null) {
            WorkCoordinator.appendLog(LogLevel.ERROR, "Yüklenecek aktif proje bulunamadı.")
            return
        }

        val cfg = _settings.value
        if (cfg.githubRepoOwner.isBlank() || cfg.githubRepoName.isBlank()) {
            WorkCoordinator.appendLog(LogLevel.ERROR, "Ayarlar'dan GitHub hedef depo (sahip/depo adı) seçilmelidir.")
            return
        }

        WorkCoordinator.launchWork(
            context = appContext,
            operation = WorkOperation.GITHUB_UPLOAD,
            onCompleted = { refreshProjects(preferredName = project.folderName) }
        ) { updateProgress, log ->
            val token = prefsRepo.getGitHubToken()
                ?: throw IllegalStateException("GitHub oturumu bulunamadı. Ayarlar'dan 'GitHub ile giriş yap' butonunu kullanın.")

            val target = GitHubSyncEngine.RepoTarget(
                owner = cfg.githubRepoOwner,
                repo = cfg.githubRepoName,
                branch = cfg.githubBranch.ifBlank { "main" }
            )

            val result = syncEngine.uploadProjectFolder(
                token = token,
                target = target,
                projectDir = File(project.folderPath),
                onlyRelativePaths = onlyRetryFiles?.map { it.relativePath }?.toSet(),
                onProgress = updateProgress,
                onLog = log
            )

            prefsRepo.updateProjectMeta(project.folderName) { meta ->
                meta.copy(githubFolderUrl = result.folderUrl)
            }
            refreshProjects(preferredName = project.folderName)

            if (result.failedFiles.isNotEmpty()) {
                WorkStatus.Success(
                    operation = WorkOperation.GITHUB_UPLOAD,
                    summary = "${result.uploadedCount} dosya yüklendi, ${result.skippedUnchangedCount} aynı kaldı, ${result.failedFiles.size} dosya başarısız oldu.",
                    resultPathOrUrl = result.folderUrl,
                    failedFiles = result.failedFiles
                )
            } else {
                WorkStatus.Success(
                    operation = WorkOperation.GITHUB_UPLOAD,
                    summary = "${result.uploadedCount} yeni/güncel dosya yüklendi (${result.skippedUnchangedCount} değişmemiş dosya atlandı).",
                    resultPathOrUrl = result.folderUrl
                )
            }
        }
    }

    fun pullActiveProjectFromGitHub(customFolderName: String? = null) {
        if (!StorageHelper.hasAllFilesAccess(appContext)) {
            WorkCoordinator.appendLog(LogLevel.ERROR, "Tüm dosyalara erişim izni gerekli.")
            return
        }
        val folderName = customFolderName?.trim()?.takeIf { it.isNotBlank() }
            ?: _activeProject.value?.folderName
        if (folderName.isNullOrBlank()) {
            WorkCoordinator.appendLog(LogLevel.ERROR, "Çekilecek proje klasörü seçili değil.")
            return
        }

        val cfg = _settings.value
        if (cfg.githubRepoOwner.isBlank() || cfg.githubRepoName.isBlank()) {
            WorkCoordinator.appendLog(LogLevel.ERROR, "Ayarlar'dan GitHub hedef depo seçilmelidir.")
            return
        }

        WorkCoordinator.launchWork(
            context = appContext,
            operation = WorkOperation.GITHUB_PULL,
            onCompleted = { refreshProjects(preferredName = folderName) }
        ) { updateProgress, log ->
            val token = prefsRepo.getGitHubToken()
                ?: throw IllegalStateException("GitHub oturumu bulunamadı. Ayarlar'dan giriş yapın.")

            val root = StorageHelper.ensureWorkspaceRoot()
            val projectDir = File(root, folderName)
            val target = GitHubSyncEngine.RepoTarget(
                owner = cfg.githubRepoOwner,
                repo = cfg.githubRepoName,
                branch = cfg.githubBranch.ifBlank { "main" }
            )

            val pullResult = syncEngine.pullProjectFolder(
                token = token,
                target = target,
                projectDir = projectDir,
                onProgress = updateProgress,
                onLog = log
            )

            val manifestInfo = StorageHelper.parseManifestInfo(File(projectDir, "AndroidManifest.xml"))
            val folderUrl = "https://github.com/${target.owner}/${target.repo}/tree/${target.branch}/$folderName"
            prefsRepo.updateProjectMeta(folderName) { meta ->
                meta.copy(
                    githubFolderUrl = folderUrl,
                    packageName = manifestInfo.first ?: meta.packageName,
                    versionName = manifestInfo.second ?: meta.versionName
                )
            }
            prefsRepo.saveActiveProject(folderName)
            refreshProjects(preferredName = folderName)

            WorkStatus.Success(
                operation = WorkOperation.GITHUB_PULL,
                summary = "${pullResult.updatedCount} dosya güncellendi, ${pullResult.deletedCount} silindi, ${pullResult.unchangedCount} aynı.",
                resultPathOrUrl = pullResult.folderPath,
                failedFiles = pullResult.failedFiles
            )
        }
    }

    fun startGitHubDeviceFlow(clientIdInput: String) {
        deviceFlowJob?.cancel()
        _authError.value = null
        val cleanClientId = clientIdInput.trim()

        deviceFlowJob = viewModelScope.launch {
            runCatching {
                prefsRepo.saveGitHubConfig(
                    clientId = cleanClientId,
                    repoOwner = _settings.value.githubRepoOwner,
                    repoName = _settings.value.githubRepoName,
                    branch = _settings.value.githubBranch
                )
                val device = authClient.requestDeviceCode(cleanClientId)
                _authState.value = GitHubAuthState.AwaitingCode(
                    userCode = device.userCode,
                    verificationUri = device.verificationUri,
                    expiresInSeconds = device.expiresIn,
                    intervalSeconds = device.interval
                )
                WorkCoordinator.appendLog(
                    LogLevel.INFO,
                    "GitHub Device Flow kodu hazır: ${device.userCode} (${device.verificationUri})"
                )

                val token = authClient.pollForAccessToken(
                    clientId = cleanClientId,
                    deviceCode = device.deviceCode,
                    initialIntervalSeconds = device.interval,
                    expiresInSeconds = device.expiresIn
                )
                val user = authClient.fetchAuthenticatedUser(token)
                prefsRepo.saveGitHubSession(token, user.login, user.avatarUrl)
                _authState.value = GitHubAuthState.SignedIn(user.login, user.avatarUrl)
                WorkCoordinator.appendLog(LogLevel.SUCCESS, "GitHub hesabı bağlandı: @${user.login}")
                loadRepositories()
            }.onFailure { err ->
                val msg = err.message ?: "GitHub girişi başarısız oldu."
                _authError.value = msg
                _authState.value = GitHubAuthState.SignedOut
                WorkCoordinator.appendLog(LogLevel.ERROR, "GitHub giriş hatası: $msg")
            }
        }
    }

    fun cancelDeviceFlow() {
        deviceFlowJob?.cancel()
        _authState.value = GitHubAuthState.SignedOut
    }

    fun signOutGitHub() {
        deviceFlowJob?.cancel()
        viewModelScope.launch {
            prefsRepo.clearGitHubSession()
            _repositories.value = emptyList()
            _authState.value = GitHubAuthState.SignedOut
            WorkCoordinator.appendLog(LogLevel.INFO, "GitHub oturumu kapatıldı.")
        }
    }

    fun saveSettings(
        clientId: String,
        repoOwner: String,
        repoName: String,
        branch: String,
        customAapt2Path: String
    ) {
        viewModelScope.launch {
            prefsRepo.saveGitHubConfig(clientId, repoOwner, repoName, branch)
            prefsRepo.saveCustomAapt2Path(customAapt2Path)
            _aapt2Status.value = apkEngine.inspectAapt2(customAapt2Path)
        }
    }

    fun loadRepositories() {
        viewModelScope.launch {
            _isLoadingRepos.value = true
            _authError.value = null
            runCatching {
                val token = prefsRepo.getGitHubToken()
                    ?: throw IllegalStateException("Önce GitHub ile giriş yapın.")
                authClient.listRepositories(token)
            }.onSuccess { list ->
                _repositories.value = list
            }.onFailure { err ->
                _authError.value = err.message ?: "Depolar listelenemedi."
            }
            _isLoadingRepos.value = false
        }
    }

    fun createAndSelectRepository(repoName: String, isPrivate: Boolean) {
        viewModelScope.launch {
            _isLoadingRepos.value = true
            _authError.value = null
            runCatching {
                val token = prefsRepo.getGitHubToken()
                    ?: throw IllegalStateException("Önce GitHub ile giriş yapın.")
                val created = authClient.createRepository(token, repoName, isPrivate)
                prefsRepo.saveGitHubConfig(
                    clientId = _settings.value.githubClientId,
                    repoOwner = created.owner,
                    repoName = created.name,
                    branch = created.defaultBranch
                )
                val list = authClient.listRepositories(token)
                _repositories.value = list
                created
            }.onSuccess { created ->
                WorkCoordinator.appendLog(LogLevel.SUCCESS, "GitHub deposu oluşturuldu ve seçildi: ${created.fullName}")
            }.onFailure { err ->
                _authError.value = err.message ?: "Depo oluşturulamadı."
            }
            _isLoadingRepos.value = false
        }
    }

    fun cancelActiveWork() {
        WorkCoordinator.cancelActiveWork()
    }

    fun clearLogs() {
        WorkCoordinator.clearLogs()
    }

    fun copyToClipboard(label: String, text: String) {
        val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(appContext, "Panoya kopyalandı", Toast.LENGTH_SHORT).show()
    }

    fun openUrlInBrowser(url: String) {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(intent)
        }.onFailure {
            Toast.makeText(appContext, "Tarayıcı açılamadı: ${it.message}", Toast.LENGTH_LONG).show()
        }
    }

    fun installOrShareSignedApk(apkPath: String) {
        val file = File(apkPath)
        if (!file.exists()) {
            Toast.makeText(appContext, "APK dosyası bulunamadı.", Toast.LENGTH_SHORT).show()
            return
        }
        runCatching {
            val uri = FileProvider.getUriForFile(
                appContext,
                "${appContext.packageName}.fileprovider",
                file
            )
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/vnd.android.package-archive"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val chooser = Intent.createChooser(intent, "İmzalı APK'yı Aç / Paylaş").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(chooser)
        }.onFailure {
            Toast.makeText(appContext, "Paylaşım açılamadı: ${it.message}", Toast.LENGTH_LONG).show()
        }
    }
}
