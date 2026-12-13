package com.example.engine

import android.content.Context
import android.os.Build
import brut.androlib.ApkBuilder
import brut.androlib.ApkDecoder
import brut.androlib.Config
import com.android.apksig.ApkSigner
import com.example.model.LogLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger

class ApkEngine(
    private val context: Context,
    private val keystoreManager: AutoKeystoreManager
) {

    data class Aapt2Status(
        val available: Boolean,
        val path: String?,
        val sourceLabel: String
    )

    fun inspectAapt2(customPath: String?): Aapt2Status {
        if (!customPath.isNullOrBlank()) {
            val custom = File(customPath.trim())
            if (custom.exists() && custom.canExecute()) {
                return Aapt2Status(true, custom.absolutePath, "Özel Yol")
            }
        }
        val nativeLib = File(context.applicationInfo.nativeLibraryDir, "libaapt2.so")
        if (nativeLib.exists()) {
            if (!nativeLib.canExecute()) {
                nativeLib.setExecutable(true, false)
            }
            if (nativeLib.canExecute()) {
                return Aapt2Status(true, nativeLib.absolutePath, "Gömülü (nativeLibraryDir)")
            }
        }
        val internalBin = File(context.filesDir, "bin/aapt2")
        if (internalBin.exists() && internalBin.canExecute()) {
            return Aapt2Status(true, internalBin.absolutePath, "Uygulama İçi bin")
        }
        return Aapt2Status(
            available = false,
            path = nativeLib.absolutePath,
            sourceLabel = "Bulunamadı (ABI: ${Build.SUPPORTED_ABIS.joinToString()})"
        )
    }

    suspend fun decodeApk(
        apkFile: File,
        outputDir: File,
        onProgress: (percent: Int, step: String) -> Unit,
        onLog: (LogLevel, String) -> Unit
    ) = withContext(Dispatchers.IO) {
        if (!apkFile.exists() || apkFile.length() == 0L) {
            throw IllegalArgumentException("APK dosyası bulunamadı veya boş: ${apkFile.absolutePath}")
        }

        if (outputDir.exists()) {
            onLog(LogLevel.INFO, "Mevcut klasör temizleniyor: ${outputDir.name}")
            outputDir.deleteRecursively()
        }
        outputDir.mkdirs()

        val frameworkDir = File(context.filesDir, "apktool-framework").apply {
            if (!exists()) mkdirs()
        }

        val config = Config("3.0.3").apply {
            setForced(true)
            setJobs(2)
            setFrameworkDirectory(frameworkDir.absolutePath)
            setDecodeSources(Config.DecodeSources.FULL)
            setDecodeResources(Config.DecodeResources.FULL)
            setDecodeAssets(Config.DecodeAssets.FULL)
            setDecodeResolve(Config.DecodeResolve.DEFAULT)
            setBaksmaliDebugMode(true)
        }

        var progress = 15
        onProgress(progress, "Apktool 3.0.3 başlatılıyor...")
        onLog(LogLevel.INFO, "ApkDecoder başlatıldı: ${apkFile.name} (${StorageHelper.formatBytes(apkFile.length())})")

        withApktoolLogger(
            onRecord = { level, msg ->
                val mappedLevel = when {
                    level.intValue() >= Level.SEVERE.intValue() -> LogLevel.ERROR
                    level.intValue() >= Level.WARNING.intValue() -> LogLevel.WARN
                    else -> LogLevel.INFO
                }
                progress = estimateDecodeProgress(msg, progress)
                onProgress(progress, msg.take(90))
                onLog(mappedLevel, msg)
            }
        ) {
            val decoder = ApkDecoder(apkFile, config)
            decoder.decode(outputDir)
        }

        if (!File(outputDir, "apktool.yml").exists() && !File(outputDir, "AndroidManifest.xml").exists()) {
            throw IllegalStateException("Çözme tamamlandı ancak beklenen apktool.yml veya AndroidManifest.xml oluşturulamadı.")
        }

        onProgress(100, "Çözme tamamlandı")
        onLog(LogLevel.SUCCESS, "APK başarıyla çözüldü: ${outputDir.absolutePath}")
    }

    suspend fun buildAndSignApk(
        projectDir: File,
        outputSignedApk: File,
        customAapt2Path: String?,
        onProgress: (percent: Int, step: String) -> Unit,
        onLog: (LogLevel, String) -> Unit
    ): File = withContext(Dispatchers.IO) {
        if (!projectDir.exists() || !File(projectDir, "apktool.yml").exists()) {
            throw IllegalArgumentException("Geçerli bir apktool proje klasörü değil: ${projectDir.absolutePath}")
        }

        val aaptStatus = inspectAapt2(customAapt2Path)
        if (!aaptStatus.available || aaptStatus.path.isNullOrBlank()) {
            throw IllegalStateException(
                "Android aapt2 ikili dosyası bulunamadı veya çalıştırılamıyor (${aaptStatus.sourceLabel}). " +
                    "GitHub Actions iş akışı APK içine libaapt2.so paketler; cihazda farklı bir ikili kullanmak için Ayarlar > Özel AAPT2 Yolu alanını kullanabilirsiniz."
            )
        }

        onLog(LogLevel.INFO, "AAPT2 doğrulandı (${aaptStatus.sourceLabel}): ${aaptStatus.path}")

        val frameworkDir = File(context.filesDir, "apktool-framework").apply {
            if (!exists()) mkdirs()
        }
        val workCache = File(context.cacheDir, "build_work").apply {
            if (!exists()) mkdirs()
        }
        val unsignedApk = File(workCache, "${projectDir.name}_unsigned.apk").apply {
            if (exists()) delete()
        }
        val alignedApk = File(workCache, "${projectDir.name}_aligned.apk").apply {
            if (exists()) delete()
        }

        try {
            val config = Config("3.0.3").apply {
                setForced(true)
                setJobs(2)
                setFrameworkDirectory(frameworkDir.absolutePath)
                setAaptBinary(aaptStatus.path)
            }

            var progress = 10
            onProgress(progress, "Apktool ile kaynaklar ve smali derleniyor...")
            onLog(LogLevel.INFO, "ApkBuilder başlatılıyor: ${projectDir.name}")

            withApktoolLogger(
                onRecord = { level, msg ->
                    val mappedLevel = when {
                        level.intValue() >= Level.SEVERE.intValue() -> LogLevel.ERROR
                        level.intValue() >= Level.WARNING.intValue() -> LogLevel.WARN
                        else -> LogLevel.INFO
                    }
                    progress = estimateBuildProgress(msg, progress)
                    onProgress(progress, msg.take(90))
                    onLog(mappedLevel, msg)
                }
            ) {
                val builder = ApkBuilder(projectDir, config)
                builder.build(unsignedApk)
            }

            if (!unsignedApk.exists() || unsignedApk.length() == 0L) {
                throw IllegalStateException("ApkBuilder çıktı APK dosyasını üretemedi.")
            }

            onProgress(76, "APK zipalign ile hizalanıyor...")
            onLog(LogLevel.INFO, "ZipAlign başlatılıyor (${StorageHelper.formatBytes(unsignedApk.length())})...")
            ZipAligner.align(unsignedApk, alignedApk) { msg ->
                onLog(LogLevel.INFO, msg)
            }

            onProgress(86, "İmzalama anahtarı hazırlanıyor...")
            val creds = keystoreManager.getOrCreateCredentials { msg ->
                onLog(LogLevel.INFO, msg)
            }

            onProgress(92, "APK v1/v2/v3 ile imzalanıyor (apksig)...")
            outputSignedApk.parentFile?.mkdirs()
            if (outputSignedApk.exists()) outputSignedApk.delete()

            val signerConfig = ApkSigner.SignerConfig.Builder(
                AutoKeystoreManager.KEY_ALIAS,
                creds.privateKey,
                creds.certificates
            ).build()

            val signer = ApkSigner.Builder(listOf(signerConfig))
                .setInputApk(alignedApk)
                .setOutputApk(outputSignedApk)
                .setV1SigningEnabled(true)
                .setV2SigningEnabled(true)
                .setV3SigningEnabled(true)
                .setV4SigningEnabled(false)
                .setOtherSignersSignaturesPreserved(false)
                .build()
            signer.sign()

            onProgress(100, "Derleme ve imzalama tamamlandı")
            onLog(
                LogLevel.SUCCESS,
                "İmzalı APK hazır: ${outputSignedApk.absolutePath} (${StorageHelper.formatBytes(outputSignedApk.length())})"
            )
            outputSignedApk
        } finally {
            unsignedApk.delete()
            alignedApk.delete()
        }
    }

    private inline fun withApktoolLogger(
        crossinline onRecord: (Level, String) -> Unit,
        block: () -> Unit
    ) {
        val rootLogger = Logger.getLogger("")
        val handler = object : Handler() {
            override fun publish(record: LogRecord?) {
                val msg = record?.message ?: return
                if (record.loggerName.orEmpty().startsWith("brut") ||
                    record.loggerName.orEmpty().contains("apktool", ignoreCase = true) ||
                    msg.isNotBlank()
                ) {
                    onRecord(record.level ?: Level.INFO, msg)
                }
            }

            override fun flush() {}
            override fun close() {}
        }
        rootLogger.addHandler(handler)
        try {
            block()
        } finally {
            rootLogger.removeHandler(handler)
        }
    }

    private fun estimateDecodeProgress(msg: String, current: Int): Int {
        val lower = msg.lowercase()
        return when {
            "loading resource table" in lower -> maxOf(current, 25)
            "decoding androidmanifest" in lower -> maxOf(current, 35)
            "decoding values" in lower || "decoding file-resources" in lower -> maxOf(current, 50)
            "baksmaling" in lower -> maxOf(current, 70)
            "copying assets" in lower || "copying raw" in lower -> maxOf(current, 88)
            "copying original" in lower -> maxOf(current, 94)
            else -> (current + 2).coerceAtMost(95)
        }
    }

    private fun estimateBuildProgress(msg: String, current: Int): Int {
        val lower = msg.lowercase()
        return when {
            "checking whether sources" in lower || "smaling" in lower -> maxOf(current, 30)
            "checking whether resources" in lower || "building resources" in lower -> maxOf(current, 52)
            "copying libs" in lower || "copying assets" in lower -> maxOf(current, 64)
            "building apk" in lower -> maxOf(current, 72)
            else -> (current + 2).coerceAtMost(74)
        }
    }
}
