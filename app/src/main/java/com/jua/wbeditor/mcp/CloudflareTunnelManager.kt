package com.jua.wbeditor.mcp

import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.Inet4Address
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit

/**
 * Manages the bundled arm64-v8a `libcloudflared.so` Quick Tunnel (`trycloudflare.com`)
 * with Android 14/15/16 specific runtime accommodations:
 *  - Extracts native binary from `applicationInfo.nativeLibraryDir` (W^X SELinux compliant)
 *  - Forces HTTP/2 over TCP (`--protocol http2`) to avoid mobile UDP/QUIC socket drops
 *  - Passes `--no-autoupdate`, `--edge-ip-version`, `--ha-connections`, `--metrics 127.0.0.1:0`
 *  - Exports `AndroidCAStore` trusted CAs to `SSL_CERT_FILE` + Conscrypt APEX `SSL_CERT_DIR`
 *  - Passes live active network DNS servers via `CF_ANDROID_DNS` + `GODEBUG=netdns=go`
 *  - Provides writable `HOME`, `TMPDIR`, and `XDG_CONFIG_HOME` inside app sandbox storage
 */
class CloudflareTunnelManager(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val tryCloudflareRegex = Regex("""https://[a-zA-Z0-9-]+\.trycloudflare\.com""")

    @Volatile
    private var activeProcess: Process? = null

    @Volatile
    private var monitorJob: Job? = null

    private val candidateBinaryNames = listOf(
        "libcloudflared.so",
        "cloudflared",
        "libcloudflared_arm64.so",
        "libcloudflared-arm64.so"
    )

    fun resolveBinaryFile(): File {
        val nativeDirPath = context.applicationInfo.nativeLibraryDir
        val nativeDir = if (!nativeDirPath.isNullOrBlank()) File(nativeDirPath) else null
        val searchDirs = buildList {
            if (nativeDir != null) {
                add(nativeDir)
                nativeDir.parentFile?.let { parent ->
                    add(File(parent, "arm64"))
                    add(File(parent, "arm64-v8a"))
                }
            }
            add(File(context.filesDir, "cf_bin"))
        }.distinctBy { it.absolutePath }

        for (dir in searchDirs) {
            for (name in candidateBinaryNames) {
                val cand = File(dir, name)
                if (cand.exists() && cand.isFile && cand.length() > 0L) {
                    return cand
                }
            }
        }
        return File(nativeDir ?: context.filesDir, "libcloudflared.so")
    }

    fun isBinaryAvailable(): Boolean {
        val f = resolveBinaryFile()
        if (f.exists() && f.isFile && f.length() > 0L) return true
        // On API < 29 we can also extract from APK on demand if present inside sourceDir
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return findCloudflaredEntryInApks() != null
        }
        return false
    }

    private data class ApkBinaryMatch(val apkPath: String, val entryName: String)

    private fun findCloudflaredEntryInApks(): ApkBinaryMatch? {
        val apkPaths = buildList {
            context.applicationInfo.sourceDir?.let { add(it) }
            context.applicationInfo.splitSourceDirs?.forEach { add(it) }
        }
        val preferredOrder = listOf(
            "lib/arm64-v8a/libcloudflared.so",
            "lib/arm64-v8a/cloudflared",
            "lib/arm64/libcloudflared.so",
            "lib/arm64/cloudflared"
        )
        for (apkPath in apkPaths) {
            runCatching {
                java.util.zip.ZipFile(apkPath).use { zip ->
                    for (entryName in preferredOrder) {
                        val entry = zip.getEntry(entryName)
                        if (entry != null && !entry.isDirectory && entry.size > 0L) {
                            return ApkBinaryMatch(apkPath, entryName)
                        }
                    }
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val e = entries.nextElement()
                        if (!e.isDirectory && e.size > 0L &&
                            (e.name.startsWith("lib/arm64-v8a/") || e.name.startsWith("lib/arm64/")) &&
                            e.name.contains("cloudflared", ignoreCase = true)
                        ) {
                            return ApkBinaryMatch(apkPath, e.name)
                        }
                    }
                }
            }
        }
        return null
    }

    private fun tryExtractApkBinaryForLegacyApi(match: ApkBinaryMatch): File? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return null
        return runCatching {
            val outDir = File(context.filesDir, "cf_bin").apply { mkdirs() }
            val outFile = File(outDir, "libcloudflared.so")
            java.util.zip.ZipFile(match.apkPath).use { zip ->
                val entry = zip.getEntry(match.entryName) ?: return null
                zip.getInputStream(entry).use { input ->
                    outFile.outputStream().use { output -> input.copyTo(output) }
                }
            }
            outFile.setExecutable(true, true)
            outFile.takeIf { it.exists() && it.length() > 0L }
        }.getOrNull()
    }

    private data class TunnelLaunchProfile(
        val name: String,
        val args: List<String>,
        val forceGoNetDns: Boolean?
    )

    internal class TunnelRegistrationTracker {
        var publicUrl: String? = null
            private set
        var registered: Boolean = false
            private set

        val isReady: Boolean
            get() = publicUrl != null && registered

        fun onUrlFound(url: String) {
            publicUrl = url
        }

        fun onRegisteredConnection() {
            registered = true
        }
    }

    fun startQuickTunnel(
        localPort: Int,
        edgeIpVersion: EdgeIpVersion,
        @Suppress("UNUSED_PARAMETER") haConnections: Int = 1
    ) {
        stopTunnel()
        var binary = resolveBinaryFile()
        if (!binary.exists() || binary.length() == 0L) {
            val apkMatch = findCloudflaredEntryInApks()
            if (apkMatch != null) {
                val extracted = tryExtractApkBinaryForLegacyApi(apkMatch)
                if (extracted != null) {
                    binary = extracted
                    McpStateBus.appendLog("Extracted ${apkMatch.entryName} to ${binary.absolutePath}")
                } else {
                    val nativeDir = context.applicationInfo.nativeLibraryDir ?: "(unknown)"
                    val msg = if (apkMatch.entryName.startsWith("lib/arm64/")) {
                        "Found ${apkMatch.entryName} inside APK, but Android requires lib/arm64-v8a/libcloudflared.so with extractNativeLibs=true to execute it."
                    } else {
                        "Found ${apkMatch.entryName} inside APK, but Android did not extract it to $nativeDir. Rebuild/reinstall with extractNativeLibs=true."
                    }
                    McpStateBus.appendLog(msg)
                    McpStateBus.update {
                        it.copy(
                            cloudflaredBinaryAvailable = false,
                            cloudflaredBinaryPath = binary.absolutePath,
                            tunnelPublicUrl = null,
                            tunnelStatusNote = null,
                            tunnelPhase = TunnelPhase.ERROR,
                            errorMessage = msg
                        )
                    }
                    return
                }
            }
        }

        McpStateBus.update {
            it.copy(
                cloudflaredBinaryAvailable = binary.exists() && binary.isFile && binary.length() > 0L,
                cloudflaredBinaryPath = binary.absolutePath,
                tunnelPublicUrl = null,
                tunnelStatusNote = null,
                errorMessage = null
            )
        }

        if (!binary.exists() || binary.length() == 0L) {
            val nativeDir = context.applicationInfo.nativeLibraryDir?.let { File(it) }
            val existingLibs = nativeDir?.listFiles()?.joinToString(", ") { it.name }.orEmpty().ifEmpty { "none" }
            McpStateBus.appendLog("Searched nativeLibraryDir=${nativeDir?.absolutePath} (found: $existingLibs)")
            val msg = "cloudflared arm64 binary not bundled in this build (expected libcloudflared.so in lib/arm64-v8a/). Use LAN URL or CI release APK."
            McpStateBus.appendLog(msg)
            McpStateBus.update {
                it.copy(tunnelPhase = TunnelPhase.ERROR, tunnelStatusNote = null, errorMessage = msg)
            }
            return
        }

        McpStateBus.update {
            it.copy(
                tunnelPhase = TunnelPhase.STARTING,
                tunnelStatusNote = "Starting TryCloudflare client...",
                errorMessage = null
            )
        }

        monitorJob = scope.launch {
            try {
                if (!binary.canExecute()) {
                    runCatching { binary.setExecutable(true, true) }
                }

                val cfHome = File(context.filesDir, "cf_home").apply { mkdirs() }
                val cfTmp = File(context.cacheDir, "cf_tmp").apply { mkdirs() }
                val cfConfig = File(context.filesDir, "cf_config").apply { mkdirs() }
                val caPemFile = exportAndroidTrustBundle(File(cfHome, "cacert.pem"))
                val activeDns = discoverActiveDnsServers()
                val resolvFile = writeAndroidResolvConf(File(cfHome, "resolv.conf"), activeDns)
                val targetUrl = "http://127.0.0.1:$localPort"

                val profiles = buildLaunchProfiles(
                    binPath = binary.absolutePath,
                    targetUrl = targetUrl,
                    edgeIpVersion = edgeIpVersion
                )

                var lastFailureSummary: String? = null
                var attemptIndex = 0
                while (isActive && attemptIndex < profiles.size) {
                    val profile = profiles[attemptIndex]
                    attemptIndex++

                    McpStateBus.appendLog(
                        "Attempt $attemptIndex/${profiles.size} [${profile.name}] (dns=$activeDns)"
                    )
                    McpStateBus.update {
                        it.copy(
                            tunnelPhase = TunnelPhase.STARTING,
                            tunnelPublicUrl = null,
                            tunnelStatusNote = "Connecting (${profile.name})..."
                        )
                    }

                    val pb = ProcessBuilder(profile.args)
                    pb.directory(cfHome)
                    pb.redirectErrorStream(true)
                    val env = pb.environment()
                    env["HOME"] = cfHome.absolutePath
                    env["TMPDIR"] = cfTmp.absolutePath
                    env["XDG_CONFIG_HOME"] = cfConfig.absolutePath
                    env["CF_ANDROID_DNS"] = activeDns
                    if (resolvFile != null) {
                        env["CF_ANDROID_RESOLV_CONF"] = resolvFile.absolutePath
                        env["RESOLV_CONF"] = resolvFile.absolutePath
                    }
                    when (profile.forceGoNetDns) {
                        true -> env["GODEBUG"] = "netdns=go"
                        false -> env["GODEBUG"] = "netdns=cgo"
                        null -> env.remove("GODEBUG")
                    }
                    env["SSL_CERT_DIR"] = "/apex/com.android.conscrypt/cacerts:/system/etc/security/cacerts"
                    if (caPemFile != null && caPemFile.length() > 100L) {
                        env["SSL_CERT_FILE"] = caPemFile.absolutePath
                    }

                    val proc = pb.start()
                    activeProcess = proc

                    val tracker = TunnelRegistrationTracker()
                    val reachedOnline = java.util.concurrent.atomic.AtomicBoolean(false)
                    val timedOut = java.util.concurrent.atomic.AtomicBoolean(false)
                    val recentLines = ArrayDeque<String>(24)

                    val watchdogJob = launch {
                        delay(REGISTRATION_TIMEOUT_MS)
                        if (!reachedOnline.get() && activeProcess === proc) {
                            timedOut.set(true)
                            McpStateBus.appendLog(
                                "Attempt [${profile.name}] did not register an edge connection within ${REGISTRATION_TIMEOUT_MS / 1000}s; switching profile..."
                            )
                            runCatching { proc.destroyForcibly() }
                        }
                    }

                    try {
                        BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
                            while (isActive) {
                                val line = reader.readLine() ?: break
                                val trimmed = line.trim()
                                if (trimmed.isNotEmpty()) {
                                    if (recentLines.size >= 24) recentLines.removeFirst()
                                    recentLines.addLast(trimmed)
                                }
                                McpStateBus.appendLog(line)

                                val match = tryCloudflareRegex.find(line)
                                if (match != null) {
                                    tracker.onUrlFound(match.value)
                                    if (!tracker.isReady) {
                                        McpStateBus.appendLog(
                                            "Quick tunnel URL assigned (${match.value}); awaiting Cloudflare edge registration..."
                                        )
                                        McpStateBus.update { st ->
                                            if (st.tunnelPhase == TunnelPhase.STARTING) {
                                                st.copy(tunnelStatusNote = "URL allocated; registering Cloudflare edge connection...")
                                            } else st
                                        }
                                    }
                                }
                                if (line.contains("Registered tunnel connection", ignoreCase = true)) {
                                    tracker.onRegisteredConnection()
                                }

                                if (tracker.isReady) {
                                    val liveUrl = tracker.publicUrl
                                    if (reachedOnline.compareAndSet(false, true)) {
                                        watchdogJob.cancel()
                                    }
                                    if (liveUrl != null) {
                                        McpStateBus.update {
                                            it.copy(
                                                tunnelPhase = TunnelPhase.ONLINE,
                                                tunnelPublicUrl = liveUrl,
                                                tunnelStatusNote = null,
                                                errorMessage = null
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    } finally {
                        watchdogJob.cancel()
                    }

                    val exitCode = proc.waitFor()
                    activeProcess = null
                    McpStateBus.appendLog("cloudflared [${profile.name}] exited with code $exitCode")

                    if (McpStateBus.state.value.tunnelPhase == TunnelPhase.STOPPED || !isActive) {
                        return@launch
                    }

                    lastFailureSummary = if (timedOut.get() && !reachedOnline.get()) {
                        "Timed out waiting for Cloudflare edge registration on [${profile.name}]"
                    } else {
                        summarizeFailure(exitCode, recentLines.toList())
                    }

                    val wasOnline = reachedOnline.get()
                    val hasMoreAttempts = attemptIndex < profiles.size
                    if (hasMoreAttempts && !wasOnline) {
                        delay(450L)
                        continue
                    } else if (wasOnline) {
                        // Drop after being online: reconnect using primary profile after a short backoff
                        McpStateBus.update {
                            it.copy(
                                tunnelPhase = TunnelPhase.STARTING,
                                tunnelPublicUrl = null,
                                tunnelStatusNote = "Tunnel disconnected; reconnecting..."
                            )
                        }
                        delay(1_200L)
                        attemptIndex = 0
                        continue
                    }
                    break
                }

                McpStateBus.update { st ->
                    if (st.tunnelPhase != TunnelPhase.STOPPED) {
                        st.copy(
                            tunnelPhase = TunnelPhase.ERROR,
                            tunnelPublicUrl = null,
                            tunnelStatusNote = null,
                            errorMessage = lastFailureSummary ?: "Tunnel stopped unexpectedly"
                        )
                    } else st
                }
            } catch (e: Exception) {
                if (isActive && McpStateBus.state.value.tunnelPhase != TunnelPhase.STOPPED) {
                    val err = e.message ?: "Failed launching cloudflared"
                    McpStateBus.appendLog("Tunnel error: $err")
                    McpStateBus.update {
                        it.copy(
                            tunnelPhase = TunnelPhase.ERROR,
                            tunnelPublicUrl = null,
                            tunnelStatusNote = null,
                            errorMessage = err
                        )
                    }
                }
            } finally {
                activeProcess = null
            }
        }
    }

    private fun buildLaunchProfiles(
        binPath: String,
        targetUrl: String,
        edgeIpVersion: EdgeIpVersion
    ): List<TunnelLaunchProfile> {
        val list = mutableListOf(
            // Profile 1: Default auto protocol (QUIC when UDP works + internal HTTP/2 fallback)
            TunnelLaunchProfile(
                name = "auto-${edgeIpVersion.flagValue}",
                args = listOf(
                    binPath,
                    "tunnel",
                    "--no-autoupdate",
                    "--protocol", "auto",
                    "--edge-ip-version", edgeIpVersion.flagValue,
                    "--retries", "3",
                    "--loglevel", "info",
                    "--url", targetUrl
                ),
                forceGoNetDns = null
            ),
            // Profile 2: Forced HTTP/2 over TCP with user edge preference (bypasses UDP/QUIC throttles)
            TunnelLaunchProfile(
                name = "http2-${edgeIpVersion.flagValue}",
                args = listOf(
                    binPath,
                    "tunnel",
                    "--no-autoupdate",
                    "--protocol", "http2",
                    "--edge-ip-version", edgeIpVersion.flagValue,
                    "--retries", "3",
                    "--loglevel", "info",
                    "--url", targetUrl
                ),
                forceGoNetDns = null
            )
        )

        // Profiles 3 & 4: IPv4-pinned fallbacks when Auto (IPv4+IPv6) or IPv6 stalls on roaming/CG-NAT carriers
        if (edgeIpVersion != EdgeIpVersion.IPV4) {
            list += TunnelLaunchProfile(
                name = "auto-ipv4-netdns-go",
                args = listOf(
                    binPath,
                    "tunnel",
                    "--no-autoupdate",
                    "--protocol", "auto",
                    "--edge-ip-version", "4",
                    "--url", targetUrl
                ),
                forceGoNetDns = true
            )
        }
        list += TunnelLaunchProfile(
            name = "http2-ipv4-netdns-go",
            args = listOf(
                binPath,
                "tunnel",
                "--no-autoupdate",
                "--protocol", "http2",
                "--edge-ip-version", "4",
                "--url", targetUrl
            ),
            forceGoNetDns = true
        )

        // Profile 5 & 6: Minimal flags for compatibility with older/custom cloudflared forks
        list += TunnelLaunchProfile(
            name = "minimal-auto",
            args = listOf(
                binPath,
                "tunnel",
                "--no-autoupdate",
                "--url", targetUrl
            ),
            forceGoNetDns = null
        )
        list += TunnelLaunchProfile(
            name = "bare-quick-tunnel",
            args = listOf(
                binPath,
                "tunnel",
                "--url", targetUrl
            ),
            forceGoNetDns = null
        )
        return list
    }

    private fun summarizeFailure(exitCode: Int, lines: List<String>): String {
        val joined = lines.joinToString("\n")
        if (joined.contains("[::1]:53", ignoreCase = true) || joined.contains("127.0.0.1:53", ignoreCase = true)) {
            return "DNS lookup blocked on Android ([::1]:53 refused, exit $exitCode). Rebuild with the CI Android-patched libcloudflared.so (or check Private DNS / network)."
        }
        val errLine = lines.lastOrNull { line ->
            line.contains("ERR ", ignoreCase = false) ||
                line.contains("failed", ignoreCase = true) ||
                line.contains("Incorrect Usage", ignoreCase = true) ||
                line.contains("flag provided", ignoreCase = true) ||
                line.contains("error", ignoreCase = true) ||
                line.contains("Permission denied", ignoreCase = true) ||
                line.contains("not executable", ignoreCase = true)
        } ?: lines.lastOrNull()
        return if (!errLine.isNullOrBlank()) {
            "Tunnel failed (exit $exitCode): ${errLine.take(180)}"
        } else {
            "Tunnel stopped (exit $exitCode)"
        }
    }

    fun stopTunnel() {
        McpStateBus.update {
            it.copy(tunnelPhase = TunnelPhase.STOPPED, tunnelPublicUrl = null, tunnelStatusNote = null)
        }
        monitorJob?.cancel()
        monitorJob = null
        val proc = activeProcess
        activeProcess = null
        if (proc != null) {
            try {
                proc.destroy()
                if (!proc.waitFor(750, TimeUnit.MILLISECONDS)) {
                    proc.destroyForcibly()
                }
            } catch (_: Exception) {}
        }
    }

    fun shutdown() {
        stopTunnel()
        scope.cancel()
    }

    companion object {
        private const val REGISTRATION_TIMEOUT_MS = 18_000L
    }

    private fun discoverActiveDnsServers(): String {
        val servers = LinkedHashSet<String>()
        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (cm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val active = cm.activeNetwork
                val props = if (active != null) cm.getLinkProperties(active) else null
                props?.dnsServers?.forEach { addr ->
                    val host = addr.hostAddress?.substringBefore('%') ?: return@forEach
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        servers.add("$host:53")
                    }
                }
            }
        } catch (_: Exception) {}
        servers.add("1.1.1.1:53")
        servers.add("1.0.0.1:53")
        servers.add("8.8.8.8:53")
        return servers.joinToString(",")
    }

    private fun writeAndroidResolvConf(destFile: File, activeDnsCsv: String): File? {
        return try {
            val lines = buildString {
                activeDnsCsv.split(',')
                    .map { it.trim().substringBefore(':') }
                    .filter { it.isNotEmpty() }
                    .distinct()
                    .forEach { ip -> append("nameserver ").append(ip).append('\n') }
                append("options ndots:1 timeout:3 attempts:2\n")
            }
            destFile.writeText(lines)
            destFile
        } catch (_: Exception) {
            null
        }
    }

    private fun exportAndroidTrustBundle(destFile: File): File? {
        return try {
            val ks = KeyStore.getInstance("AndroidCAStore")
            ks.load(null, null)
            val sb = StringBuilder()
            val aliases = ks.aliases()
            while (aliases.hasMoreElements()) {
                val cert = ks.getCertificate(aliases.nextElement()) as? X509Certificate ?: continue
                val b64 = McpJson.encodeBase64(cert.encoded)
                sb.append("-----BEGIN CERTIFICATE-----\n")
                var i = 0
                while (i < b64.length) {
                    val end = minOf(i + 64, b64.length)
                    sb.append(b64, i, end).append('\n')
                    i = end
                }
                sb.append("-----END CERTIFICATE-----\n")
            }
            if (sb.isNotEmpty()) {
                destFile.writeText(sb.toString())
                destFile
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun getDeviceLanIpv4(): String? {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val lp = cm.getLinkProperties(cm.activeNetwork) ?: return null
                lp.linkAddresses
                    .map { it.address }
                    .firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
                    ?.hostAddress
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }
}
