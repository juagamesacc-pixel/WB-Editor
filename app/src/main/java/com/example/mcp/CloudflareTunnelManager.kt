package com.example.mcp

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

    fun startQuickTunnel(
        localPort: Int,
        edgeIpVersion: EdgeIpVersion,
        haConnections: Int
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
                it.copy(tunnelPhase = TunnelPhase.ERROR, errorMessage = msg)
            }
            return
        }

        McpStateBus.update { it.copy(tunnelPhase = TunnelPhase.STARTING, errorMessage = null) }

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

                val args = listOf(
                    binary.absolutePath,
                    "tunnel",
                    "--no-autoupdate",
                    "--protocol", "http2",
                    "--edge-ip-version", edgeIpVersion.flagValue,
                    "--ha-connections", haConnections.coerceIn(1, 2).toString(),
                    "--retries", "5",
                    "--metrics", "127.0.0.1:0",
                    "--loglevel", "info",
                    "--url", "http://127.0.0.1:$localPort"
                )

                val pb = ProcessBuilder(args)
                pb.directory(cfHome)
                pb.redirectErrorStream(true)
                val env = pb.environment()
                env["HOME"] = cfHome.absolutePath
                env["TMPDIR"] = cfTmp.absolutePath
                env["XDG_CONFIG_HOME"] = cfConfig.absolutePath
                env["GODEBUG"] = "netdns=go"
                env["CF_ANDROID_DNS"] = activeDns
                env["SSL_CERT_DIR"] = "/apex/com.android.conscrypt/cacerts:/system/etc/security/cacerts"
                if (caPemFile != null) {
                    env["SSL_CERT_FILE"] = caPemFile.absolutePath
                }

                McpStateBus.appendLog("Starting HTTP/2 tunnel (edge=${edgeIpVersion.flagValue}, ha=${haConnections.coerceIn(1, 2)}, dns=$activeDns)")
                val proc = pb.start()
                activeProcess = proc

                BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
                    while (isActive) {
                        val line = reader.readLine() ?: break
                        McpStateBus.appendLog(line)
                        val match = tryCloudflareRegex.find(line)
                        if (match != null) {
                            val url = match.value
                            McpStateBus.update {
                                it.copy(
                                    tunnelPhase = TunnelPhase.ONLINE,
                                    tunnelPublicUrl = url,
                                    errorMessage = null
                                )
                            }
                        } else if (line.contains("Registered tunnel connection", ignoreCase = true)) {
                            McpStateBus.update { st ->
                                if (st.tunnelPublicUrl != null) st.copy(tunnelPhase = TunnelPhase.ONLINE) else st
                            }
                        }
                    }
                }

                val exitCode = proc.waitFor()
                McpStateBus.appendLog("cloudflared exited with code $exitCode")
                McpStateBus.update { st ->
                    if (st.tunnelPhase != TunnelPhase.STOPPED) {
                        st.copy(
                            tunnelPhase = TunnelPhase.ERROR,
                            tunnelPublicUrl = null,
                            errorMessage = st.errorMessage ?: "Tunnel stopped (exit $exitCode)"
                        )
                    } else st
                }
            } catch (e: Exception) {
                if (isActive) {
                    val err = e.message ?: "Failed launching cloudflared"
                    McpStateBus.appendLog("Tunnel error: $err")
                    McpStateBus.update {
                        it.copy(
                            tunnelPhase = TunnelPhase.ERROR,
                            tunnelPublicUrl = null,
                            errorMessage = err
                        )
                    }
                }
            } finally {
                activeProcess = null
            }
        }
    }

    fun stopTunnel() {
        McpStateBus.update {
            it.copy(tunnelPhase = TunnelPhase.STOPPED, tunnelPublicUrl = null)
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
