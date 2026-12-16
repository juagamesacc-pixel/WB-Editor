package com.jua.wbeditor.encoder

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.jua.wbeditor.R
import com.jua.wbeditor.ScribeForgeApp
import com.jua.wbeditor.dsl.CursorStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

sealed interface ExportStatus {
    data object Idle : ExportStatus
    data class Running(
        val projectId: String,
        val phase: String,
        val currentFrame: Int,
        val totalFrames: Int,
        val progress: Float,
        val jobId: String = ""
    ) : ExportStatus
    data class Completed(
        val projectId: String,
        val mediaUri: Uri,
        val displayName: String,
        val elapsedMs: Long,
        val totalFrames: Int,
        val jobId: String = ""
    ) : ExportStatus
    data class Failed(val projectId: String, val message: String, val jobId: String = "") : ExportStatus
}

object ExportStateBus {
    private val _state = MutableStateFlow<ExportStatus>(ExportStatus.Idle)
    val state: StateFlow<ExportStatus> = _state.asStateFlow()

    internal val cancelFlag = AtomicBoolean(false)
    private val completedJobs = java.util.concurrent.ConcurrentHashMap<String, ExportStatus.Completed>()

    @Volatile
    internal var pendingJobRequest: ExportJobRequest? = null

    fun update(status: ExportStatus) {
        _state.value = status
        if (status is ExportStatus.Completed && status.jobId.isNotBlank()) {
            completedJobs[status.jobId] = status
        }
    }

    fun getCompletedJob(jobId: String): ExportStatus.Completed? = completedJobs[jobId]

    fun requestCancel() {
        cancelFlag.set(true)
    }

    fun reset() {
        cancelFlag.set(false)
        _state.value = ExportStatus.Idle
    }
}

data class ExportJobRequest(
    val projectId: String,
    val projectTitle: String,
    val scriptSource: String,
    val preset: ExportPresetConfig,
    val defaultCursor: String? = null,
    val defaultOverrideSource: String? = null,
    val jobId: String = java.util.UUID.randomUUID().toString().take(8)
)

class ExportForegroundService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var activeJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            ExportStateBus.requestCancel()
            stopSelf()
            return START_NOT_STICKY
        }

        val req = ExportStateBus.pendingJobRequest
        if (req == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        ensureNotificationChannel()
        val notification = buildNotification(getString(R.string.export_notif_preparing, req.preset.resolution.label), 0, 100)
        if (Build.VERSION.SDK_INT >= 35) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, notification)
        }

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ScribeForge::ExportLock").apply {
            acquire(15 * 60 * 1000L)
        }

        ExportStateBus.cancelFlag.set(false)
        activeJob?.cancel()
        activeJob = scope.launch {
            val app = application as ScribeForgeApp
            val exporter = EglVideoExporter(applicationContext, app.svgRepo)
            var lastNotifMs = 0L
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val result = exporter.export(
                projectId = req.projectId,
                projectTitle = req.projectTitle,
                scriptSource = req.scriptSource,
                preset = req.preset,
                cancelFlag = ExportStateBus.cancelFlag,
                defaultCursorOverride = req.defaultCursor?.let { CursorStyle.fromDsl(it) },
                defaultOverrideSource = req.defaultOverrideSource ?: app.overrideSettingsRepository.currentScript()
            ) { phase, frame, total ->
                val pct = if (total > 0) ((frame * 100) / total).coerceIn(0, 100) else 0
                ExportStateBus.update(
                    ExportStatus.Running(
                        projectId = req.projectId,
                        phase = phase,
                        currentFrame = frame,
                        totalFrames = total,
                        progress = if (total > 0) frame.toFloat() / total.toFloat() else 0f,
                        jobId = req.jobId
                    )
                )
                val now = SystemClock.uptimeMillis()
                if (now - lastNotifMs >= 250L || frame == total) {
                    lastNotifMs = now
                    nm.notify(NOTIF_ID, buildNotification("$phase ($pct%)", pct, 100))
                }
            }

            if (result.success && result.mediaUri != null) {
                ExportStateBus.update(
                    ExportStatus.Completed(
                        projectId = req.projectId,
                        mediaUri = result.mediaUri,
                        displayName = result.displayName ?: "WBEditor.mp4",
                        elapsedMs = result.elapsedMs,
                        totalFrames = result.totalFrames,
                        jobId = req.jobId
                    )
                )
            } else {
                ExportStateBus.update(
                    ExportStatus.Failed(req.projectId, result.errorMessage ?: "Export failed", jobId = req.jobId)
                )
            }
            releaseWakeLock()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }

        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Android 15+ FGS quota timeout handler: flush cleanly within 2s to prevent ANR
        val activeProjectId = ExportStateBus.pendingJobRequest?.projectId.orEmpty()
        ExportStateBus.requestCancel()
        ExportStateBus.update(ExportStatus.Failed(activeProjectId, getString(R.string.export_timeout_error)))
        activeJob?.cancel()
        releaseWakeLock()
        stopSelf()
    }

    override fun onDestroy() {
        releaseWakeLock()
        scope.cancel()
        super.onDestroy()
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {}
        wakeLock = null
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.export_channel_name),
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(text: String, progress: Int, max: Int): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_scribeforge)
            .setContentTitle(getString(R.string.export_notif_title))
            .setContentText(text)
            .setOngoing(true)
            .setProgress(max, progress, max <= 0)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "scribeforge_export_channel"
        private const val NOTIF_ID = 4012
        const val ACTION_CANCEL = "com.jua.wbeditor.encoder.CANCEL_EXPORT"

        fun startExport(context: Context, request: ExportJobRequest) {
            ExportStateBus.pendingJobRequest = request
            ExportStateBus.update(
                ExportStatus.Running(
                    projectId = request.projectId,
                    phase = context.getString(R.string.export_notif_starting),
                    currentFrame = 0,
                    totalFrames = 1,
                    progress = 0f,
                    jobId = request.jobId
                )
            )
            val intent = Intent(context, ExportForegroundService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}
