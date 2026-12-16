package com.example.mcp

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
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.ScribeForgeApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class McpTunnelForegroundService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var httpServer: McpHttpServer? = null
    private var tunnelManager: CloudflareTunnelManager? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var notifJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopAll()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_UPDATE_AUTH -> {
                val cfg = McpServerController.loadConfig(this)
                httpServer?.updateSecurityConfig(cfg)
                McpStateBus.update {
                    it.copy(authMode = cfg.authMode, authToken = cfg.authToken)
                }
                return START_STICKY
            }
        }

        val app = application as ScribeForgeApp
        val cfg = McpServerController.loadConfig(this)

        ensureNotificationChannel()
        val initNotif = buildNotification(getString(R.string.mcp_notif_starting))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, initNotif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, initNotif)
        }

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (wakeLock == null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ScribeForge::McpTunnelLock").apply {
                acquire(60 * 60 * 1000L)
            }
        }

        if (httpServer == null) {
            httpServer = McpHttpServer(app.mcpToolRegistry)
        }
        if (tunnelManager == null) {
            tunnelManager = CloudflareTunnelManager(this)
        }

        val boundPort = httpServer!!.start(cfg)
        val lanIp = if (cfg.allowLanAccess) tunnelManager!!.getDeviceLanIpv4() else null
        val bin = tunnelManager!!.resolveBinaryFile()

        McpStateBus.update {
            it.copy(
                serverRunning = true,
                port = boundPort,
                allowLanAccess = cfg.allowLanAccess,
                authMode = cfg.authMode,
                authToken = cfg.authToken,
                localEndpointUrl = "http://127.0.0.1:$boundPort",
                lanEndpointUrl = lanIp?.let { ip -> "http://$ip:$boundPort" },
                cloudflaredBinaryAvailable = tunnelManager!!.isBinaryAvailable(),
                cloudflaredBinaryPath = bin.absolutePath,
                edgeIpVersion = cfg.edgeIpVersion,
                haConnections = cfg.haConnections,
                errorMessage = null
            )
        }

        if (cfg.enableCloudflareTunnel) {
            tunnelManager!!.startQuickTunnel(
                localPort = boundPort,
                edgeIpVersion = cfg.edgeIpVersion,
                haConnections = cfg.haConnections
            )
        } else {
            tunnelManager!!.stopTunnel()
        }

        notifJob?.cancel()
        notifJob = scope.launch {
            McpStateBus.state.collectLatest { st ->
                val summary = when {
                    st.tunnelPhase == TunnelPhase.ONLINE && st.tunnelPublicUrl != null ->
                        "Tunnel live: ${st.tunnelPublicUrl}/mcp"
                    st.tunnelPhase == TunnelPhase.STARTING ->
                        "Connecting TryCloudflare (HTTP/2)..."
                    st.allowLanAccess && st.lanEndpointUrl != null ->
                        "LAN MCP active: ${st.lanEndpointUrl}/mcp"
                    else ->
                        "Local MCP active on :${st.port}"
                }
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(NOTIF_ID, buildNotification(summary))
            }
        }

        return START_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        McpStateBus.appendLog("Android foreground service quota reached; shutting down MCP & tunnel cleanly")
        stopAll()
        stopSelf()
    }

    override fun onDestroy() {
        stopAll()
        scope.cancel()
        super.onDestroy()
    }

    private fun stopAll() {
        notifJob?.cancel()
        notifJob = null
        tunnelManager?.shutdown()
        tunnelManager = null
        httpServer?.shutdown()
        httpServer = null
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {}
        wakeLock = null
        McpStateBus.update {
            it.copy(
                serverRunning = false,
                tunnelPhase = TunnelPhase.STOPPED,
                tunnelPublicUrl = null
            )
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.mcp_channel_name),
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(statusLine: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this, 1, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, McpTunnelForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this, 2, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_scribeforge)
            .setContentTitle(getString(R.string.mcp_notif_title))
            .setContentText(statusLine)
            .setOngoing(true)
            .setContentIntent(openPending)
            .addAction(0, getString(R.string.mcp_action_stop), stopPending)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "scribeforge_mcp_channel"
        private const val NOTIF_ID = 4025
        const val ACTION_STOP = "com.example.mcp.STOP_SERVER"
        const val ACTION_UPDATE_AUTH = "com.example.mcp.UPDATE_AUTH"
    }
}

object McpServerController {
    private const val PREFS = "scribeforge_mcp_prefs"
    private const val KEY_PORT = "port"
    private const val KEY_LAN = "allow_lan"
    private const val KEY_AUTH_MODE = "auth_mode"
    private const val KEY_TOKEN = "auth_token"
    private const val KEY_CF_ENABLED = "cf_enabled"
    private const val KEY_EDGE_IP = "edge_ip"
    private const val KEY_HA_CONNS = "ha_conns"

    fun loadConfig(context: Context): McpTunnelConfig {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        var token = prefs.getString(KEY_TOKEN, null).orEmpty()
        if (token.isBlank()) {
            token = McpStateBus.generateSecureToken()
            prefs.edit().putString(KEY_TOKEN, token).apply()
        }
        val authMode = prefs.getString(KEY_AUTH_MODE, TunnelAuthMode.TOKEN_AUTH.name)
            ?.let { name -> TunnelAuthMode.entries.firstOrNull { it.name == name } }
            ?: TunnelAuthMode.TOKEN_AUTH
        val edgeIp = prefs.getString(KEY_EDGE_IP, EdgeIpVersion.AUTO.name)
            ?.let { name -> EdgeIpVersion.entries.firstOrNull { it.name == name } }
            ?: EdgeIpVersion.AUTO

        return McpTunnelConfig(
            port = prefs.getInt(KEY_PORT, 8765).coerceIn(1024, 65535),
            allowLanAccess = prefs.getBoolean(KEY_LAN, false),
            authMode = authMode,
            authToken = token,
            enableCloudflareTunnel = prefs.getBoolean(KEY_CF_ENABLED, true),
            edgeIpVersion = edgeIp,
            haConnections = prefs.getInt(KEY_HA_CONNS, 1).coerceIn(1, 2)
        )
    }

    fun saveConfig(context: Context, config: McpTunnelConfig) {
        val token = config.authToken.trim().ifEmpty { McpStateBus.generateSecureToken() }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY_PORT, config.port.coerceIn(1024, 65535))
            .putBoolean(KEY_LAN, config.allowLanAccess)
            .putString(KEY_AUTH_MODE, config.authMode.name)
            .putString(KEY_TOKEN, token)
            .putBoolean(KEY_CF_ENABLED, config.enableCloudflareTunnel)
            .putString(KEY_EDGE_IP, config.edgeIpVersion.name)
            .putInt(KEY_HA_CONNS, config.haConnections.coerceIn(1, 2))
            .apply()

        McpStateBus.update {
            it.copy(
                port = config.port,
                allowLanAccess = config.allowLanAccess,
                authMode = config.authMode,
                authToken = token,
                edgeIpVersion = config.edgeIpVersion,
                haConnections = config.haConnections
            )
        }
    }

    fun syncInitialState(context: Context) {
        val cfg = loadConfig(context)
        val mgr = CloudflareTunnelManager(context)
        McpStateBus.update {
            it.copy(
                port = cfg.port,
                allowLanAccess = cfg.allowLanAccess,
                authMode = cfg.authMode,
                authToken = cfg.authToken,
                cloudflaredBinaryAvailable = mgr.isBinaryAvailable(),
                cloudflaredBinaryPath = mgr.resolveBinaryFile().absolutePath,
                edgeIpVersion = cfg.edgeIpVersion,
                haConnections = cfg.haConnections
            )
        }
    }

    fun regenerateToken(context: Context): String {
        val cfg = loadConfig(context).copy(authToken = McpStateBus.generateSecureToken())
        saveConfig(context, cfg)
        if (McpStateBus.state.value.serverRunning) {
            val intent = Intent(context, McpTunnelForegroundService::class.java).apply {
                action = McpTunnelForegroundService.ACTION_UPDATE_AUTH
            }
            context.startService(intent)
        }
        return cfg.authToken
    }

    fun startServer(context: Context, config: McpTunnelConfig) {
        saveConfig(context, config)
        val intent = Intent(context, McpTunnelForegroundService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent)
        } else {
            context.startService(intent)
        }
    }

    fun updateLiveAuthMode(context: Context, authMode: TunnelAuthMode) {
        val cfg = loadConfig(context).copy(authMode = authMode)
        saveConfig(context, cfg)
        if (McpStateBus.state.value.serverRunning) {
            val intent = Intent(context, McpTunnelForegroundService::class.java).apply {
                action = McpTunnelForegroundService.ACTION_UPDATE_AUTH
            }
            context.startService(intent)
        }
    }

    fun stopServer(context: Context) {
        if (!McpStateBus.state.value.serverRunning) return
        val intent = Intent(context, McpTunnelForegroundService::class.java).apply {
            action = McpTunnelForegroundService.ACTION_STOP
        }
        context.startService(intent)
    }
}
