package com.vortex.inspector.logs

enum class LogLevel(val label: String) {
    VERBOSE("V"),
    DEBUG("D"),
    INFO("I"),
    WARN("W"),
    ERROR("E"),
    FATAL("F");

    companion object {
        fun fromChar(c: Char): LogLevel? = when (c) {
            'V' -> VERBOSE
            'D' -> DEBUG
            'I' -> INFO
            'W' -> WARN
            'E' -> ERROR
            'F' -> FATAL
            else -> null
        }
    }
}

data class LogEntry(
    val timestamp: String,
    val pid: Int,
    val tid: Int,
    val level: LogLevel,
    val tag: String,
    val message: String,
    val continuation: Boolean = false
)

object LogParser {

    private val lineRegex = Regex(
        "^(\\d{2}-\\d{2})\\s+(\\d{2}:\\d{2}:\\d{2}\\.\\d{3})\\s+(\\d+)\\s+(\\d+)\\s+([VDIWEF])\\s+(.+?)\\s*:\\s(.*)$"
    )

    fun parse(raw: String, previous: LogEntry?): LogEntry? {
        val cleaned = raw.trimEnd('\r')
        val match = lineRegex.find(cleaned)
        return if (match != null) {
            val groups = match.groupValues
            val level = LogLevel.fromChar(groups[5][0]) ?: LogLevel.INFO
            LogEntry(
                timestamp = "${groups[1]} ${groups[2]}",
                pid = groups[3].toIntOrNull() ?: 0,
                tid = groups[4].toIntOrNull() ?: 0,
                level = level,
                tag = groups[6],
                message = groups[7]
            )
        } else if (previous != null && cleaned.isNotBlank()) {
            previous.copy(
                message = previous.message + "\n" + cleaned.trim(),
                continuation = true
            )
        } else {
            null
        }
    }

    fun matchesFilters(
        entry: LogEntry,
        levels: Set<LogLevel>,
        keyword: String,
        targetPackage: String?,
        pids: Set<Int>
    ): Boolean {
        if (levels.isNotEmpty() && entry.level !in levels) return false
        val keywordIsPid = keyword.isNotBlank() && entry.pid.toString() == keyword.trim()
        if (keyword.isNotBlank() && !keywordIsPid &&
            !entry.message.contains(keyword, ignoreCase = true) &&
            !entry.tag.contains(keyword, ignoreCase = true)
        ) {
            return false
        }
        if (!targetPackage.isNullOrBlank() && !keywordIsPid) {
            val mentionsPackage = entry.message.contains(targetPackage) || entry.tag.contains(targetPackage)
            if (entry.pid !in pids && !mentionsPackage) return false
        }
        return true
    }
}
