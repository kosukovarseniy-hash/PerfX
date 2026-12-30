package com.perfx.monitor.telemetry

import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.annotation.Keep
import com.perfx.monitor.ITelemetryService
import rikka.shizuku.SystemServiceHelper
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import kotlin.system.exitProcess

@Keep
class TelemetryUserService : ITelemetryService.Stub {

    @Keep
    constructor()

    companion object {
        const val FLAG_CPU = 1
        const val FLAG_GPU = 2
        const val FLAG_SOCD = 4
        const val FLAG_FPS = 8

        private val BYTES_LAYER = "layerName =".toByteArray(Charsets.US_ASCII)
        private val BYTES_PKG = "packageName =".toByteArray(Charsets.US_ASCII)
        private val BYTES_FRAMES = "totalFrames =".toByteArray(Charsets.US_ASCII)
        private val BYTES_FPS = "averageFPS =".toByteArray(Charsets.US_ASCII)
        private val BYTES_RESUMED = "ResumedActivity".toByteArray(Charsets.US_ASCII)

        private val REGEX_THERMAL_NAME = Regex("""mName=([A-Za-z0-9_.\-]+)""")
        private val REGEX_THERMAL_VALUE = Regex("""mValue=(-?\d+(?:\.\d+)?)""")
        private val REGEX_TOP_RESUMED =
            Regex("""(?:topResumedActivity|mResumedActivity|ResumedActivity).*?\s([A-Za-z0-9_.]+)/""")
    }

    private val serviceBinders = ConcurrentHashMap<String, IBinder>()
    private val dumpExecutor = Executors.newSingleThreadExecutor()

    private val cpuBuf = ByteArray(256)
    private val smallBuf = ByteArray(64)
    private val pipeBuf = ByteArray(8192)
    private val lineBuf = ByteArray(1024)

    private var cpuRaf: RandomAccessFile? = null
    private var cpuOpenFailed = false
    private var prevCpuTotal = 0L
    private var prevCpuIdle = 0L

    private var gpuRaf: RandomAccessFile? = null
    private var gpuMode = 0 // 0=не проверяли, 1=pct, 2=busy, -1=недоступно

    private var cachedSensorName: String? = null
    private var cachedSensorNeedleBytes: ByteArray = ByteArray(0)
    private var cachedSensorFile: File? = null
    private var sensorRaf: RandomAccessFile? = null
    private var sensorLookupDone = false

    @Volatile
    private var timeStatsEnabled = false

    override fun destroy() {
        runCatching { setFpsEnabled(false) }
        runCatching { cpuRaf?.close() }
        runCatching { gpuRaf?.close() }
        runCatching { sensorRaf?.close() }
        cpuRaf = null
        gpuRaf = null
        sensorRaf = null
        dumpExecutor.shutdownNow()
        exitProcess(0)
    }

    override fun setFpsEnabled(enabled: Boolean) {
        if (enabled && !timeStatsEnabled) {
            dumpServiceLineBytes("SurfaceFlinger", "--timestats", "-clear", "-enable") { _, _ -> true }
            timeStatsEnabled = true
        } else if (!enabled && timeStatsEnabled) {
            dumpServiceLineBytes("SurfaceFlinger", "--timestats", "-disable") { _, _ -> true }
            timeStatsEnabled = false
        }
    }

    override fun readTelemetry(sensorName: String?, flags: Int, foregroundPackage: String?): IntArray {
        val out = IntArray(4) { -1 } // [cpu, gpu, socd, fps]
        if ((flags and FLAG_CPU) != 0) out[0] = readCpuUsage()
        if ((flags and FLAG_GPU) != 0) out[1] = readGpuUsage()
        if ((flags and FLAG_SOCD) != 0) out[2] = readThermalSensor(sensorName ?: "socd")
        if ((flags and FLAG_FPS) != 0) out[3] = readFps(foregroundPackage.orEmpty())
        return out
    }

    override fun listThermalSensors(): Array<String> {
        val set = LinkedHashSet<String>()
        runCatching {
            val dir = File("/sys/class/thermal")
            dir.listFiles()?.forEach { zone ->
                if (zone.name.startsWith("thermal_zone")) {
                    val typeFile = File(zone, "type")
                    if (typeFile.canRead()) {
                        val name = typeFile.readText().trim()
                        if (name.isNotEmpty()) set.add(name)
                    }
                }
            }
        }
        if (set.isEmpty()) {
            dumpServiceLineBytes("thermalservice") { buf, len ->
                val line = String(buf, 0, len, Charsets.UTF_8)
                REGEX_THERMAL_NAME.findAll(line).forEach { set.add(it.groupValues[1]) }
                true
            }
        }
        val list = set.sorted().toMutableList()
        if (list.remove("socd")) list.add(0, "socd")
        return list.toTypedArray()
    }

    override fun getForegroundPackage(): String {
        var found = ""
        dumpServiceLineBytes("activity", "activities") { buf, len ->
            if (indexOfAscii(buf, 0, len, BYTES_RESUMED) >= 0) {
                val line = String(buf, 0, len, Charsets.UTF_8)
                REGEX_TOP_RESUMED.find(line)?.let {
                    found = it.groupValues[1]
                    return@dumpServiceLineBytes false
                }
            }
            true
        }
        return found
    }

    private fun getBinder(name: String): IBinder? {
        val cached = serviceBinders[name]
        if (cached != null && cached.isBinderAlive && cached.pingBinder()) return cached
        val fresh = runCatching { SystemServiceHelper.getSystemService(name) }.getOrNull()
        if (fresh != null && fresh.isBinderAlive) {
            serviceBinders[name] = fresh
            return fresh
        }
        serviceBinders.remove(name)
        return null
    }

    private fun dumpServiceLineBytes(
        service: String,
        vararg args: String,
        onLine: (ByteArray, Int) -> Boolean
    ): Boolean {
        val binder = getBinder(service)
        if (binder != null) {
            val pipe = runCatching { ParcelFileDescriptor.createPipe() }.getOrNull()
            if (pipe != null) {
                val readPfd = pipe[0]
                val writePfd = pipe[1]
                val future = dumpExecutor.submit {
                    try {
                        binder.dump(writePfd.fileDescriptor, args)
                    } catch (_: Throwable) {
                    } finally {
                        runCatching { writePfd.close() }
                    }
                }
                val ok = try {
                    val fd = readPfd.fileDescriptor
                    scanLinesFromSource(
                        readChunk = {
                            try {
                                Os.read(fd, pipeBuf, 0, pipeBuf.size)
                            } catch (e: ErrnoException) {
                                if (e.errno == OsConstants.EINTR) -2 else -1
                            }
                        },
                        onLine = onLine
                    )
                    true
                } catch (_: Throwable) {
                    false
                } finally {
                    runCatching { readPfd.close() }
                }
                runCatching { future.get(2, TimeUnit.SECONDS) }
                if (ok) return true
            }
        }

        return runCatching {
            val proc = ProcessBuilder("/system/bin/dumpsys", service, *args)
                .redirectErrorStream(true)
                .start()
            val input = proc.inputStream
            try {
                scanLinesFromSource(
                    readChunk = { input.read(pipeBuf) },
                    onLine = onLine
                )
            } finally {
                runCatching { input.close() }
                runCatching { proc.destroy() }
            }
            runCatching { proc.waitFor() }
            true
        }.getOrDefault(false)
    }

    private inline fun scanLinesFromSource(
        readChunk: () -> Int,
        onLine: (ByteArray, Int) -> Boolean
    ) {
        var lineLen = 0
        var overflowing = false
        loop@ while (true) {
            val n = readChunk()
            if (n == -2) continue // EINTR
            if (n <= 0) break
            var i = 0
            while (i < n) {
                val b = pipeBuf[i++]
                if (b == '\n'.code.toByte()) {
                    if (!overflowing && lineLen > 0) {
                        if (!onLine(lineBuf, lineLen)) return
                    }
                    lineLen = 0
                    overflowing = false
                } else if (!overflowing) {
                    if (lineLen < lineBuf.size) {
                        lineBuf[lineLen++] = b
                    } else {
                        overflowing = true
                    }
                }
            }
        }
        if (!overflowing && lineLen > 0) {
            onLine(lineBuf, lineLen)
        }
    }

    private fun preadFile(raf: RandomAccessFile, buf: ByteArray): Int {
        return try {
            Os.pread(raf.fd, buf, 0, buf.size, 0L)
        } catch (_: Throwable) {
            -1
        }
    }

    private fun readCpuUsage(): Int {
        if (cpuOpenFailed) return -1
        val raf = cpuRaf ?: runCatching {
            RandomAccessFile("/proc/stat", "r").also { cpuRaf = it }
        }.getOrElse {
            cpuOpenFailed = true
            return -1
        }

        val len = preadFile(raf, cpuBuf)
        if (len <= 4) {
            runCatching { raf.close() }
            cpuRaf = null
            return -1
        }

        var i = 0
        while (i < len && cpuBuf[i] != ' '.code.toByte()) i++

        var col = 0
        var idleAll = 0L
        var total = 0L
        while (i < len && cpuBuf[i] != '\n'.code.toByte()) {
            while (i < len && cpuBuf[i] == ' '.code.toByte()) i++
            if (i >= len || cpuBuf[i] == '\n'.code.toByte()) break
            var num = 0L
            while (i < len) {
                val b = cpuBuf[i].toInt()
                if (b in '0'.code..'9'.code) {
                    num = num * 10L + (b - '0'.code)
                    i++
                } else break
            }
            total += num
            if (col == 3 || col == 4) idleAll += num
            col++
            if (col >= 8) break
        }
        if (col < 4) return -1

        val prevT = prevCpuTotal
        val prevI = prevCpuIdle
        prevCpuTotal = total
        prevCpuIdle = idleAll

        if (prevT == 0L || total <= prevT) return -1
        val totalDelta = total - prevT
        val idleDelta = (idleAll - prevI).coerceAtLeast(0L)
        return (((totalDelta - idleDelta) * 100.0) / totalDelta).roundToInt().coerceIn(0, 100)
    }

    private fun readGpuUsage(): Int {
        when (gpuMode) {
            1 -> return readGpuPct()
            2 -> return readGpuBusy()
            -1 -> return -1
        }
        runCatching { RandomAccessFile("/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage", "r") }.getOrNull()?.let { r ->
            gpuRaf = r
            val v = readGpuPct()
            if (v >= 0) {
                gpuMode = 1
                return v
            }
            runCatching { r.close() }
            gpuRaf = null
        }
        runCatching { RandomAccessFile("/sys/class/kgsl/kgsl-3d0/gpubusy", "r") }.getOrNull()?.let { r ->
            gpuRaf = r
            val v = readGpuBusy()
            if (v >= 0) {
                gpuMode = 2
                return v
            }
            runCatching { r.close() }
            gpuRaf = null
        }
        gpuMode = -1
        return -1
    }

    private fun readGpuPct(): Int {
        val raf = gpuRaf ?: return -1
        val len = preadFile(raf, smallBuf)
        if (len <= 0) return -1
        var i = 0
        while (i < len && smallBuf[i] !in '0'.code.toByte()..'9'.code.toByte()) i++
        if (i >= len) return -1
        var num = 0
        while (i < len) {
            val b = smallBuf[i].toInt()
            if (b in '0'.code..'9'.code) {
                num = num * 10 + (b - '0'.code)
                i++
            } else break
        }
        return num.coerceIn(0, 100)
    }

    private fun readGpuBusy(): Int {
        val raf = gpuRaf ?: return -1
        val len = preadFile(raf, smallBuf)
        if (len <= 0) return -1
        var i = 0
        while (i < len && smallBuf[i] <= ' '.code.toByte()) i++
        var busy = 0L
        var hasBusy = false
        while (i < len && smallBuf[i] in '0'.code.toByte()..'9'.code.toByte()) {
            busy = busy * 10L + (smallBuf[i] - '0'.code)
            hasBusy = true
            i++
        }
        while (i < len && smallBuf[i] <= ' '.code.toByte()) i++
        var total = 0L
        var hasTotal = false
        while (i < len && smallBuf[i] in '0'.code.toByte()..'9'.code.toByte()) {
            total = total * 10L + (smallBuf[i] - '0'.code)
            hasTotal = true
            i++
        }
        return if (!hasBusy || !hasTotal || total <= 0L) -1
        else ((busy * 100.0) / total).roundToInt().coerceIn(0, 100)
    }

    private fun readThermalSensor(sensorName: String): Int {
        if (cachedSensorName != sensorName) {
            cachedSensorName = sensorName
            cachedSensorNeedleBytes = "mName=$sensorName".toByteArray(Charsets.US_ASCII)
            runCatching { sensorRaf?.close() }
            sensorRaf = null
            cachedSensorFile = null
            sensorLookupDone = false
        }
        if (!sensorLookupDone) {
            val found = findThermalZoneFile(sensorName)
            cachedSensorFile = found
            if (found != null) {
                sensorRaf = runCatching { RandomAccessFile(found, "r") }.getOrNull()
            }
            sensorLookupDone = true
        }

        sensorRaf?.let { raf ->
            val len = preadFile(raf, smallBuf)
            if (len > 0) {
                val t = parseTempIntC(smallBuf, len)
                if (t != Int.MIN_VALUE) return t
            }
        }

        var foundTemp = Int.MIN_VALUE
        val needle = cachedSensorNeedleBytes
        dumpServiceLineBytes("thermalservice") { buf, len ->
            val pos = indexOfAscii(buf, 0, len, needle)
            if (pos >= 0) {
                val endPos = pos + needle.size
                if (endPos == len ||
                    buf[endPos] == ','.code.toByte() ||
                    buf[endPos] == '}'.code.toByte() ||
                    buf[endPos] <= ' '.code.toByte()
                ) {
                    val line = String(buf, 0, len, Charsets.UTF_8)
                    REGEX_THERMAL_VALUE.find(line)?.groupValues?.get(1)?.toFloatOrNull()?.let {
                        val c = if (kotlin.math.abs(it) >= 1000f) it / 1000f else it
                        foundTemp = c.roundToInt()
                        return@dumpServiceLineBytes false
                    }
                }
            }
            true
        }
        return if (foundTemp != Int.MIN_VALUE) foundTemp else -1
    }

    // Целочисленный Long-парсер температур (поддерживает знак, доли и миллиградусы >= 1000)
    private fun parseTempIntC(buf: ByteArray, len: Int): Int {
        var i = 0
        while (i < len && buf[i] <= ' '.code.toByte()) i++
        if (i >= len) return Int.MIN_VALUE
        var negative = false
        if (buf[i] == '-'.code.toByte()) {
            negative = true
            i++
        }
        var intPart = 0L
        var fracPart = 0L
        var fracScale = 1L
        var inFrac = false
        var hasDigit = false
        while (i < len) {
            val c = buf[i].toInt()
            if (c in '0'.code..'9'.code) {
                hasDigit = true
                val digit = c - '0'.code
                if (!inFrac) {
                    if (intPart < 10_000_000L) intPart = intPart * 10L + digit
                } else if (fracScale < 1000L) {
                    fracPart = fracPart * 10L + digit
                    fracScale *= 10L
                }
                i++
            } else if (c == '.'.code && !inFrac) {
                inFrac = true
                i++
            } else break
        }
        if (!hasDigit) return Int.MIN_VALUE
        val rounded = if (intPart >= 1000L) {
            ((intPart + 500L) / 1000L).toInt()
        } else {
            val bump = if (fracScale > 1L && fracPart * 2L >= fracScale) 1 else 0
            (intPart + bump).toInt()
        }
        return if (negative) -rounded else rounded
    }

    private fun findThermalZoneFile(targetName: String): File? {
        return runCatching {
            val dir = File("/sys/class/thermal")
            dir.listFiles()?.firstOrNull { zone ->
                if (!zone.name.startsWith("thermal_zone")) return@firstOrNull false
                val typeFile = File(zone, "type")
                typeFile.canRead() && typeFile.readText().trim() == targetName
            }?.let { zone ->
                File(zone, "temp").takeIf { it.canRead() }
            }
        }.getOrNull()
    }

    private fun isIgnoredLayer(layer: String): Boolean =
        layer.isEmpty() ||
                layer.contains("com.perfx.monitor") ||
                layer.contains("StatusBar") ||
                layer.contains("NavigationBar") ||
                layer.contains("ScreenDecorOverlay")

    private fun readFps(fgPackage: String): Int {
        if (!timeStatsEnabled) {
            setFpsEnabled(true)
            return -1
        }

        var curLayer = ""
        var curPkg = ""
        var curFrames = 0
        var curFps = -1f
        var curIgnored = true

        var bestMatchScore = -1
        var bestMatchFrames = 0
        var bestMatchFps = -1f

        fun flushLayer() {
            if (curIgnored || curLayer.isEmpty() || curFrames <= 0 || curFps < 0f) return
            val matchesFg = fgPackage.isNotEmpty() &&
                    (curPkg == fgPackage || curLayer.contains(fgPackage))
            val isSurfaceView = curLayer.startsWith("SurfaceView")
            val score = when {
                matchesFg && isSurfaceView -> 4
                matchesFg -> 3
                isSurfaceView -> 2
                else -> 1
            }
            if (score > bestMatchScore || (score == bestMatchScore && curFrames > bestMatchFrames)) {
                bestMatchScore = score
                bestMatchFrames = curFrames
                bestMatchFps = curFps
            }
        }

        dumpServiceLineBytes("SurfaceFlinger", "--timestats", "-dump", "-clear") { buf, len ->
            var idx = 0
            while (idx < len && buf[idx] <= ' '.code.toByte()) idx++
            var end = len
            while (end > idx && buf[end - 1] <= ' '.code.toByte()) end--
            if (idx >= end) return@dumpServiceLineBytes true

            val first = buf[idx]
            when {
                first == 'l'.code.toByte() && startsWithAscii(buf, idx, end, BYTES_LAYER) -> {
                    flushLayer()
                    var valStart = idx + BYTES_LAYER.size
                    while (valStart < end && buf[valStart] <= ' '.code.toByte()) valStart++
                    curLayer = if (valStart < end) String(buf, valStart, end - valStart, Charsets.UTF_8) else ""
                    curPkg = ""
                    curFrames = 0
                    curFps = -1f
                    curIgnored = isIgnoredLayer(curLayer)
                }
                curIgnored -> Unit
                first == 'p'.code.toByte() && startsWithAscii(buf, idx, end, BYTES_PKG) -> {
                    var valStart = idx + BYTES_PKG.size
                    while (valStart < end && buf[valStart] <= ' '.code.toByte()) valStart++
                    curPkg = if (valStart < end) String(buf, valStart, end - valStart, Charsets.UTF_8) else ""
                }
                first == 't'.code.toByte() && startsWithAscii(buf, idx, end, BYTES_FRAMES) -> {
                    curFrames = parseIntAscii(buf, idx + BYTES_FRAMES.size, end)
                }
                first == 'a'.code.toByte() && startsWithAscii(buf, idx, end, BYTES_FPS) -> {
                    curFps = parseFloatAscii(buf, idx + BYTES_FPS.size, end)
                }
            }
            true
        }
        flushLayer()

        return if (bestMatchFps >= 0f) bestMatchFps.roundToInt() else 0
    }

    private fun startsWithAscii(buf: ByteArray, start: Int, end: Int, prefix: ByteArray): Boolean {
        if (end - start < prefix.size) return false
        for (i in prefix.indices) {
            if (buf[start + i] != prefix[i]) return false
        }
        return true
    }

    private fun indexOfAscii(buf: ByteArray, start: Int, end: Int, needle: ByteArray): Int {
        val nLen = needle.size
        if (nLen == 0 || end - start < nLen) return -1
        val limit = end - nLen
        val first = needle[0]
        var i = start
        while (i <= limit) {
            if (buf[i] == first) {
                var j = 1
                while (j < nLen && buf[i + j] == needle[j]) j++
                if (j == nLen) return i
            }
            i++
        }
        return -1
    }

    private fun parseIntAscii(buf: ByteArray, start: Int, end: Int): Int {
        var i = start
        while (i < end && buf[i] <= ' '.code.toByte()) i++
        var res = 0
        while (i < end) {
            val c = buf[i].toInt()
            if (c in '0'.code..'9'.code) {
                res = res * 10 + (c - '0'.code)
                i++
            } else break
        }
        return res
    }

    private fun parseFloatAscii(buf: ByteArray, start: Int, end: Int): Float {
        var i = start
        while (i < end && buf[i] <= ' '.code.toByte()) i++
        if (i >= end) return -1f
        var intPart = 0f
        var fracPart = 0f
        var div = 1f
        var inFrac = false
        var hasDigit = false
        while (i < end) {
            val c = buf[i].toInt()
            if (c in '0'.code..'9'.code) {
                hasDigit = true
                val d = (c - '0'.code).toFloat()
                if (!inFrac) intPart = intPart * 10f + d
                else {
                    div *= 10f
                    fracPart += d / div
                }
                i++
            } else if (c == '.'.code && !inFrac) {
                inFrac = true
                i++
            } else break
        }
        return if (hasDigit) intPart + fracPart else -1f
    }
}