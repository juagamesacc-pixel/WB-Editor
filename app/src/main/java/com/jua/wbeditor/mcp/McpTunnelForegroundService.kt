package com.jua.wbeditor.mcp

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.jua.wbeditor.MainActivity
import com.jua.wbeditor.R
import com.jua.wbeditor.ScribeForgeApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class McpTunnelForegroundService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var httpServer: McpHttpServer? = null
    private var tunnelManager: CloudflareTunnelManager? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var notifJob: Job? = null
    private var keepAliveJob: Job? = null

    private data class NotifContent(
        val summary: String,
        val expanded: String,
        val serverRunning: Boolean
    )

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                McpServerController.setServerDesired(this, false)
                stopAll()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_UPDATE_AUTH -> {
                if (httpServer != null) {
                    val cfg = McpServerController.loadConfig(this)
                    httpServer?.updateSecurityConfig(cfg)
                    McpStateBus.update {
                        it.copy(authMode = cfg.authMode, authToken = cfg.authToken)
                    }
                    return START_STICKY
                }
            }
        }

        ensureNotificationChannel()
        promoteToForeground(
            statusLine = getString(R.string.mcp_notif_starting),
            expandedText = null
        )

        if (intent == null && !McpServerController.isServerDesired(this)) {
            stopAll()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        McpServerController.setServerDesired(this, true)

        val app = application as ScribeForgeApp
        val cfg = McpServerController.loadConfig(this)

        acquireLocks()
        startKeepAliveLoop()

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
            McpStateBus.state
                .map { st ->
                    val summary = when {
                        st.tunnelPhase == TunnelPhase.ONLINE && st.tunnelPublicUrl != null ->
                            "Tunnel live: ${st.tunnelPublicUrl}/mcp"
                        st.tunnelPhase == TunnelPhase.STARTING ->
                            st.tunnelStatusNote ?: "Connecting TryCloudflare…"
                        st.tunnelPhase == TunnelPhase.ERROR && st.allowLanAccess && st.lanEndpointUrl != null ->
                            "Tunnel offline · LAN: ${st.lanEndpointUrl}/mcp"
                        st.tunnelPhase == TunnelPhase.ERROR ->
                            "Tunnel offline · Local: 127.0.0.1:${st.port}/mcp"
                        st.allowLanAccess && st.lanEndpointUrl != null ->
                            "LAN MCP active: ${st.lanEndpointUrl}/mcp"
                        else ->
                            "Local MCP active on 127.0.0.1:${st.port}"
                    }
                    val expanded = buildString {
                        append(summary)
                        if (st.allowLanAccess && st.lanEndpointUrl != null && st.tunnelPhase == TunnelPhase.ONLINE) {
                            append("\nLAN: ").append(st.lanEndpointUrl).append("/mcp")
                        }
                        append("\nAuth: ").append(if (st.authMode == TunnelAuthMode.TOKEN_AUTH) "Bearer Token" else "Open")
                        if (st.requestCount > 0L) {
                            append(" · Requests: ").append(st.requestCount)
                        }
                        st.lastToolCall?.let { tool ->
                            append("\nLast tool: ").append(tool)
                        }
                    }
                    NotifContent(summary, expanded, st.serverRunning)
                }
                .distinctUntilChanged()
                .collectLatest { content ->
                    if (content.serverRunning) {
                        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                        nm.notify(NOTIF_ID, buildNotification(content.summary, content.expanded))
                    }
                }
        }

        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep the foreground service alive when the user swipes the task away from Recents.
        super.onTaskRemoved(rootIntent)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        McpStateBus.appendLog("Android foreground service quota reached; shutting down MCP & tunnel cleanly")
        McpServerController.setServerDesired(this, false)
        stopAll()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        stopAll()
        scope.cancel()
        super.onDestroy()
    }

    private fun promoteToForeground(statusLine: String, expandedText: String?) {
        val notif = buildNotification(statusLine, expandedText)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun acquireLocks() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (wakeLock == null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ScribeForge::McpTunnelLock").apply {
                setReferenceCounted(false)
            }
        }
        runCatching {
            wakeLock?.acquire(WAKELOCK_SLICE_MS)
        }

        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        if (wm != null && wifiLock == null) {
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                @Suppress("DEPRECATION")
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wm.createWifiLock(mode, "ScribeForge::McpWifiLock").apply {
                setReferenceCounted(false)
            }
        }
        runCatching {
            if (wifiLock?.isHeld != true) wifiLock?.acquire()
        }
    }

    private fun startKeepAliveLoop() {
        keepAliveJob?.cancel()
        keepAliveJob = scope.launch {
            while (isActive) {
                delay(WAKELOCK_RENEW_INTERVAL_MS)
                runCatching {
                    wakeLock?.acquire(WAKELOCK_SLICE_MS)
                }
                runCatching {
                    if (wifiLock?.isHeld != true) wifiLock?.acquire()
                }
            }
        }
    }

    private fun stopAll() {
        keepAliveJob?.cancel()
        keepAliveJob = null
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
        try {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        } catch (_: Exception) {}
        wifiLock = null
        McpStateBus.update {
            it.copy(
                serverRunning = false,
                tunnelPhase = TunnelPhase.STOPPED,
                tunnelPublicUrl = null,
                tunnelStatusNote = null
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
            ).apply {
                description = getString(R.string.mcp_channel_desc)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(statusLine: String, expandedText: String?): Notification {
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

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_scribeforge)
            .setContentTitle(getString(R.string.mcp_notif_title))
            .setContentText(statusLine)
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openPending)
            .addAction(0, getString(R.string.mcp_action_stop), stopPending)

        if (!expandedText.isNullOrBlank()) {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(expandedText))
        }
        return builder.build()
    }

    companion object {
        private const val CHANNEL_ID = "scribeforge_mcp_channel"
        private const val NOTIF_ID = 4025
        private const val WAKELOCK_SLICE_MS = 30 * 60 * 1000L
        private const val WAKELOCK_RENEW_INTERVAL_MS = 15 * 60 * 1000L
        const val ACTION_STOP = "com.jua.wbeditor.mcp.STOP_SERVER"
        const val ACTION_UPDATE_AUTH = "com.jua.wbeditor.mcp.UPDATE_AUTH"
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
    private const val KEY_SERVER_SHOULD_RUN = "server_should_run"

    fun isServerDesired(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_SERVER_SHOULD_RUN, false)

    fun setServerDesired(context: Context, desired: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_SERVER_SHOULD_RUN, desired)
            .apply()
    }

    fun isNotificationPermissionGranted(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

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
            runCatching { context.startService(intent) }
        }
        return cfg.authToken
    }

    fun startServer(context: Context, config: McpTunnelConfig) {
        saveConfig(context, config)
        setServerDesired(context, true)
        val intent = Intent(context, McpTunnelForegroundService::class.java)
        ContextCompat.startForegroundService(context, intent)
    }

    fun updateLiveAuthMode(context: Context, authMode: TunnelAuthMode) {
        val cfg = loadConfig(context).copy(authMode = authMode)
        saveConfig(context, cfg)
        if (McpStateBus.state.value.serverRunning) {
            val intent = Intent(context, McpTunnelForegroundService::class.java).apply {
                action = McpTunnelForegroundService.ACTION_UPDATE_AUTH
            }
            runCatching { context.startService(intent) }
        }
    }

    fun stopServer(context: Context) {
        setServerDesired(context, false)
        val intent = Intent(context, McpTunnelForegroundService::class.java).apply {
            action = McpTunnelForegroundService.ACTION_STOP
        }
        val sent = runCatching { context.startService(intent) }.isSuccess
        if (!sent) {
            val stopped = runCatching {
                context.stopService(Intent(context, McpTunnelForegroundService::class.java))
            }.getOrDefault(false)
            if (!stopped) {
                McpStateBus.update {
                    it.copy(
                        serverRunning = false,
                        tunnelPhase = com.jua.wbeditor.mcp.TunnelPhase.STOPPED,
                        tunnelPublicUrl = null
                    )
                }
            }
        }
    }
}
