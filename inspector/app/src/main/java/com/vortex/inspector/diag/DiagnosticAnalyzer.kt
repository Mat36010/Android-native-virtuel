package com.vortex.inspector.diag

import com.vortex.inspector.logs.LogEntry
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class Severity(val label: String) {
    CRITICAL("Alerte Critique"),
    WARNING("Avertissement"),
    INFO("Information")
}

data class DiagnosticFinding(
    val id: String,
    val severity: Severity,
    val title: String,
    val description: String,
    val recommendation: String,
    val evidence: List<String>
)

data class DiagnosticReport(
    val targetPackage: String,
    val analyzedLines: Int,
    val generatedAt: Long,
    val findings: List<DiagnosticFinding>
) {
    val anomalyCount: Int get() = findings.size

    fun toText(): String {
        val now = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(generatedAt))
        return buildString {
            append("# Vortex Inspector — rapport de diagnostic\n")
            append("# Date : ").append(now).append('\n')
            append("# Package cible : ").append(targetPackage.ifBlank { "(tous)" }).append('\n')
            append("# Lignes analysées : ").append(analyzedLines).append('\n')
            append("# Anomalies détectées : ").append(anomalyCount).append("\n\n")
            if (findings.isEmpty()) {
                append("Aucune anomalie détectée dans les logs capturés.\n")
            }
            findings.forEachIndexed { index, finding ->
                append("## ").append(index + 1).append(". ")
                    .append(finding.severity.label).append(" — ").append(finding.title).append('\n')
                append(finding.description).append("\n\n")
                if (finding.evidence.isNotEmpty()) {
                    append("Preuves :\n")
                    finding.evidence.forEach { line -> append("  ").append(line).append('\n') }
                    append('\n')
                }
                append("Correctif recommandé :\n  ").append(finding.recommendation).append("\n\n")
            }
        }
    }
}

object DiagnosticAnalyzer {

    private val killRegex = Regex(
        pattern = """Killing\s+(\d+):([\w.]+)""",
        options = setOf(RegexOption.IGNORE_CASE)
    )
    private val adjRegex = Regex("""adj\s+(\d+)""", RegexOption.IGNORE_CASE)
    private val lowMemoryKeywords = listOf("lowmemorykiller", "am_kill", "oom_kill", "lmkd")
    private val touchKeywords = listOf(
        "untrusted touch",
        "untrusted touch event",
        "inputdispatcher",
        "touch occlusion",
        "occlusion detected"
    )
    private val crashKeywords = listOf(
        "fatal exception",
        "fatal signal",
        "force finishing activity",
        "beginning of crash",
        "androidruntime"
    )
    private val anrKeywords = listOf("anr in", "not responding")
    private val nativeCrashKeywords = listOf("sigsegv", "sigabrt", "sigbus", "backtrace:")
    private val binderKeywords = listOf(
        "binder transaction failure",
        "transactiontoolargeexception",
        "deadobjectexception",
        "binderproxy"
    )

    fun analyze(
        entries: List<LogEntry>,
        targetPackage: String,
        onStep: (Float, String) -> Unit = { _, _ -> }
    ): DiagnosticReport {
        val steps = listOf(
            "Analyse des transitions Binder & Zygote..." to ::detectBinderFailures,
            "Recherche de crashs natifs et Java..." to ::detectCrashes,
            "Contrôle de l'ActivityManager (OOM / kill)..." to ::detectProcessKills,
            "Inspection de l'InputDispatcher (touch)..." to ::detectUntrustedTouch
        )
        val findings = mutableListOf<DiagnosticFinding>()
        steps.forEachIndexed { index, (label, detector) ->
            onStep((index.toFloat() / steps.size), label)
            detector(entries, targetPackage)?.let { findings += it }
        }
        onStep(1f, "Diagnostic terminé")
        return DiagnosticReport(
            targetPackage = targetPackage,
            analyzedLines = entries.size,
            generatedAt = System.currentTimeMillis(),
            findings = findings
        )
    }

    private fun raw(entry: LogEntry): String =
        "${entry.timestamp} ${entry.pid}/${entry.tid} ${entry.level.label} ${entry.tag}: ${entry.message}"

    private fun entriesMatching(
        entries: List<LogEntry>,
        keywords: List<String>,
        regexes: List<Regex> = emptyList()
    ): List<LogEntry> = entries.filter { entry ->
        val haystack = "${entry.tag} ${entry.message}".lowercase()
        keywords.any { haystack.contains(it) } || regexes.any { it.containsMatchIn(entry.message) }
    }

    private fun detectProcessKills(
        entries: List<LogEntry>,
        targetPackage: String
    ): DiagnosticFinding? {
        val matches = entriesMatching(entries, lowMemoryKeywords, listOf(killRegex))
        if (matches.isEmpty()) return null
        val killed = matches.firstNotNullOfOrNull { entry ->
            killRegex.find(entry.message)?.let { match ->
                val pid = match.groupValues[1]
                val pkg = match.groupValues[2]
                val adj = adjRegex.find(entry.message)?.groupValues?.get(1)
                Triple(pid, pkg, adj)
            }
        }
        val pkg = killed?.second ?: targetPackage
        val adjText = killed?.third?.let { " (adj $it)" } ?: ""
        val description = buildString {
            append("Un processus")
            if (pkg.isNotBlank()) append(" ").append(pkg)
            killed?.first?.let { append(" (PID ").append(it).append(")") }
            append(" a été terminé par l'ActivityManager / lmkd")
            append(adjText).append(
                ". Un passage en arrière-plan immédiat après l'initialisation (adj élevé) " +
                    "provoque une terminaison forcée avant que l'application n'affiche sa surface."
            )
        }
        return DiagnosticFinding(
            id = "process_kill",
            severity = Severity.CRITICAL,
            title = "Kill Process$adjText après démarrage",
            description = description,
            recommendation = buildString {
                append("Démarrer la capture avant de lancer la cible, lancer l'instance en avant-plan ")
                append("(foreground service / activité visible), exclure le package de l'optimisation ")
                append("de batterie et vérifier la mémoire disponible (lmkd) avant de relancer.")
            },
            evidence = matches.take(MAX_EVIDENCE).map(::raw)
        )
    }

    private fun detectUntrustedTouch(
        entries: List<LogEntry>,
        targetPackage: String
    ): DiagnosticFinding? {
        val matches = entriesMatching(entries, touchKeywords)
        if (matches.isEmpty()) return null
        val pkg = targetPackage.ifBlank { "l'application cible" }
        return DiagnosticFinding(
            id = "untrusted_touch",
            severity = Severity.WARNING,
            title = "Untrusted touch & occlusion de fenêtre",
            description = buildString {
                append("Une fenêtre superposée ou un SplashScreen résiduel intercepte les événements ")
                append("tactiles (untrusted touch) au-dessus de ").append(pkg)
                append(", ce qui bloque le focus de MainActivity et peut déclencher un retour au launcher.")
            },
            recommendation = buildString {
                append("Fermer les overlays résiduels (SplashScreen non terminé, bulles système), ")
                append("appeler splashScreen.setKeepOnScreenCondition { false } après l'init, vérifier ")
                append("les flags FLAG_NOT_TOUCHABLE / HIDING_NON_TOUCHABLE_WINDOWS des fenêtres ")
                append("au-dessus de la cible et relancer l'instance sans overlay applicatif.")
            },
            evidence = matches.take(MAX_EVIDENCE).map(::raw)
        )
    }

    private fun detectCrashes(
        entries: List<LogEntry>,
        targetPackage: String
    ): DiagnosticFinding? {
        val javaMatches = entriesMatching(entries, crashKeywords + anrKeywords)
        val nativeMatches = entriesMatching(entries, nativeCrashKeywords)
        val matches = (javaMatches + nativeMatches).distinctBy { raw(it) }
        if (matches.isEmpty()) return null
        val hasAnr = javaMatches.any { entry ->
            val haystack = "${entry.tag} ${entry.message}".lowercase()
            anrKeywords.any { haystack.contains(it) }
        }
        val hasNative = nativeMatches.isNotEmpty()
        val (title, description, recommendation) = when {
            hasAnr -> Triple(
                "ANR — application non responsive",
                "Le thread principal de ${targetPackage.ifBlank { "l'application cible" }} n'a pas " +
                    "répondu à temps (ANR). L'ActivityManager a proposé la fermeture de l'application.",
                "Identifier le blocage du main thread dans la stack trace (blocage JNI, binder, " +
                    "verrou), déporter le travail lourd hors du thread principal et relancer la capture."
            )
            hasNative -> Triple(
                "Crash natif (signal fatal)",
                "Un signal fatal (SIGSEGV/SIGABRT) s'est produit dans le code natif de " +
                    "${targetPackage.ifBlank { "l'application cible" }}. La backtrace dans le buffer " +
                    "crash identifie la bibliothèque fautive.",
                "Relire la backtrace du buffer crash, vérifier l'ABI de la bibliothèque native " +
                    "chargée et l'initialisation JNI (attach de thread, pointeurs) avant de relancer."
            )
            else -> Triple(
                "Crash applicatif (exception fatale)",
                "Une exception non rattrapée a interrompu " +
                    "${targetPackage.ifBlank { "l'application cible" }}. La stack trace AndroidRuntime " +
                    "dans le buffer crash indique la cause racine.",
                "Lire la stack trace complète (première ligne 'Caused by'), corriger l'initialisation " +
                    "en cause et relancer la capture pour confirmer."
            )
        }
        return DiagnosticFinding(
            id = "crash",
            severity = Severity.CRITICAL,
            title = title,
            description = description,
            recommendation = recommendation,
            evidence = matches.take(MAX_EVIDENCE).map(::raw)
        )
    }

    private fun detectBinderFailures(
        entries: List<LogEntry>,
        targetPackage: String
    ): DiagnosticFinding? {
        val matches = entriesMatching(entries, binderKeywords)
        if (matches.isEmpty()) return null
        return DiagnosticFinding(
            id = "binder_failure",
            severity = Severity.WARNING,
            title = "Échecs de transactions Binder",
            description = buildString {
                append("Des transactions Binder ont échoué pour ")
                append(targetPackage.ifBlank { "l'application cible" })
                append(" (TransactionTooLarge / DeadObject) : un service distant est mort ou une ")
                append("charge utile dépasse la limite du kernel (1 Mo). Les IPC suivants peuvent ")
                append("échouer en cascade.")
            },
            recommendation = buildString {
                append("Réduire la taille des transactions (parcel), rebinde les services distants ")
                append("après DeadObjectException et vérifier que le service utilisateur Shizuku/Shevery ")
                append("est toujours connecté pendant la capture.")
            },
            evidence = matches.take(MAX_EVIDENCE).map(::raw)
        )
    }

    private const val MAX_EVIDENCE = 8
}
