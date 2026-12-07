package com.vortex.inspector.logs

import android.os.ParcelFileDescriptor
import android.util.Log
import com.vortex.inspector.shizuku.ShizukuManager
import com.vortex.inspector.shizuku.ShizukuState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.BufferedReader
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

data class LogUiState(
    val shizukuState: ShizukuState = ShizukuState.SERVER_STOPPED,
    val permissionGranted: Boolean = false,
    val provider: String = "Shizuku",
    val providerPackage: String? = null,
    val targetPackage: String = "",
    val targetPids: Set<Int> = emptySet(),
    val capturing: Boolean = false,
    val paused: Boolean = false,
    val filtered: List<LogEntry> = emptyList(),
    val levels: Set<LogLevel> = emptySet(),
    val keyword: String = "",
    val autoScroll: Boolean = true,
    val lineCount: Int = 0,
    val statusMessage: String = ""
)

class LogRepository(
    private val shizuku: ShizukuManager,
    private val scope: CoroutineScope
) {

    private val _state = MutableStateFlow(LogUiState())
    val state: StateFlow<LogUiState> = _state.asStateFlow()

    private val buffer = ArrayDeque<LogEntry>()
    private val bufferLock = Any()
    private var lastEntry: LogEntry? = null

    private var readerJob: Job? = null
    private var pidJob: Job? = null
    private var publisherJob: Job? = null
    private var streamFd: ParcelFileDescriptor? = null

    @Volatile
    private var dirty = false

    @Volatile
    private var wasCapturing = false

    @Volatile
    private var captureGeneration = 0

    private var bufferBase = 0L
    private var publishedSeq = 0L
    private var filterEpoch = 0
    private var publishedEpoch = -1
    private val filteredBuffer = ArrayDeque<LogEntry>()
    private val filteredLock = Any()

    init {
        publisherJob = scope.launch(Dispatchers.Default) {
            while (isActive) {
                delay(PUBLISH_INTERVAL_MS)
                if (dirty) {
                    dirty = false
                    publish()
                }
            }
        }
    }

    fun setTarget(pkg: String) {
        val restarting = _state.value.capturing
        if (restarting) stopStreams()
        filterEpoch++
        _state.value = _state.value.copy(targetPackage = pkg.trim(), targetPids = emptySet())
        if (restarting) startCapture()
    }

    fun setLevels(levels: Set<LogLevel>) {
        filterEpoch++
        _state.value = _state.value.copy(levels = levels)
        dirty = true
    }

    fun toggleLevel(level: LogLevel) {
        val current = _state.value.levels.toMutableSet()
        if (!current.remove(level)) current.add(level)
        setLevels(current)
    }

    fun setKeyword(keyword: String) {
        filterEpoch++
        _state.value = _state.value.copy(keyword = keyword)
        dirty = true
    }

    fun setAutoScroll(enabled: Boolean) {
        _state.value = _state.value.copy(autoScroll = enabled)
    }

    fun togglePause() {
        val s = _state.value
        if (s.paused) {
            filterEpoch++
            _state.value = s.copy(paused = false)
            dirty = true
        } else {
            _state.value = s.copy(paused = true)
        }
    }

    fun clearBuffer() {
        synchronized(bufferLock) {
            buffer.clear()
            lastEntry = null
            bufferBase = 0L
            publishedSeq = 0L
        }
        synchronized(filteredLock) {
            filteredBuffer.clear()
            publishedEpoch = -1
        }
        _state.value = _state.value.copy(filtered = emptyList(), lineCount = 0)
    }

    fun snapshotEntries(): List<LogEntry> = synchronized(bufferLock) { buffer.toList() }

    fun startCapture() {
        val s = _state.value
        if (!shizuku.ensureConnected()) {
            _state.value = s.copy(
                shizukuState = shizuku.refreshState(),
                provider = shizuku.providerLabel(),
                providerPackage = shizuku.providerPackage(),
                statusMessage = "${shizuku.providerLabel()} non connecte : demarre le service et autorise l'acces avant de capturer."
            )
            return
        }
        if (s.targetPackage.isBlank()) {
            _state.value = s.copy(
                statusMessage = "Saisis d'abord le package cible (ex: com.vortex.droid)."
            )
            return
        }
        val generation = ++captureGeneration
        stopStreams()
        _state.value = _state.value.copy(
            capturing = true,
            paused = false,
            statusMessage = ""
        )
        scope.launch(Dispatchers.IO) {
            val installed = shizuku.exec(
                arrayOf("pm", "path", s.targetPackage),
                PACKAGE_CHECK_TIMEOUT_MS
            ).getOrNull().orEmpty().trim()
            if (generation != captureGeneration) return@launch
            if (installed.isEmpty()) {
                _state.value = _state.value.copy(
                    capturing = false,
                    statusMessage = "Package ${s.targetPackage} introuvable sur cet appareil — " +
                        "vérifie le nom exact (Lister pour voir les apps tierces)."
                )
                return@launch
            }
            val fdResult = shizuku.stream(
                arrayOf("logcat", "-v", "threadtime", "-b", "main", "-b", "system", "-b", "crash")
            )
            if (generation != captureGeneration) {
                runCatching { fdResult.getOrNull()?.close() }
                return@launch
            }
            val fd = fdResult.getOrNull()
            if (fd == null) {
                _state.value = _state.value.copy(
                    capturing = false,
                    statusMessage = "Echec du flux logcat : " +
                        (fdResult.exceptionOrNull()?.message ?: "cause inconnue")
                )
                return@launch
            }
            streamFd = fd
            readerJob = scope.launch(Dispatchers.IO) {
                try {
                    ParcelFileDescriptor.AutoCloseInputStream(fd).bufferedReader().use { reader ->
                        var line = reader.readLine()
                        while (line != null) {
                            handleRawLine(line)
                            line = reader.readLine()
                        }
                    }
                    if (currentCoroutineContext().isActive) {
                        _state.value = _state.value.copy(
                            statusMessage = "Flux logcat termine (le service ${_state.value.provider} s'est arrete ?). Relance la capture."
                        )
                    }
                } catch (t: CancellationException) {
                    throw t
                } catch (t: Throwable) {
                    Log.w(TAG, "lecture interrompue", t)
                    _state.value = _state.value.copy(
                        statusMessage = "Lecture interrompue : ${t.message ?: t.javaClass.simpleName}"
                    )
                }
            }
            pidJob = scope.launch(Dispatchers.IO) {
                while (isActive) {
                    refreshPids()
                    delay(if (_state.value.targetPids.isEmpty()) PID_REFRESH_FAST_MS else PID_REFRESH_MS)
                }
            }
        }
    }

    fun stopCapture() {
        captureGeneration++
        wasCapturing = false
        stopStreams()
        _state.value = _state.value.copy(
            capturing = false,
            statusMessage = "Capture arretee."
        )
    }

    fun onShizukuState(newState: ShizukuState) {
        val granted = newState == ShizukuState.READY
        val provider = shizuku.providerLabel()
        val providerPackage = shizuku.providerPackage()
        when (newState) {
            ShizukuState.DEAD -> {
                if (_state.value.capturing) {
                    wasCapturing = true
                    captureGeneration++
                    stopStreams()
                }
                _state.value = _state.value.copy(
                    shizukuState = newState,
                    permissionGranted = false,
                    provider = provider,
                    providerPackage = providerPackage,
                    capturing = false,
                    statusMessage = "Service $provider interrompu — reconnexion automatique des qu'il redemarre..."
                )
            }
            ShizukuState.READY -> {
                _state.value = _state.value.copy(
                    shizukuState = newState,
                    permissionGranted = true,
                    provider = provider,
                    providerPackage = providerPackage,
                    statusMessage = ""
                )
                if (wasCapturing) {
                    wasCapturing = false
                    startCapture()
                }
            }
            else -> {
                _state.value = _state.value.copy(
                    shizukuState = newState,
                    permissionGranted = granted,
                    provider = provider,
                    providerPackage = providerPackage
                )
            }
        }
    }

    fun listThirdPartyPackages(): List<String> {
        val out = shizuku.exec(arrayOf("pm", "list", "packages", "-3"), PACKAGE_LIST_TIMEOUT_MS)
            .getOrNull()
            .orEmpty()
        return out.lineSequence()
            .mapNotNull { line ->
                val name = line.removePrefix("package:").trim()
                name.takeIf { it.isNotBlank() && it != line.trim() }
            }
            .sorted()
            .toList()
    }

    fun entriesText(indices: List<Int>): String {
        val s = _state.value
        val source = if (indices.isEmpty()) {
            s.filtered
        } else {
            indices.filter { it in s.filtered.indices }.map { s.filtered[it] }
        }
        return source.joinToString("\n") { entry ->
            "${entry.timestamp} ${entry.pid}/${entry.tid} ${entry.level.label} ${entry.tag}: ${entry.message}"
        }
    }

    fun exportText(indices: List<Int>): String {
        val s = _state.value
        val now = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val header = buildString {
            append("# Vortex Inspector — export de logs\n")
            append("# Date : ").append(now).append('\n')
            append("# Package cible : ").append(s.targetPackage.ifBlank { "(tous)" }).append('\n')
            append("# Evenements en memoire : ").append(s.lineCount).append('\n')
            append('\n')
        }
        return header + entriesText(indices) + "\n"
    }

    private fun handleRawLine(raw: String) {
        val parsed = LogParser.parse(raw, lastEntry) ?: return
        synchronized(bufferLock) {
            if (parsed.continuation && buffer.isNotEmpty()) {
                buffer.removeLast()
                filterEpoch++
            }
            buffer.addLast(parsed)
            while (buffer.size > MAX_LINES) {
                buffer.pollFirst()
                bufferBase++
            }
            lastEntry = parsed
        }
        dirty = true
    }

    private fun refreshPids() {
        val pkg = _state.value.targetPackage
        if (pkg.isBlank()) return
        val out = shizuku.exec(arrayOf("pidof", pkg), PID_EXEC_TIMEOUT_MS).getOrNull().orEmpty().trim()
        val pids = out.split(WHITESPACE)
            .filter { it.isNotEmpty() }
            .mapNotNull { it.toIntOrNull() }
            .toSet()
        if (pids != _state.value.targetPids) {
            _state.value = _state.value.copy(targetPids = pids)
            dirty = true
        }
    }

    private fun publish() {
        val total: Int
        val newEntries: List<LogEntry>
        synchronized(bufferLock) {
            total = buffer.size
            val from = (publishedSeq - bufferBase).toInt().coerceIn(0, buffer.size)
            newEntries = if (from >= buffer.size) {
                emptyList()
            } else {
                val result = ArrayList<LogEntry>(buffer.size - from)
                val iterator = buffer.iterator()
                var skipped = 0
                while (iterator.hasNext()) {
                    val entry = iterator.next()
                    if (skipped < from) {
                        skipped++
                    } else {
                        result.add(entry)
                    }
                }
                result
            }
        }
        val s = _state.value
        if (s.paused) {
            _state.value = s.copy(lineCount = total)
            return
        }
        val pkg = s.targetPackage.takeIf { it.isNotBlank() }
        val filteredSnapshot: List<LogEntry>
        synchronized(filteredLock) {
            if (publishedEpoch != filterEpoch) {
                val all = synchronized(bufferLock) { buffer.toList() }
                filteredBuffer.clear()
                filteredBuffer.addAll(filterEntries(all, s, pkg))
                publishedSeq = bufferBase + buffer.size
                publishedEpoch = filterEpoch
            } else if (newEntries.isNotEmpty()) {
                for (entry in filterEntries(newEntries, s, pkg)) {
                    filteredBuffer.addLast(entry)
                }
                publishedSeq += newEntries.size
                while (filteredBuffer.size > MAX_LINES) {
                    filteredBuffer.pollFirst()
                }
            }
            filteredSnapshot = filteredBuffer.toList()
        }
        _state.value = s.copy(filtered = filteredSnapshot, lineCount = total)
    }

    private fun filterEntries(
        entries: List<LogEntry>,
        s: LogUiState,
        pkg: String?
    ): List<LogEntry> {
        if (entries.size >= NATIVE_FILTER_THRESHOLD) {
            val marks = NativeCore.filterBatch(entries, s.levels, s.keyword, pkg, s.targetPids)
            if (marks != null) {
                val result = ArrayList<LogEntry>(marks.size)
                marks.forEachIndexed { index, keep ->
                    if (keep) result.add(entries[index])
                }
                return result
            }
        }
        return entries.filter { entry ->
            LogParser.matchesFilters(entry, s.levels, s.keyword, pkg, s.targetPids)
        }
    }

    private fun stopStreams() {
        pidJob?.cancel()
        pidJob = null
        readerJob?.cancel()
        readerJob = null
        try {
            streamFd?.close()
        } catch (_: Throwable) {
        }
        streamFd = null
    }

    private companion object {
        const val TAG = "LogRepository"
        const val MAX_LINES = 20000
        const val NATIVE_FILTER_THRESHOLD = 16
        const val PUBLISH_INTERVAL_MS = 120L
        const val PID_REFRESH_MS = 5000L
        const val PID_REFRESH_FAST_MS = 1000L
        const val PID_EXEC_TIMEOUT_MS = 8000L
        const val PACKAGE_CHECK_TIMEOUT_MS = 10000L
        const val PACKAGE_LIST_TIMEOUT_MS = 20000L
        val WHITESPACE = Regex("\\s+")
    }
}
