package com.example.encoder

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
import androidx.core.app.NotificationCompat
import com.example.R
import com.example.ScribeForgeApp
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
        val phase: String,
        val currentFrame: Int,
        val totalFrames: Int,
        val progress: Float
    ) : ExportStatus
    data class Completed(
        val mediaUri: Uri,
        val displayName: String,
        val elapsedMs: Long,
        val totalFrames: Int
    ) : ExportStatus
    data class Failed(val message: String) : ExportStatus
}

object ExportStateBus {
    private val _state = MutableStateFlow<ExportStatus>(ExportStatus.Idle)
    val state: StateFlow<ExportStatus> = _state.asStateFlow()

    internal val cancelFlag = AtomicBoolean(false)

    @Volatile
    internal var pendingJobRequest: ExportJobRequest? = null

    fun update(status: ExportStatus) {
        _state.value = status
    }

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
    val preset: ExportPresetConfig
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
        val notification = buildNotification("Preparing ${req.preset.resolution.label} export...", 0, 100)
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
            val result = exporter.export(
                projectId = req.projectId,
                projectTitle = req.projectTitle,
                scriptSource = req.scriptSource,
                preset = req.preset,
                cancelFlag = ExportStateBus.cancelFlag
            ) { phase, frame, total ->
                val pct = if (total > 0) ((frame * 100) / total).coerceIn(0, 100) else 0
                ExportStateBus.update(
                    ExportStatus.Running(
                        phase = phase,
                        currentFrame = frame,
                        totalFrames = total,
                        progress = if (total > 0) frame.toFloat() / total.toFloat() else 0f
                    )
                )
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(NOTIF_ID, buildNotification("$phase ($pct%)", pct, 100))
            }

            if (result.success && result.mediaUri != null) {
                ExportStateBus.update(
                    ExportStatus.Completed(
                        mediaUri = result.mediaUri,
                        displayName = result.displayName ?: "ScribeForge.mp4",
                        elapsedMs = result.elapsedMs,
                        totalFrames = result.totalFrames
                    )
                )
            } else {
                ExportStateBus.update(
                    ExportStatus.Failed(result.errorMessage ?: "Export failed")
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
        ExportStateBus.requestCancel()
        ExportStateBus.update(ExportStatus.Failed("Export paused by system time limit"))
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
                "Video Exports",
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(text: String, progress: Int, max: Int): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("ScribeForge Export")
            .setContentText(text)
            .setOngoing(true)
            .setProgress(max, progress, max <= 0)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "scribeforge_export_channel"
        private const val NOTIF_ID = 4012
        const val ACTION_CANCEL = "com.example.encoder.CANCEL_EXPORT"

        fun startExport(context: Context, request: ExportJobRequest) {
            ExportStateBus.pendingJobRequest = request
            ExportStateBus.update(ExportStatus.Running("Starting encoder...", 0, 1, 0f))
            val intent = Intent(context, ExportForegroundService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}
