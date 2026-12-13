package com.example.github

import android.util.Base64
import com.example.model.FailedSyncFile
import com.example.model.LogLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest

class GitHubSyncEngine(
    private val httpClient: OkHttpClient = GitHubAuthClient.defaultHttpClient()
) {
    companion object {
        private const val API_BASE = "https://api.github.com"
        private const val MAX_GITHUB_FILE_BYTES = 95L * 1024L * 1024L // Safe margin under GitHub 100 MB limit
        private const val COMMIT_BATCH_SIZE = 350
        private const val REQUEST_PACING_MS = 90L
    }

    data class RepoTarget(
        val owner: String,
        val repo: String,
        val branch: String
    )

    data class UploadResult(
        val folderUrl: String,
        val uploadedCount: Int,
        val skippedUnchangedCount: Int,
        val failedFiles: List<FailedSyncFile>
    )

    data class PullResult(
        val folderPath: String,
        val updatedCount: Int,
        val deletedCount: Int,
        val unchangedCount: Int,
        val failedFiles: List<FailedSyncFile>
    )

    private data class RemoteTreeEntry(
        val path: String,
        val mode: String,
        val type: String,
        val sha: String
    )

    private data class LocalFileItem(
        val file: File,
        val relativePath: String,
        val repoPath: String,
        val sizeBytes: Long
    )

    suspend fun uploadProjectFolder(
        token: String,
        target: RepoTarget,
        projectDir: File,
        onlyRelativePaths: Set<String>? = null,
        onProgress: (percent: Int, step: String, processed: Int, total: Int) -> Unit,
        onLog: (LogLevel, String) -> Unit
    ): UploadResult = withContext(Dispatchers.IO) {
        val appFolder = projectDir.name
        val allLocal = collectLocalFiles(projectDir, appFolder)
        if (allLocal.isEmpty()) {
            throw IllegalStateException("Yüklenecek dosya bulunamadı: ${projectDir.absolutePath}")
        }

        val targetFiles = if (onlyRelativePaths != null) {
            allLocal.filter { it.relativePath in onlyRelativePaths }
        } else {
            allLocal
        }

        onProgress(3, "GitHub dal ve ağaç bilgisi alınıyor...", 0, targetFiles.size)
        onLog(LogLevel.INFO, "Hedef depo: ${target.owner}/${target.repo} (dal: ${target.branch}, klasör: $appFolder/)")

        val headCommitSha = ensureBranchExists(token, target, onLog)
        val baseTreeSha = fetchCommitTreeSha(token, target, headCommitSha)
        val (remoteEntries, isTruncated) = fetchRecursiveTree(token, target, baseTreeSha)
        val remoteBlobByPath = remoteEntries
            .filter { it.type == "blob" && it.path.startsWith("$appFolder/") }
            .associateBy { it.path }

        val failedFiles = mutableListOf<FailedSyncFile>()
        val preparedEntries = mutableListOf<Pair<LocalFileItem, String>>() // item -> blobSha
        var uploadedCount = 0
        var skippedUnchanged = 0

        for ((index, item) in targetFiles.withIndex()) {
            currentCoroutineContext().ensureActive()

            if (item.sizeBytes > MAX_GITHUB_FILE_BYTES) {
                val reason = "Dosya boyutu (${item.sizeBytes / (1024 * 1024)} MB) GitHub 100 MB sınırına çok yakın/üzerinde."
                failedFiles.add(FailedSyncFile(item.relativePath, reason, item.sizeBytes))
                onLog(LogLevel.WARN, "Atlandı (boyut sınırı): ${item.relativePath}")
                continue
            }

            val localGitSha = computeGitBlobSha1(item.file)
            val existingRemote = remoteBlobByPath[item.repoPath]
            if (existingRemote != null && existingRemote.sha == localGitSha) {
                preparedEntries.add(item to existingRemote.sha)
                skippedUnchanged++
            } else {
                val uploadOutcome = runCatching {
                    createBlobWithRetry(token, target, item.file) { waitMsg ->
                        onLog(LogLevel.WARN, waitMsg)
                    }
                }
                if (uploadOutcome.isSuccess) {
                    preparedEntries.add(item to uploadOutcome.getOrThrow())
                    uploadedCount++
                    delay(REQUEST_PACING_MS)
                } else {
                    val err = uploadOutcome.exceptionOrNull()?.message ?: "Bilinmeyen yükleme hatası"
                    failedFiles.add(FailedSyncFile(item.relativePath, err, item.sizeBytes))
                    onLog(LogLevel.ERROR, "Yüklenemedi (${item.relativePath}): $err")
                }
            }

            val processed = index + 1
            val pct = 8 + ((processed.toFloat() / targetFiles.size.coerceAtLeast(1)) * 78f).toInt()
            if (processed % 15 == 0 || processed == targetFiles.size) {
                onProgress(
                    pct.coerceIn(8, 86),
                    "Dosyalar aktarılıyor ($processed/${targetFiles.size})...",
                    processed,
                    targetFiles.size
                )
            }
        }

        if (preparedEntries.isEmpty() && failedFiles.isNotEmpty()) {
            throw IllegalStateException("Hiçbir dosya GitHub'a yüklenemedi. İlk hata: ${failedFiles.first().reason}")
        }

        onProgress(90, "GitHub ağaç ve commit oluşturuluyor...", targetFiles.size, targetFiles.size)

        var currentCommit = headCommitSha
        var currentTree = baseTreeSha
        val isRetryOnly = onlyRelativePaths != null

        if (preparedEntries.isNotEmpty()) {
            val chunks = preparedEntries.chunked(COMMIT_BATCH_SIZE)
            for ((chunkIndex, chunk) in chunks.withIndex()) {
                val isFinalFullSyncChunk = (chunkIndex == chunks.lastIndex) && !isRetryOnly && !isTruncated && failedFiles.isEmpty()

                val treeSha = if (isFinalFullSyncChunk) {
                    // Build exact full tree preserving other app folders and removing deleted files in this appFolder
                    val preservedOtherApps = remoteEntries.filter {
                        it.type == "blob" && !it.path.startsWith("$appFolder/")
                    }
                    val allEntries = buildMap<String, RemoteTreeEntry> {
                        for (other in preservedOtherApps) put(other.path, other)
                        // In case earlier chunks already committed part of this appFolder, include preparedEntries from all chunks
                        for ((item, sha) in preparedEntries) {
                            put(item.repoPath, RemoteTreeEntry(item.repoPath, "100644", "blob", sha))
                        }
                    }
                    createTree(token, target, baseTreeSha = null, entries = allEntries.values.toList())
                } else {
                    val chunkEntries = chunk.map { (item, sha) ->
                        RemoteTreeEntry(item.repoPath, "100644", "blob", sha)
                    }
                    createTree(token, target, baseTreeSha = currentTree, entries = chunkEntries)
                }

                if (treeSha != currentTree) {
                    val msg = if (chunks.size > 1) {
                        "APK Çözücü: $appFolder güncellendi (${chunkIndex + 1}/${chunks.size})"
                    } else {
                        "APK Çözücü: $appFolder klasörü senkronize edildi"
                    }
                    val newCommitSha = createCommit(token, target, msg, treeSha, currentCommit)
                    updateBranchRef(token, target, newCommitSha)
                    currentCommit = newCommitSha
                    currentTree = treeSha
                }
            }
        }

        val folderUrl = "https://github.com/${target.owner}/${target.repo}/tree/${target.branch}/$appFolder"
        onProgress(100, "GitHub yüklemesi tamamlandı", targetFiles.size, targetFiles.size)
        onLog(
            LogLevel.SUCCESS,
            "GitHub senkronizasyonu bitti: $uploadedCount yüklendi, $skippedUnchanged değişmemiş atlandı, ${failedFiles.size} başarısız."
        )

        UploadResult(
            folderUrl = folderUrl,
            uploadedCount = uploadedCount,
            skippedUnchangedCount = skippedUnchanged,
            failedFiles = failedFiles
        )
    }

    suspend fun pullProjectFolder(
        token: String,
        target: RepoTarget,
        projectDir: File,
        onProgress: (percent: Int, step: String, processed: Int, total: Int) -> Unit,
        onLog: (LogLevel, String) -> Unit
    ): PullResult = withContext(Dispatchers.IO) {
        val appFolder = projectDir.name
        if (!projectDir.exists()) projectDir.mkdirs()

        onProgress(5, "GitHub ağaç yapısı okunuyor...", 0, 1)
        val headCommitSha = fetchBranchHeadSha(token, target)
            ?: throw IllegalStateException("Depoda '${target.branch}' dalı bulunamadı.")
        val treeSha = fetchCommitTreeSha(token, target, headCommitSha)
        val (remoteEntries, _) = fetchRecursiveTree(token, target, treeSha)

        val remoteAppBlobs = remoteEntries.filter {
            it.type == "blob" && it.path.startsWith("$appFolder/")
        }

        if (remoteAppBlobs.isEmpty()) {
            throw IllegalStateException(
                "${target.owner}/${target.repo} (${target.branch}) içinde '$appFolder/' klasörü bulunamadı."
            )
        }

        onLog(LogLevel.INFO, "GitHub'dan ${remoteAppBlobs.size} dosya kontrol ediliyor ($appFolder/)...")

        val failedFiles = mutableListOf<FailedSyncFile>()
        var updatedCount = 0
        var unchangedCount = 0
        val expectedRelativePaths = HashSet<String>(remoteAppBlobs.size)

        for ((idx, entry) in remoteAppBlobs.withIndex()) {
            currentCoroutineContext().ensureActive()

            val relPath = entry.path.removePrefix("$appFolder/")
            if (relPath.contains("..")) continue
            expectedRelativePaths.add(relPath)

            val localFile = File(projectDir, relPath)
            val localSha = if (localFile.exists() && localFile.isFile) {
                computeGitBlobSha1(localFile)
            } else null

            if (localSha == entry.sha) {
                unchangedCount++
            } else {
                val downloadOutcome = runCatching {
                    downloadBlobToFileWithRetry(token, target, entry.sha, localFile) { warnMsg ->
                        onLog(LogLevel.WARN, warnMsg)
                    }
                }
                if (downloadOutcome.isSuccess) {
                    updatedCount++
                    delay(40L)
                } else {
                    val err = downloadOutcome.exceptionOrNull()?.message ?: "İndirme hatası"
                    failedFiles.add(FailedSyncFile(relPath, err, 0L))
                    onLog(LogLevel.ERROR, "İndirilemedi ($relPath): $err")
                }
            }

            val processed = idx + 1
            val pct = 10 + ((processed.toFloat() / remoteAppBlobs.size) * 84f).toInt()
            if (processed % 20 == 0 || processed == remoteAppBlobs.size) {
                onProgress(
                    pct.coerceIn(10, 94),
                    "Dosyalar çekiliyor ($processed/${remoteAppBlobs.size})...",
                    processed,
                    remoteAppBlobs.size
                )
            }
        }

        // Remove local files that no longer exist on GitHub (only if pull had no failures)
        var deletedCount = 0
        if (failedFiles.isEmpty()) {
            val localFiles = collectLocalFiles(projectDir, appFolder)
            for (local in localFiles) {
                if (local.relativePath !in expectedRelativePaths) {
                    if (local.file.delete()) deletedCount++
                }
            }
        }

        onProgress(100, "GitHub'dan çekme tamamlandı", remoteAppBlobs.size, remoteAppBlobs.size)
        onLog(
            LogLevel.SUCCESS,
            "GitHub'dan çekildi: $updatedCount güncellendi, $unchangedCount aynı kaldı, $deletedCount silindi, ${failedFiles.size} hata."
        )

        PullResult(
            folderPath = projectDir.absolutePath,
            updatedCount = updatedCount,
            deletedCount = deletedCount,
            unchangedCount = unchangedCount,
            failedFiles = failedFiles
        )
    }

    private fun collectLocalFiles(projectDir: File, appFolder: String): List<LocalFileItem> {
        val result = mutableListOf<LocalFileItem>()
        val stack = ArrayDeque<File>()
        stack.addLast(projectDir)
        while (stack.isNotEmpty()) {
            val dir = stack.removeLast()
            val children = dir.listFiles() ?: continue
            for (child in children) {
                if (child.isDirectory) {
                    if (child.name != "build" && child.name != "dist" && child.name != ".git") {
                        stack.addLast(child)
                    }
                } else if (child.isFile) {
                    val rel = child.relativeTo(projectDir).invariantSeparatorsPath
                    result.add(
                        LocalFileItem(
                            file = child,
                            relativePath = rel,
                            repoPath = "$appFolder/$rel",
                            sizeBytes = child.length()
                        )
                    )
                }
            }
        }
        return result.sortedBy { it.relativePath }
    }

    private fun computeGitBlobSha1(file: File): String {
        val digest = MessageDigest.getInstance("SHA-1")
        val header = "blob ${file.length()}\u0000".toByteArray(Charsets.UTF_8)
        digest.update(header)
        FileInputStream(file).use { fis ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = fis.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private suspend fun ensureBranchExists(
        token: String,
        target: RepoTarget,
        onLog: (LogLevel, String) -> Unit
    ): String {
        val existing = fetchBranchHeadSha(token, target)
        if (existing != null) return existing

        onLog(LogLevel.INFO, "Boş depo algılandı, başlangıç README.md oluşturuluyor...")
        val readmeContent = Base64.encodeToString(
            "# ${target.repo}\n\nAPK Çözücü ile yönetilen projeler.\n".toByteArray(Charsets.UTF_8),
            Base64.NO_WRAP
        )
        val payload = JSONObject().apply {
            put("message", "APK Çözücü: Başlangıç commit")
            put("content", readmeContent)
            put("branch", target.branch)
        }
        val req = authorizedBuilder(token, "$API_BASE/repos/${target.owner}/${target.repo}/contents/README.md")
            .put(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        httpClient.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("Boş depo başlatılamadı (HTTP ${resp.code}): $text")
            }
        }
        return fetchBranchHeadSha(token, target)
            ?: throw IllegalStateException("Dal başlatıldıktan sonra HEAD commit bulunamadı.")
    }

    private fun fetchBranchHeadSha(token: String, target: RepoTarget): String? {
        val req = authorizedBuilder(token, "$API_BASE/repos/${target.owner}/${target.repo}/git/ref/heads/${target.branch}")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (resp.code == 404 || resp.code == 409) return null
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("Dal bilgisi okunamadı (HTTP ${resp.code}): $text")
            }
            val obj = JSONObject(text)
            return obj.getJSONObject("object").getString("sha")
        }
    }

    private fun fetchCommitTreeSha(token: String, target: RepoTarget, commitSha: String): String {
        val req = authorizedBuilder(token, "$API_BASE/repos/${target.owner}/${target.repo}/git/commits/$commitSha")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("Commit bilgisi okunamadı (HTTP ${resp.code}): $text")
            }
            return JSONObject(text).getJSONObject("tree").getString("sha")
        }
    }

    private fun fetchRecursiveTree(
        token: String,
        target: RepoTarget,
        treeSha: String
    ): Pair<List<RemoteTreeEntry>, Boolean> {
        val req = authorizedBuilder(token, "$API_BASE/repos/${target.owner}/${target.repo}/git/trees/$treeSha?recursive=1")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("Ağaç yapısı okunamadı (HTTP ${resp.code}): $text")
            }
            val json = JSONObject(text)
            val truncated = json.optBoolean("truncated", false)
            val arr = json.optJSONArray("tree") ?: JSONArray()
            val list = buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        RemoteTreeEntry(
                            path = o.getString("path"),
                            mode = o.optString("mode", "100644"),
                            type = o.getString("type"),
                            sha = o.getString("sha")
                        )
                    )
                }
            }
            return list to truncated
        }
    }

    private suspend fun createBlobWithRetry(
        token: String,
        target: RepoTarget,
        file: File,
        onWaitLog: (String) -> Unit
    ): String {
        val encoded = Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
        val payload = JSONObject().apply {
            put("content", encoded)
            put("encoding", "base64")
        }.toString()

        var attempt = 0
        while (true) {
            attempt++
            val req = authorizedBuilder(token, "$API_BASE/repos/${target.owner}/${target.repo}/git/blobs")
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            httpClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (resp.isSuccessful) {
                    return JSONObject(text).getString("sha")
                }
                if ((resp.code == 403 || resp.code == 429 || resp.code >= 500) && attempt < 4) {
                    val retryAfterSec = resp.header("Retry-After")?.toLongOrNull() ?: (attempt * 3L)
                    onWaitLog("GitHub hız sınırı / geçici hata (HTTP ${resp.code}), ${retryAfterSec}s bekleniyor...")
                    delay(retryAfterSec * 1000L)
                } else {
                    throw IllegalStateException("HTTP ${resp.code}: ${text.take(240)}")
                }
            }
        }
    }

    private suspend fun downloadBlobToFileWithRetry(
        token: String,
        target: RepoTarget,
        blobSha: String,
        destFile: File,
        onWaitLog: (String) -> Unit
    ) {
        destFile.parentFile?.mkdirs()
        var attempt = 0
        while (true) {
            attempt++
            val req = Request.Builder()
                .url("$API_BASE/repos/${target.owner}/${target.repo}/git/blobs/$blobSha")
                .header("Accept", "application/vnd.github.raw")
                .header("Authorization", "Bearer $token")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .get()
                .build()

            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val bodyStream = resp.body?.byteStream()
                        ?: throw IllegalStateException("Boş blob yanıtı")
                    val tmpFile = File(destFile.parentFile, ".tmp_${destFile.name}")
                    bodyStream.use { input ->
                        FileOutputStream(tmpFile).use { output ->
                            input.copyTo(output, 64 * 1024)
                        }
                    }
                    if (destFile.exists()) destFile.delete()
                    if (!tmpFile.renameTo(destFile)) {
                        tmpFile.copyTo(destFile, overwrite = true)
                        tmpFile.delete()
                    }
                    return
                }
                val errText = resp.body?.string().orEmpty()
                if ((resp.code == 403 || resp.code == 429 || resp.code >= 500) && attempt < 4) {
                    val retryAfterSec = resp.header("Retry-After")?.toLongOrNull() ?: (attempt * 3L)
                    onWaitLog("İndirme hız sınırı (HTTP ${resp.code}), ${retryAfterSec}s bekleniyor...")
                    delay(retryAfterSec * 1000L)
                } else {
                    throw IllegalStateException("HTTP ${resp.code}: ${errText.take(240)}")
                }
            }
        }
    }

    private fun createTree(
        token: String,
        target: RepoTarget,
        baseTreeSha: String?,
        entries: List<RemoteTreeEntry>
    ): String {
        val treeArr = JSONArray()
        for (entry in entries) {
            treeArr.put(
                JSONObject().apply {
                    put("path", entry.path)
                    put("mode", entry.mode)
                    put("type", entry.type)
                    put("sha", entry.sha)
                }
            )
        }
        val payload = JSONObject().apply {
            if (baseTreeSha != null) put("base_tree", baseTreeSha)
            put("tree", treeArr)
        }
        val req = authorizedBuilder(token, "$API_BASE/repos/${target.owner}/${target.repo}/git/trees")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        httpClient.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("GitHub ağaç oluşturulamadı (HTTP ${resp.code}): $text")
            }
            return JSONObject(text).getString("sha")
        }
    }

    private fun createCommit(
        token: String,
        target: RepoTarget,
        message: String,
        treeSha: String,
        parentCommitSha: String
    ): String {
        val payload = JSONObject().apply {
            put("message", message)
            put("tree", treeSha)
            put("parents", JSONArray().put(parentCommitSha))
        }
        val req = authorizedBuilder(token, "$API_BASE/repos/${target.owner}/${target.repo}/git/commits")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        httpClient.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("Commit oluşturulamadı (HTTP ${resp.code}): $text")
            }
            return JSONObject(text).getString("sha")
        }
    }

    private fun updateBranchRef(token: String, target: RepoTarget, newCommitSha: String) {
        val payload = JSONObject().apply {
            put("sha", newCommitSha)
            put("force", false)
        }
        val req = authorizedBuilder(token, "$API_BASE/repos/${target.owner}/${target.repo}/git/refs/heads/${target.branch}")
            .patch(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        httpClient.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("Dal güncellenemedi (HTTP ${resp.code}): $text")
            }
        }
    }

    private fun authorizedBuilder(token: String, url: String): Request.Builder {
        return Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("Authorization", "Bearer $token")
            .header("X-GitHub-Api-Version", "2022-11-28")
    }
}
