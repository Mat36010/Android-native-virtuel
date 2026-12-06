package com.vibe.container

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * Buffer mémoire des événements de démarrage, alimenté dès
 * `Application.attachBaseContext` (avant toute UI) et par les étapes
 * critiques de `MainActivity`.
 *
 * - `snapshot()` : consultation instantanée par l'écran de diagnostic
 *   (aucune latence, aucun accès disque).
 * - Persistance fichier `<filesDir>/logs/boot.log` (taille plafonnée) pour
 *   rester consultable dans la Console après la fermeture de l'écran
 *   d'erreur et après un redémarrage de l'application.
 */
object BootLog {
    private const val MAX_MEMORY_LINES = 500
    private const val MAX_FILE_BYTES = 256 * 1024

    private val lock = Any()
    private val lines = ArrayDeque<String>()
    private var bootFile: File? = null
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    fun init(context: Context) {
        synchronized(lock) {
            if (bootFile == null) {
                bootFile = File(File(context.filesDir, "logs"), "boot.log")
            }
        }
    }

    fun record(message: String) {
        val line = "${timeFormat.format(Date())} [boot] $message"
        synchronized(lock) {
            lines.addLast(line)
            while (lines.size > MAX_MEMORY_LINES) {
                lines.removeFirst()
            }
        }
        appendToFile(line)
    }

    fun snapshot(): List<String> = synchronized(lock) { lines.toList() }

    fun readPersisted(maxLines: Int = 200): List<String> {
        val file = bootFile ?: return emptyList()
        return runCatching {
            if (!file.exists()) {
                emptyList()
            } else {
                file.readText().lines().filter { it.isNotBlank() }.takeLast(maxLines)
            }
        }.getOrDefault(emptyList())
    }

    private fun appendToFile(line: String) {
        val file = bootFile ?: return
        runCatching {
            if (file.length() > MAX_FILE_BYTES) {
                file.writeText("")
            }
            file.appendText(line + "\n")
        }
    }
}

/**
 * Interception des plantages, y compris ceux du lancement : la stack trace
 * est journalisée en mémoire (BootLog) et persistée dans
 * `<filesDir>/logs/last-crash.txt` avant de déléguer au gestionnaire par
 * défaut d'Android. Au lancement suivant, MainActivity détecte le rapport
 * en attente et ouvre immédiatement la vue de diagnostic.
 */
object CrashRecorder {
    private const val CRASH_FILE_NAME = "last-crash.txt"

    @Volatile
    private var crashFile: File? = null

    fun install(context: Context) {
        if (crashFile != null) {
            return
        }
        crashFile = File(File(context.filesDir, "logs"), CRASH_FILE_NAME)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                crashFile?.writeText(
                    buildString {
                        appendLine("Crash VortexDroid — $stamp")
                        appendLine("Thread: ${thread.name}")
                        appendLine()
                        appendLine(android.util.Log.getStackTraceString(throwable))
                    },
                )
                BootLog.record(
                    "CRASH: ${throwable.javaClass.name}: ${throwable.message ?: "sans message"}",
                )
                throwable.stackTrace.take(6).forEach { frame ->
                    BootLog.record("  at ${frame.className}.${frame.methodName}(${frame.fileName}:${frame.lineNumber})")
                }
                BootLog.record("rapport persisté dans $CRASH_FILE_NAME")
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    fun pendingReport(context: Context): String? {
        val file = File(File(context.filesDir, "logs"), CRASH_FILE_NAME)
        return if (file.exists()) {
            runCatching { file.readText() }.getOrNull()
        } else {
            null
        }
    }

    fun clear(context: Context) {
        runCatching { File(File(context.filesDir, "logs"), CRASH_FILE_NAME).delete() }
    }
}
