package com.perfx.monitor.telemetry

import android.os.SystemClock
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL

object PingMonitor {
    private val DNS_HOSTS = setOf("8.8.8.8", "8.8.4.4", "1.1.1.1", "1.0.0.1", "9.9.9.9")
    private const val DNS_TTL_MS = 60_000L

    private const val DEFAULT_HTTP_PRIMARY = "https://cp.cloudflare.com/generate_204"
    private const val DEFAULT_HTTP_FALLBACK = "https://connectivitycheck.gstatic.com/generate_204"

    private val drainBuf = ByteArray(128)

    @Volatile private var cachedRawInput: String? = null
    @Volatile private var cachedHost = "8.8.8.8"
    @Volatile private var cachedExplicitPort: Int? = null
    @Volatile private var cachedAddr: InetAddress? = null
    @Volatile private var cachedAddrTimeMs = 0L
    @Volatile private var lastGoodPort = 53

    @Volatile private var cachedUrlStr: String = ""
    @Volatile private var cachedUrlObj: URL? = null
    @Volatile private var warmedHttpUrl: String = ""
    @Volatile private var forceGetForUrl: String = ""

    fun measureTcpPingMs(rawTarget: String, timeoutMs: Int = 1500): Int {
        val now = SystemClock.elapsedRealtime()
        if (rawTarget != cachedRawInput) {
            cachedRawInput = rawTarget
            val cleaned = rawTarget.trim()
                .ifEmpty { "8.8.8.8" }
                .removePrefix("https://")
                .removePrefix("http://")
                .substringBefore('/')
            cachedAddr = null
            cachedAddrTimeMs = 0L
            val colonIdx = cleaned.lastIndexOf(':')
            if (colonIdx > 0 && colonIdx < cleaned.length - 1 && cleaned.count { it == ':' } == 1) {
                cachedHost = cleaned.substring(0, colonIdx)
                cachedExplicitPort = cleaned.substring(colonIdx + 1).toIntOrNull()
            } else {
                cachedHost = cleaned
                cachedExplicitPort = null
            }
            lastGoodPort = if (cachedHost in DNS_HOSTS) 53 else 443
        }

        val addr = resolveAddress(cachedHost, now) ?: return -1
        val explicit = cachedExplicitPort
        if (explicit != null) {
            return tryConnect(addr, explicit, timeoutMs)
        }
        if (cachedHost in DNS_HOSTS) {
            return tryConnect(addr, 53, timeoutMs)
        }

        val primary = lastGoodPort
        val fallback = if (primary == 443) 80 else 443
        val rtt1 = tryConnect(addr, primary, timeoutMs)
        if (rtt1 >= 0) return rtt1

        val rtt2 = tryConnect(addr, fallback, timeoutMs)
        if (rtt2 >= 0) lastGoodPort = fallback
        return rtt2
    }

    fun measureHttpPingMs(rawTarget: String, timeoutMs: Int = 2500): Int {
        val isExplicitUrl = rawTarget.startsWith("http://") || rawTarget.startsWith("https://")
        val primaryUrl = if (isExplicitUrl) rawTarget.trim() else DEFAULT_HTTP_PRIMARY

        val rtt = executeHttpProbe(primaryUrl, timeoutMs)
        if (rtt >= 0 || isExplicitUrl) return rtt

        return executeHttpProbe(DEFAULT_HTTP_FALLBACK, timeoutMs)
    }

    private fun getOrCreateUrl(urlStr: String): URL {
        val current = cachedUrlObj
        if (current != null && cachedUrlStr == urlStr) return current
        return URL(urlStr).also {
            cachedUrlStr = urlStr
            cachedUrlObj = it
        }
    }

    private fun executeHttpProbe(urlStr: String, timeoutMs: Int): Int {
        if (warmedHttpUrl != urlStr) {
            if (singleHttpRequest(urlStr, timeoutMs) < 0) return -1
            warmedHttpUrl = urlStr
        }
        return singleHttpRequest(urlStr, timeoutMs)
    }

    private fun singleHttpRequest(urlStr: String, timeoutMs: Int): Int {
        val method = if (forceGetForUrl == urlStr) "GET" else "HEAD"
        val result = doHttpRequest(urlStr, method, timeoutMs)
        if (result == -405 && method == "HEAD") {
            forceGetForUrl = urlStr
            return doHttpRequest(urlStr, "GET", timeoutMs)
        }
        return result
    }

    private fun doHttpRequest(urlStr: String, method: String, timeoutMs: Int): Int {
        var conn: HttpURLConnection? = null
        return try {
            val url = getOrCreateUrl(urlStr)
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                useCaches = false
                instanceFollowRedirects = false
                setRequestProperty("Connection", "keep-alive")
                setRequestProperty("Cache-Control", "no-cache")
                setRequestProperty("Accept-Encoding", "identity")
            }
            val start = SystemClock.elapsedRealtime()
            val code = conn.responseCode
            val rtt = (SystemClock.elapsedRealtime() - start).toInt().coerceAtLeast(1)
            runCatching {
                conn.inputStream.use { stream ->
                    while (stream.read(drainBuf) != -1) Unit
                }
            }
            when {
                code == HttpURLConnection.HTTP_BAD_METHOD -> -405
                code in 200..399 -> rtt
                else -> -1
            }
        } catch (_: Throwable) {
            runCatching { conn?.disconnect() }
            if (warmedHttpUrl == urlStr) warmedHttpUrl = ""
            -1
        }
    }

    private fun resolveAddress(host: String, nowMs: Long): InetAddress? {
        val current = cachedAddr
        if (current != null && nowMs - cachedAddrTimeMs < DNS_TTL_MS) return current
        return runCatching {
            InetAddress.getByName(host).also {
                cachedAddr = it
                cachedAddrTimeMs = nowMs
            }
        }.getOrNull()
    }

    private fun tryConnect(addr: InetAddress, port: Int, timeoutMs: Int): Int {
        val socket = Socket()
        return try {
            socket.tcpNoDelay = true
            val start = SystemClock.elapsedRealtime()
            socket.connect(InetSocketAddress(addr, port), timeoutMs)
            (SystemClock.elapsedRealtime() - start).toInt().coerceAtLeast(1)
        } catch (_: Throwable) {
            -1
        } finally {
            runCatching { socket.close() }
        }
    }
}