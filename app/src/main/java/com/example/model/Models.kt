package com.example.model

enum class WorkOperation(val displayTitle: String) {
    DECODE("APK Çözülüyor"),
    BUILD_SIGN("Derleniyor ve İmzalanıyor"),
    GITHUB_UPLOAD("GitHub'a Yükleniyor"),
    GITHUB_PULL("GitHub'dan Çekiliyor")
}

enum class LogLevel {
    INFO,
    WARN,
    ERROR,
    SUCCESS
}

data class LogEntry(
    val id: Long,
    val timestamp: String,
    val level: LogLevel,
    val message: String
)

data class FailedSyncFile(
    val relativePath: String,
    val reason: String,
    val sizeBytes: Long
)

data class ApkProject(
    val folderName: String,
    val folderPath: String,
    val fileCount: Int,
    val totalSizeBytes: Long,
    val lastModifiedMillis: Long,
    val packageName: String? = null,
    val versionName: String? = null,
    val signedApkPath: String? = null,
    val githubFolderUrl: String? = null
)

sealed interface WorkStatus {
    data object Idle : WorkStatus

    data class Running(
        val operation: WorkOperation,
        val progressPercent: Int,
        val stepMessage: String,
        val processedCount: Int = 0,
        val totalCount: Int = 0
    ) : WorkStatus

    data class Success(
        val operation: WorkOperation,
        val summary: String,
        val resultPathOrUrl: String? = null,
        val failedFiles: List<FailedSyncFile> = emptyList()
    ) : WorkStatus

    data class Error(
        val operation: WorkOperation,
        val title: String,
        val detail: String,
        val stackTrace: String,
        val failedFiles: List<FailedSyncFile> = emptyList()
    ) : WorkStatus
}

sealed interface GitHubAuthState {
    data object SignedOut : GitHubAuthState

    data class AwaitingCode(
        val userCode: String,
        val verificationUri: String,
        val expiresInSeconds: Int,
        val intervalSeconds: Int
    ) : GitHubAuthState

    data class SignedIn(
        val username: String,
        val avatarUrl: String? = null
    ) : GitHubAuthState
}

data class AppSettings(
    val workspacePath: String = "",
    val githubClientId: String = "",
    val githubRepoOwner: String = "",
    val githubRepoName: String = "",
    val githubBranch: String = "main",
    val customAapt2Path: String = "",
    val keystoreAlias: String = "apkcozucu",
    val keystoreSha256: String = "",
    val hasKeystore: Boolean = false
)
