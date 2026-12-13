package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.model.LogEntry
import com.example.model.LogLevel
import com.example.model.WorkOperation
import com.example.model.WorkStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

object WorkCoordinator {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val logSeq = AtomicLong(1L)
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    private val _status = MutableStateFlow<WorkStatus>(WorkStatus.Idle)
    val status: StateFlow<WorkStatus> = _status.asStateFlow()

    private val _logs = MutableStateFlow<List<LogEntry>>(emptyList())
    val logs: StateFlow<List<LogEntry>> = _logs.asStateFlow()

    private var activeJob: Job? = null

    fun appendLog(level: LogLevel, message: String) {
        val entry = LogEntry(
            id = logSeq.getAndIncrement(),
            timestamp = timeFormat.format(Date()),
            level = level,
            message = message
        )
        _logs.update { current ->
            (current + entry).takeLast(400)
        }
    }

    fun clearLogs() {
        _logs.value = emptyList()
    }

    fun launchWork(
        context: Context,
        operation: WorkOperation,
        onCompleted: suspend () -> Unit = {},
        block: suspend (
            updateProgress: (percent: Int, step: String, processed: Int, total: Int) -> Unit,
            log: (LogLevel, String) -> Unit
        ) -> WorkStatus
    ) {
        if (activeJob?.isActive == true) {
            appendLog(LogLevel.WARN, "Devam eden bir işlem zaten var.")
            return
        }

        val appCtx = context.applicationContext
        ApkWorkService.start(appCtx, operation.displayTitle)
        _status.value = WorkStatus.Running(operation, 0, "${operation.displayTitle}...")

        activeJob = scope.launch {
            try {
                val finalStatus = block(
                    { percent, step, processed, total ->
                        _status.value = WorkStatus.Running(
                            operation = operation,
                            progressPercent = percent,
                            stepMessage = step,
                            processedCount = processed,
                            totalCount = total
                        )
                        ApkWorkService.updateProgress(appCtx, operation.displayTitle, step, percent)
                    },
                    { level, msg -> appendLog(level, msg) }
                )
                _status.value = finalStatus
                onCompleted()
            } catch (ce: CancellationException) {
                appendLog(LogLevel.WARN, "${operation.displayTitle} kullanıcı tarafından iptal edildi.")
                _status.value = WorkStatus.Error(
                    operation = operation,
                    title = "İşlem İptal Edildi",
                    detail = "İşlem kullanıcı tarafından durduruldu.",
                    stackTrace = ce.stackTraceToString()
                )
            } catch (t: Throwable) {
                val msg = t.message ?: t.javaClass.simpleName
                appendLog(LogLevel.ERROR, "HATA: $msg")
                _status.value = WorkStatus.Error(
                    operation = operation,
                    title = "${operation.displayTitle} Başarısız",
                    detail = msg,
                    stackTrace = t.stackTraceToString()
                )
            } finally {
                ApkWorkService.stop(appCtx)
            }
        }
    }

    fun cancelActiveWork() {
        activeJob?.cancel()
    }
}

class ApkWorkService : Service() {

    companion object {
        private const val CHANNEL_ID = "apk_work_channel"
        private const val NOTIFICATION_ID = 4102
        private const val ACTION_START = "com.example.action.START_WORK"
        private const val ACTION_UPDATE = "com.example.action.UPDATE_WORK"
        private const val ACTION_STOP = "com.example.action.STOP_WORK"
        private const val EXTRA_TITLE = "extra_title"
        private const val EXTRA_STEP = "extra_step"
        private const val EXTRA_PROGRESS = "extra_progress"

        fun start(context: Context, title: String) {
            val intent = Intent(context, ApkWorkService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_TITLE, title)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun updateProgress(context: Context, title: String, step: String, progress: Int) {
            val intent = Intent(context, ApkWorkService::class.java).apply {
                action = ACTION_UPDATE
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_STEP, step)
                putExtra(EXTRA_PROGRESS, progress)
            }
            runCatching { context.startService(intent) }
        }

        fun stop(context: Context) {
            val intent = Intent(context, ApkWorkService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel()
        when (intent?.action) {
            ACTION_STOP -> {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_UPDATE -> {
                val title = intent.getStringExtra(EXTRA_TITLE) ?: getString(R.string.app_name)
                val step = intent.getStringExtra(EXTRA_STEP) ?: ""
                val progress = intent.getIntExtra(EXTRA_PROGRESS, 0)
                val manager = getSystemService(NotificationManager::class.java)
                manager.notify(NOTIFICATION_ID, buildNotification(title, step, progress))
            }
            else -> {
                val title = intent?.getStringExtra(EXTRA_TITLE) ?: getString(R.string.app_name)
                val notification = buildNotification(title, "Arka planda hazırlanıyor...", 0)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_desc)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(title: String, content: String, progress: Int): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(content)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, progress.coerceIn(0, 100), progress <= 0)
            .build()
    }
}
