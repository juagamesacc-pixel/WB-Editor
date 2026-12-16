package com.jua.wbeditor.ui.components

import android.Manifest
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jua.wbeditor.R
import com.jua.wbeditor.ScribeForgeApp
import com.jua.wbeditor.mcp.EdgeIpVersion
import com.jua.wbeditor.mcp.McpJson
import com.jua.wbeditor.mcp.McpServerController
import com.jua.wbeditor.mcp.McpStateBus
import com.jua.wbeditor.mcp.McpTunnelConfig
import com.jua.wbeditor.mcp.ScreenshotRenderResult
import com.jua.wbeditor.mcp.TunnelAuthMode
import com.jua.wbeditor.mcp.TunnelPhase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun McpServerSheet(
    activeProjectId: String? = null,
    activeScriptSource: String? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val clipboard = LocalClipboardManager.current
    val coroutineScope = rememberCoroutineScope()
    val state by McpStateBus.state.collectAsStateWithLifecycle()

    var hasNotifPermission by remember {
        mutableStateOf(McpServerController.isNotificationPermissionGranted(context))
    }
    var ignoringBatteryOpt by remember {
        mutableStateOf(McpServerController.isIgnoringBatteryOptimizations(context))
    }
    var pendingStartConfig by remember { mutableStateOf<McpTunnelConfig?>(null) }

    val notificationPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotifPermission = granted || McpServerController.isNotificationPermissionGranted(context)
        val cfg = pendingStartConfig
        pendingStartConfig = null
        if (cfg != null) {
            McpServerController.startServer(context, cfg)
        }
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasNotifPermission = McpServerController.isNotificationPermissionGranted(context)
                ignoringBatteryOpt = McpServerController.isIgnoringBatteryOptimizations(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var savedConfig by remember { mutableStateOf(McpServerController.loadConfig(context)) }
    var authMode by remember(savedConfig) { mutableStateOf(savedConfig.authMode) }
    var enableTunnel by remember(savedConfig) { mutableStateOf(savedConfig.enableCloudflareTunnel) }
    var allowLan by remember(savedConfig) { mutableStateOf(savedConfig.allowLanAccess) }
    var edgeIp by remember(savedConfig) { mutableStateOf(savedConfig.edgeIpVersion) }
    var portText by remember(savedConfig) { mutableStateOf(savedConfig.port.toString()) }
    var showLogs by remember { mutableStateOf(state.tunnelPhase == TunnelPhase.ERROR) }

    LaunchedEffect(state.tunnelPhase) {
        if (state.tunnelPhase == TunnelPhase.ERROR) {
            showLogs = true
        }
    }

    // Interactive screenshot tester state
    var testScreenshotResult by remember { mutableStateOf<ScreenshotRenderResult?>(null) }
    var testTimeSec by remember { mutableFloatStateOf(1.0f) }
    var testShowBounds by remember { mutableStateOf(true) }
    var testLoading by remember { mutableStateOf(false) }

    var copyNotification by remember { mutableStateOf<String?>(null) }

    fun copyToClipboard(label: String, text: String) {
        clipboard.setText(AnnotatedString(text))
        copyNotification = "$label copied!"
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(MaterialTheme.shapes.small)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Hub,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "AI Agent MCP Server",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Model Context Protocol & TryCloudflare Tunnel",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                StatusBadge(state.serverRunning, state.tunnelPhase)
            }

            // Live Endpoint & Public URL Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                colors = CardDefaults.cardColors(
                    containerColor = if (state.serverRunning) {
                        MaterialTheme.colorScheme.surfaceVariant
                    } else {
                        MaterialTheme.colorScheme.surface
                    }
                ),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val publicUrl = state.tunnelPublicUrl
                    if (state.serverRunning && publicUrl != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Filled.CloudDone, null, tint = Color(0xFF16A34A), modifier = Modifier.size(18.dp))
                            Text("TRYCLOUDFLARE PUBLIC MCP URL", style = MaterialTheme.typography.labelSmall, color = Color(0xFF16A34A))
                        }
                        SelectionContainer {
                            Text(
                                text = "$publicUrl/mcp",
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(top = 2.dp)
                        ) {
                            Button(
                                onClick = { copyToClipboard("Tunnel MCP URL", "$publicUrl/mcp") },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.testTag("copy_tunnel_url_button")
                            ) {
                                Icon(Icons.Filled.ContentCopy, null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Copy Tunnel URL", style = MaterialTheme.typography.labelSmall)
                            }
                            OutlinedButton(
                                onClick = {
                                    val authHeaders = if (state.authMode == TunnelAuthMode.TOKEN_AUTH) {
                                        McpJson.obj("Authorization" to "Bearer ${state.authToken}")
                                    } else {
                                        emptyMap()
                                    }
                                    val configJson = McpJson.stringify(
                                        McpJson.obj(
                                            "mcpServers" to McpJson.obj(
                                                "scribeforge" to McpJson.obj(
                                                    "url" to "$publicUrl/mcp",
                                                    "headers" to authHeaders
                                                )
                                            )
                                        )
                                    )
                                    copyToClipboard("Claude / Cursor Config", configJson)
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.testTag("copy_agent_config_button")
                            ) {
                                Text("Copy Agent Config", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    } else if (state.serverRunning && state.tunnelPhase == TunnelPhase.STARTING) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Text(
                                text = state.tunnelStatusNote ?: "Establishing TryCloudflare tunnel (waiting for edge registration)...",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    // Local and LAN Endpoints
                    if (state.serverRunning) {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                        Text("LOCAL ENDPOINTS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${state.localEndpointUrl}/mcp",
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace
                            )
                            IconButton(
                                onClick = { copyToClipboard("Local MCP URL", "${state.localEndpointUrl}/mcp") },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(Icons.Filled.ContentCopy, contentDescription = "Copy local MCP URL", modifier = Modifier.size(16.dp))
                            }
                        }

                        if (state.lanEndpointUrl != null && state.allowLanAccess) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(
                                        text = "${state.lanEndpointUrl}/mcp",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace
                                    )
                                    Text("Same Wi-Fi Direct Access", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(
                                    onClick = { copyToClipboard("LAN MCP URL", "${state.lanEndpointUrl}/mcp") },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(Icons.Filled.ContentCopy, contentDescription = "Copy LAN MCP URL", modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    } else {
                        Text(
                            text = "Start the server to open an HTTP/SSE interface for Claude, Cursor, and MCP-compatible agents.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    state.errorMessage?.let { err ->
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }

            // Start / Stop Master Button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (state.serverRunning) {
                    Button(
                        onClick = { McpServerController.stopServer(context) },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.fillMaxWidth().testTag("stop_mcp_server_button")
                    ) {
                        Icon(Icons.Filled.Stop, null)
                        Spacer(Modifier.width(8.dp))
                        Text("Stop MCP Server")
                    }
                } else {
                    Button(
                        onClick = {
                            val newPort = portText.toIntOrNull()?.coerceIn(1024, 65535) ?: 8765
                            val cfg = McpTunnelConfig(
                                port = newPort,
                                allowLanAccess = allowLan,
                                authMode = authMode,
                                authToken = state.authToken.ifBlank { McpStateBus.generateSecureToken() },
                                enableCloudflareTunnel = enableTunnel,
                                edgeIpVersion = edgeIp,
                                haConnections = 1
                            )
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                !McpServerController.isNotificationPermissionGranted(context)
                            ) {
                                pendingStartConfig = cfg
                                notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                McpServerController.startServer(context, cfg)
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                        modifier = Modifier.fillMaxWidth().testTag("start_mcp_server_button")
                    ) {
                        Icon(Icons.Filled.PlayArrow, null)
                        Spacer(Modifier.width(8.dp))
                        Text("Start MCP Server")
                    }
                }
            }

            if (state.serverRunning && hasNotifPermission) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(horizontal = 2.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.NotificationsActive,
                        contentDescription = null,
                        tint = Color(0xFF16A34A),
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Persistent foreground service notification active (WakeLock + Wi-Fi Lock held)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotifPermission) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = MaterialTheme.shapes.small,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                    modifier = Modifier.fillMaxWidth().testTag("mcp_notif_permission_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.NotificationsOff,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = stringResource(R.string.mcp_notif_perm_missing_title),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Text(
                                text = stringResource(R.string.mcp_notif_perm_missing_body),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                }
                                runCatching { context.startActivity(intent) }
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.heightIn(min = 48.dp).testTag("mcp_enable_notifications_button")
                        ) {
                            Text(
                                text = stringResource(R.string.mcp_notif_perm_enable),
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }
            }

            if (!ignoringBatteryOpt) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = MaterialTheme.shapes.small,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth().testTag("mcp_battery_opt_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.BatterySaver,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = stringResource(R.string.mcp_battery_opt_title),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            Text(
                                text = stringResource(R.string.mcp_battery_opt_body),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                                runCatching { context.startActivity(intent) }
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.heightIn(min = 48.dp).testTag("mcp_battery_settings_button")
                        ) {
                            Text(
                                text = stringResource(R.string.mcp_battery_opt_action),
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }
            }

            copyNotification?.let { msg ->
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }

            HorizontalDivider()

            // Authentication Mode Options: (1) Token Auth, (2) No-Auth
            Text("SECURITY & AUTHENTICATION", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = authMode == TunnelAuthMode.TOKEN_AUTH,
                    onClick = {
                        authMode = TunnelAuthMode.TOKEN_AUTH
                        McpServerController.updateLiveAuthMode(context, TunnelAuthMode.TOKEN_AUTH)
                    },
                    leadingIcon = { Icon(Icons.Filled.Lock, null, modifier = Modifier.size(16.dp)) },
                    label = { Text("Token Auth (Bearer)") },
                    modifier = Modifier.weight(1f).testTag("auth_mode_token_chip")
                )
                FilterChip(
                    selected = authMode == TunnelAuthMode.NO_AUTH,
                    onClick = {
                        authMode = TunnelAuthMode.NO_AUTH
                        McpServerController.updateLiveAuthMode(context, TunnelAuthMode.NO_AUTH)
                    },
                    leadingIcon = { Icon(Icons.Filled.LockOpen, null, modifier = Modifier.size(16.dp)) },
                    label = { Text("No-Auth (Open)") },
                    modifier = Modifier.weight(1f).testTag("auth_mode_noauth_chip")
                )
            }

            if (authMode == TunnelAuthMode.TOKEN_AUTH) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = MaterialTheme.shapes.small,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("BEARER TOKEN", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            SelectionContainer {
                                Text(
                                    text = state.authToken.ifBlank { "sf_token..." },
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        IconButton(
                            onClick = { copyToClipboard("Token", state.authToken) },
                            modifier = Modifier.size(48.dp).testTag("copy_token_button")
                        ) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = "Copy Bearer token", modifier = Modifier.size(18.dp))
                        }
                        IconButton(
                            onClick = {
                                val refreshed = McpServerController.regenerateToken(context)
                                copyToClipboard("Regenerated token", refreshed)
                            },
                            modifier = Modifier.size(48.dp).testTag("regen_token_button")
                        ) {
                            Icon(Icons.Filled.Refresh, contentDescription = "Regenerate Bearer token", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            } else {
                Surface(
                    color = if (enableTunnel) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceVariant,
                    shape = MaterialTheme.shapes.small,
                    border = BorderStroke(
                        1.dp,
                        if (enableTunnel) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outlineVariant
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (enableTunnel) {
                            "Warning: Public TryCloudflare Tunnel is enabled without authentication. Anyone with the URL can read and modify your projects. Switch to Token Auth for remote access."
                        } else {
                            "No-Auth allows AI agents to connect without sending a Bearer token header. Suitable only for trusted local testing."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (enableTunnel) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            HorizontalDivider()

            // TryCloudflare Tunnel & Android Optimization Settings
            Text("TRYCLOUDFLARE (ANDROID 14/15/16 OPTIMIZED)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Enable Public Tunnel", style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = "Generates a public https://*.trycloudflare.com endpoint for remote AI agents",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = enableTunnel,
                    onCheckedChange = {
                        enableTunnel = it
                        saveCurrentConfig(context, portText, allowLan, authMode, it, edgeIp)
                    },
                    modifier = Modifier.testTag("enable_tunnel_switch")
                )
            }

            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Filled.Security, null, modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.primary)
                        Text("Android Mobile Network Tuning", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    }
                    Text(
                        text = "• Protocol: Multi-profile Auto (QUIC/HTTP/2) + IPv4 fallback ladder with edge registration verification\n" +
                            "• Trust: System & APEX CA trust store exported to sandbox\n" +
                            "• DNS: Active Android resolvers via resolv.conf + CF_ANDROID_DNS (1.1.1.1 / 8.8.8.8 fallback)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Edge IP Version:", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    EdgeIpVersion.entries.forEach { v ->
                        FilterChip(
                            selected = edgeIp == v,
                            onClick = {
                                edgeIp = v
                                saveCurrentConfig(context, portText, allowLan, authMode, enableTunnel, v)
                            },
                            label = { Text(v.label, style = MaterialTheme.typography.bodySmall) }
                        )
                    }
                }
            }

            // LAN & Local Port Settings
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Allow Wi-Fi / LAN Devices", style = MaterialTheme.typography.titleSmall)
                    Text("Binds to 0.0.0.0 so computers on the same network can connect directly", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(
                    checked = allowLan,
                    onCheckedChange = {
                        allowLan = it
                        saveCurrentConfig(context, portText, it, authMode, enableTunnel, edgeIp)
                    },
                    modifier = Modifier.testTag("allow_lan_switch")
                )
            }

            OutlinedTextField(
                value = portText,
                onValueChange = {
                    portText = it
                    saveCurrentConfig(context, it, allowLan, authMode, enableTunnel, edgeIp)
                },
                label = { Text("Local Port") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("mcp_port_input")
            )

            HorizontalDivider()

            // Mini AI Agent MCP Workflow Guide
            val mcpWorkflowGuide = remember {
                "ScribeForge MCP AI Workflow:\n" +
                    "1. Syntax & Icons: Call get_dsl_spec and list_icons (or list_templates) to inspect valid .sf headers, commands, and icon names.\n" +
                    "2. Draft / Edit Script: Use create_project, set_script, add_scene, add_element, or patch_script_lines.\n" +
                    "3. Check & Fix Overlaps: Call get_overlaps (or inspect overlaps[] on validate_script / mutation responses). Read culpritSegments (exact snippet, columns, and reason) and adjust at (x, y), scale:/size:, row/col layout, or insert 'erase <opId>'.\n" +
                    "4. Visual QA & Export: Call render_screenshot or render_storyboard (showOpBounds:true) to inspect spacing, then export_project_video."
            }
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Info,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = stringResource(R.string.mcp_workflow_title),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        OutlinedButton(
                            onClick = { copyToClipboard("MCP AI Workflow", mcpWorkflowGuide) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("copy_mcp_workflow_button")
                        ) {
                            Icon(Icons.Filled.ContentCopy, null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.mcp_workflow_copy),
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                    Text(
                        text = "1. Syntax & Icons: Call get_dsl_spec + list_icons before authoring .sf scenes.\n" +
                            "2. Edit Script: Use create_project, set_script, add_element, or patch_script_lines.\n" +
                            "3. Check Overlaps: Call get_overlaps (or inspect overlaps[].culpritSegments) to locate colliding coordinates, scale/size, or captions and adjust spacing.\n" +
                            "4. Visual QA & Export: Verify frames via render_screenshot(showOpBounds:true), then export_project_video.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            HorizontalDivider()

            // Canvas Screenshot Inspection Playground (Allows user to test the screenshot API live)
            Text("CANVAS SCREENSHOT PLAYGROUND", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                "Verify what AI agents capture through the 'render_screenshot' and 'render_storyboard' tools.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (!activeProjectId.isNullOrBlank() && !activeScriptSource.isNullOrBlank()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Timeline Timestamp: ${String.format(java.util.Locale.US, "%.1fs", testTimeSec)}", style = MaterialTheme.typography.bodySmall)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Bounds", style = MaterialTheme.typography.labelSmall)
                            Spacer(Modifier.width(4.dp))
                            Switch(
                                checked = testShowBounds,
                                onCheckedChange = { testShowBounds = it }
                            )
                        }
                    }

                    Slider(
                        value = testTimeSec,
                        onValueChange = { testTimeSec = it },
                        valueRange = 0f..15f,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Button(
                        onClick = {
                            testLoading = true
                            coroutineScope.launch(Dispatchers.Default) {
                                val app = context.applicationContext as ScribeForgeApp
                                val shot = app.screenshotRenderer.renderFrame(
                                    projectId = activeProjectId,
                                    scriptSource = activeScriptSource,
                                    timeMs = (testTimeSec * 1000f).toLong(),
                                    showOpBounds = testShowBounds,
                                    requestedWidth = 720
                                )
                                withContext(Dispatchers.Main) {
                                    testScreenshotResult = shot
                                    testLoading = false
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().testTag("capture_test_screenshot_button")
                    ) {
                        Icon(Icons.Filled.CameraAlt, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (testLoading) "Capturing Frame..." else "Capture Canvas Screenshot")
                    }

                    testScreenshotResult?.let { res ->
                        val bmp = remember(res.base64Data) {
                            val bytes = McpJson.parse("null") // dummy trigger
                            val raw = android.util.Base64.decode(res.base64Data, android.util.Base64.DEFAULT)
                            BitmapFactory.decodeByteArray(raw, 0, raw.size)
                        }
                        if (bmp != null) {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.small,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Image(
                                        bitmap = bmp.asImageBitmap(),
                                        contentDescription = "Test screenshot preview",
                                        modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
                                    )
                                    Text(
                                        text = "${res.widthPx}x${res.heightPx} · Scene '${res.activeSceneId}' · ${res.visibleOps.size} elements visible",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                Text(
                    text = "Open a project in Studio to test live canvas screenshot captures.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            HorizontalDivider()

            // Live Logs
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Filled.Terminal, null, modifier = Modifier.size(16.dp))
                    Text("LIVE LOGS (${state.logs.size})", style = MaterialTheme.typography.labelSmall)
                }
                TextButton(onClick = { showLogs = !showLogs }) {
                    Text(if (showLogs) "Hide Logs" else "Show Logs")
                }
            }

            if (showLogs) {
                val logScrollState = rememberScrollState()
                LaunchedEffect(showLogs, state.logs.size, state.logs.lastOrNull()) {
                    if (showLogs && logScrollState.maxValue > 0) {
                        logScrollState.scrollTo(logScrollState.maxValue)
                    }
                }
                Surface(
                    color = Color(0xFF0F172A),
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 200.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .padding(8.dp)
                            .verticalScroll(logScrollState),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        if (state.logs.isEmpty()) {
                            Text("No logs yet. Start the server to see connection events.", style = MaterialTheme.typography.labelSmall, color = Color(0xFF94A3B8))
                        } else {
                            state.logs.forEach { line ->
                                Text(line, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, color = Color(0xFFE2E8F0))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusBadge(serverRunning: Boolean, tunnelPhase: TunnelPhase) {
    val (color, text) = when {
        !serverRunning -> Color(0xFF64748B) to "Stopped"
        tunnelPhase == TunnelPhase.ONLINE -> Color(0xFF16A34A) to "Tunnel Live"
        tunnelPhase == TunnelPhase.STARTING -> Color(0xFF0284C7) to "Starting"
        tunnelPhase == TunnelPhase.ERROR -> Color(0xFFDC2626) to "Error"
        else -> Color(0xFFD97706) to "Local Only"
    }

    Surface(
        color = color.copy(alpha = 0.15f),
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(1.dp, color.copy(alpha = 0.4f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(color)
            )
            Text(text, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = color)
        }
    }
}

private fun saveCurrentConfig(
    context: android.content.Context,
    portText: String,
    allowLan: Boolean,
    authMode: TunnelAuthMode,
    enableTunnel: Boolean,
    edgeIp: EdgeIpVersion
) {
    val p = portText.toIntOrNull()?.coerceIn(1024, 65535) ?: 8765
    val cfg = McpServerController.loadConfig(context).copy(
        port = p,
        allowLanAccess = allowLan,
        authMode = authMode,
        enableCloudflareTunnel = enableTunnel,
        edgeIpVersion = edgeIp
    )
    McpServerController.saveConfig(context, cfg)
}
