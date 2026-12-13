package com.example.engine

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.OpenableColumns
import androidx.core.content.ContextCompat
import com.example.data.SecurePreferencesRepository
import com.example.model.ApkProject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

object StorageHelper {

    private const val WORKSPACE_FOLDER_NAME = "ApkCozucu"
    private const val BUFFER_SIZE = 64 * 1024

    fun hasAllFilesAccess(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            val read = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
            val write = if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                ) == PackageManager.PERMISSION_GRANTED
            } else true
            read && write
        }
    }

    fun getWorkspaceRootDir(): File {
        val docs = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
        return File(docs, WORKSPACE_FOLDER_NAME)
    }

    fun ensureWorkspaceRoot(): File {
        val dir = getWorkspaceRootDir()
        if (!dir.exists() && !dir.mkdirs()) {
            throw IllegalStateException("Çalışma klasörü oluşturulamadı: ${dir.absolutePath}. Tüm dosyalara erişim iznini kontrol edin.")
        }
        return dir
    }

    fun getDisplayName(context: Context, uri: Uri): String {
        var name: String? = null
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) name = cursor.getString(idx)
            }
        }
        return name ?: uri.lastPathSegment?.substringAfterLast('/') ?: "secilen_uygulama.apk"
    }

    fun getFileSize(context: Context, uri: Uri): Long {
        var size = -1L
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (idx >= 0 && !cursor.isNull(idx)) size = cursor.getLong(idx)
            }
        }
        return size
    }

    suspend fun copyUriToTempApk(
        context: Context,
        uri: Uri,
        onProgress: (copiedBytes: Long, totalBytes: Long) -> Unit
    ): Pair<File, String> = withContext(Dispatchers.IO) {
        val originalName = getDisplayName(context, uri)
        val totalBytes = getFileSize(context, uri)
        val tempDir = File(context.cacheDir, "incoming_apk").apply {
            if (!exists()) mkdirs()
        }
        val safeName = sanitizeFolderName(originalName.removeSuffix(".apk").removeSuffix(".APK")) + ".apk"
        val destFile = File(tempDir, safeName)
        if (destFile.exists()) destFile.delete()

        val inputStream = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Seçilen APK dosyası okunamadı: $originalName")

        inputStream.use { input ->
            FileOutputStream(destFile).use { output ->
                val buffer = ByteArray(BUFFER_SIZE)
                var copied = 0L
                var lastReport = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                    copied += read
                    if (copied - lastReport >= 512 * 1024 || (totalBytes > 0 && copied == totalBytes)) {
                        lastReport = copied
                        onProgress(copied, totalBytes)
                    }
                }
                output.flush()
            }
        }
        destFile to originalName
    }

    fun sanitizeFolderName(raw: String): String {
        val cleaned = raw.trim()
            .replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_")
            .trim('_')
        return cleaned.ifBlank { "Uygulama_${System.currentTimeMillis()}" }
    }

    suspend fun scanProjects(
        metaMap: Map<String, SecurePreferencesRepository.ProjectExtraMeta>
    ): List<ApkProject> = withContext(Dispatchers.IO) {
        val root = getWorkspaceRootDir()
        if (!root.exists() || !root.isDirectory) return@withContext emptyList()

        val dirs = root.listFiles { file ->
            file.isDirectory && !file.name.startsWith(".")
        } ?: return@withContext emptyList()

        dirs.mapNotNull { dir ->
            val isApktoolProject = File(dir, "apktool.yml").exists() ||
                File(dir, "AndroidManifest.xml").exists()
            if (!isApktoolProject) return@mapNotNull null

            val stats = collectDirStats(dir)
            val meta = metaMap[dir.name]
            val parsedManifest = parseManifestInfo(File(dir, "AndroidManifest.xml"))
            val signedDefault = File(root, "${dir.name}_signed.apk")
            val resolvedSigned = meta?.signedApkPath?.takeIf { File(it).exists() }
                ?: signedDefault.takeIf { it.exists() }?.absolutePath

            ApkProject(
                folderName = dir.name,
                folderPath = dir.absolutePath,
                fileCount = stats.first,
                totalSizeBytes = stats.second,
                lastModifiedMillis = dir.lastModified(),
                packageName = meta?.packageName ?: parsedManifest.first,
                versionName = meta?.versionName ?: parsedManifest.second,
                signedApkPath = resolvedSigned,
                githubFolderUrl = meta?.githubFolderUrl
            )
        }.sortedByDescending { it.lastModifiedMillis }
    }

    private fun collectDirStats(dir: File): Pair<Int, Long> {
        var count = 0
        var size = 0L
        val stack = ArrayDeque<File>()
        stack.addLast(dir)
        while (stack.isNotEmpty()) {
            val current = stack.removeLast()
            val children = current.listFiles() ?: continue
            for (child in children) {
                if (child.isDirectory) {
                    if (child.name != "build" && child.name != "dist") {
                        stack.addLast(child)
                    }
                } else {
                    count++
                    size += child.length()
                }
            }
        }
        return count to size
    }

    fun parseManifestInfo(manifestFile: File): Pair<String?, String?> {
        if (!manifestFile.exists()) return null to null
        return runCatching {
            val header = manifestFile.bufferedReader().use { reader ->
                val buf = CharArray(4096)
                val n = reader.read(buf)
                if (n > 0) String(buf, 0, n) else ""
            }
            val pkg = Regex("""package="([^"]+)"""").find(header)?.groupValues?.getOrNull(1)
            val ver = Regex("""versionName="([^"]+)"""").find(header)?.groupValues?.getOrNull(1)
            pkg to ver
        }.getOrElse { null to null }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 0) return "-"
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format("%.2f GB", bytes / gb)
            bytes >= mb -> String.format("%.1f MB", bytes / mb)
            bytes >= kb -> String.format("%.0f KB", bytes / kb)
            else -> "$bytes B"
        }
    }
}
