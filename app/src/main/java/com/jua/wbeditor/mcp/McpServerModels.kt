package com.jua.wbeditor.mcp

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.security.SecureRandom

enum class TunnelAuthMode(val label: String, val description: String) {
    TOKEN_AUTH(
        label = "Auth Required (Bearer)",
        description = "Requires Authorization: Bearer <token> header on every MCP & screenshot request"
    ),
    NO_AUTH(
        label = "No-Auth (Open Sandbox)",
        description = "Allows any MCP client on the tunnel URL without a token header"
    )
}

enum class EdgeIpVersion(val flagValue: String, val label: String) {
    IPV4("4", "IPv4 (Mobile Safe)"),
    AUTO("auto", "Auto (IPv4 + IPv6)"),
    IPV6("6", "IPv6 Only")
}

enum class TunnelPhase {
    STOPPED,
    STARTING,
    ONLINE,
    ERROR
}

data class McpTunnelConfig(
    val port: Int = 8765,
    val allowLanAccess: Boolean = false,
    val authMode: TunnelAuthMode = TunnelAuthMode.TOKEN_AUTH,
    val authToken: String = "",
    val enableCloudflareTunnel: Boolean = true,
    val edgeIpVersion: EdgeIpVersion = EdgeIpVersion.AUTO,
    val haConnections: Int = 1
)

data class McpRuntimeState(
    val serverRunning: Boolean = false,
    val port: Int = 8765,
    val allowLanAccess: Boolean = false,
    val authMode: TunnelAuthMode = TunnelAuthMode.TOKEN_AUTH,
    val authToken: String = "",
    val localEndpointUrl: String = "",
    val lanEndpointUrl: String? = null,
    val tunnelPhase: TunnelPhase = TunnelPhase.STOPPED,
    val tunnelPublicUrl: String? = null,
    val cloudflaredBinaryAvailable: Boolean = false,
    val cloudflaredBinaryPath: String = "",
    val edgeIpVersion: EdgeIpVersion = EdgeIpVersion.AUTO,
    val haConnections: Int = 1,
    val requestCount: Long = 0L,
    val lastToolCall: String? = null,
    val tunnelStatusNote: String? = null,
    val errorMessage: String? = null,
    val logs: List<String> = emptyList()
) {
    val activeMcpUrl: String?
        get() = tunnelPublicUrl?.let { "$it/mcp" }
            ?: lanEndpointUrl?.takeIf { allowLanAccess }?.let { "$it/mcp" }
            ?: localEndpointUrl.takeIf { it.isNotEmpty() }?.let { "$it/mcp" }

    val tunnelActive: Boolean
        get() = tunnelPhase == TunnelPhase.ONLINE && !tunnelPublicUrl.isNullOrEmpty()
}

object McpStateBus {
    private val _state = MutableStateFlow(McpRuntimeState())
    val state: StateFlow<McpRuntimeState> = _state.asStateFlow()

    fun update(transform: (McpRuntimeState) -> McpRuntimeState) {
        _state.update(transform)
    }

    fun appendLog(line: String) {
        val clean = line.trim()
        if (clean.isEmpty()) return
        _state.update { current ->
            val updated = (current.logs + clean).takeLast(120)
            current.copy(logs = updated)
        }
    }

    fun generateSecureToken(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
        val rnd = SecureRandom()
        return buildString(32) {
            append("sf_")
            repeat(29) {
                append(alphabet[rnd.nextInt(alphabet.length)])
            }
        }
    }
}
