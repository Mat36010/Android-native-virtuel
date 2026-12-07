package com.vortex.inspector.logs

import android.util.Log

data class NativeFinding(
    val id: String,
    val severity: Int,
    val title: String,
    val description: String,
    val recommendation: String,
    val evidence: List<String>
)

object NativeCore {

    private const val TAG = "NativeCore"
    private const val FIELD = '\u001F'
    private const val EVIDENCE = '\u001E'

    val available: Boolean = runCatching {
        System.loadLibrary("inspector_core")
        true
    }.getOrElse {
        Log.i(TAG, "libinspector_core.so indisponible — repli Kotlin", it)
        false
    }

    fun filterBatch(
        entries: List<LogEntry>,
        levels: Set<LogLevel>,
        keyword: String,
        targetPackage: String?,
        pids: Set<Int>
    ): List<Boolean>? {
        if (!available || entries.isEmpty()) return null
        return runCatching {
            val mask = levels.fold(0) { acc, level -> acc or (1 shl level.ordinal) }
            val packed = entries.map(::encodeEntry).toTypedArray()
            val marks = nativeFilterBatch(
                packed,
                mask,
                keyword,
                targetPackage.orEmpty(),
                pids.toIntArray()
            )
            require(marks.size == entries.size)
            marks.map { it != 0.toByte() }
        }.getOrNull()
    }

    fun analyze(entries: List<LogEntry>, targetPackage: String): List<NativeFinding>? {
        if (!available) return null
        return runCatching {
            nativeAnalyzeBatch(entries.map(::encodeEntry).toTypedArray(), targetPackage)
                .map(::decodeFinding)
        }.getOrNull()
    }

    private fun encodeEntry(entry: LogEntry): String = listOf(
        entry.timestamp,
        entry.pid.toString(),
        entry.tid.toString(),
        entry.level.ordinal.toString(),
        entry.tag,
        entry.message
    ).joinToString(FIELD.toString())

    private fun decodeFinding(raw: String): NativeFinding {
        val parts = raw.split(FIELD)
        val evidence = if (parts.size > 5) parts[5].split(EVIDENCE) else emptyList()
        return NativeFinding(
            id = parts.getOrElse(0) { "" },
            severity = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 2) ?: 2,
            title = parts.getOrElse(2) { "" },
            description = parts.getOrElse(3) { "" },
            recommendation = parts.getOrElse(4) { "" },
            evidence = evidence.filter { it.isNotBlank() }
        )
    }

    private external fun nativeFilterBatch(
        entries: Array<String>,
        levelsMask: Int,
        keyword: String,
        targetPackage: String,
        pids: IntArray
    ): ByteArray

    private external fun nativeAnalyzeBatch(
        entries: Array<String>,
        targetPackage: String
    ): Array<String>
}
