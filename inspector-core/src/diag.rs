//! Diagnostic heuristique des logs capturés, miroir exact de
//! `DiagnosticAnalyzer` côté Kotlin (mêmes règles, mêmes textes, même ordre).
//!
//! Quatre détecteurs, appliqués dans l'ordre Kotlin
//! (Binder → Crash → Kill → Touch) :
//! 1. échecs de transactions Binder (TransactionTooLarge / DeadObject),
//! 2. crashs Java, ANR et natifs (SIGSEGV/SIGABRT/SIGBUS, backtrace),
//! 3. kills process par l'ActivityManager / lmkd (avec `adj` si présent),
//! 4. untrusted touch / occlusion de fenêtre (InputDispatcher).

use crate::parser::{level_label, Entry};

pub const SEVERITY_CRITICAL: u8 = 0;
pub const SEVERITY_WARNING: u8 = 1;
pub const SEVERITY_INFO: u8 = 2;

pub const SEVERITY_LABELS: [&str; 3] = [
    "Alerte Critique",
    "Avertissement",
    "Information",
];

/// Nombre maximal de lignes de preuve conservées par anomalie.
pub const MAX_EVIDENCE: usize = 8;

/// Une anomalie détectée (équivalent Kotlin `DiagnosticFinding`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Finding {
    pub id: &'static str,
    pub severity: u8,
    pub title: String,
    pub description: String,
    pub recommendation: String,
    pub evidence: Vec<String>,
}

impl Finding {
    pub fn severity_label(&self) -> &'static str {
        SEVERITY_LABELS
            .get(usize::from(self.severity))
            .copied()
            .unwrap_or(SEVERITY_LABELS[2])
    }
}

const LOW_MEMORY_KEYWORDS: [&str; 4] = ["lowmemorykiller", "am_kill", "oom_kill", "lmkd"];
const TOUCH_KEYWORDS: [&str; 5] = [
    "untrusted touch",
    "untrusted touch event",
    "inputdispatcher",
    "touch occlusion",
    "occlusion detected",
];
const CRASH_KEYWORDS: [&str; 5] = [
    "fatal exception",
    "fatal signal",
    "force finishing activity",
    "beginning of crash",
    "androidruntime",
];
const ANR_KEYWORDS: [&str; 2] = ["anr in", "not responding"];
const NATIVE_CRASH_KEYWORDS: [&str; 4] = ["sigsegv", "sigabrt", "sigbus", "backtrace:"];
const BINDER_KEYWORDS: [&str; 4] = [
    "binder transaction failure",
    "transactiontoolargeexception",
    "deadobjectexception",
    "binderproxy",
];

/// Analyse un lot d'entrées et renvoie les anomalies détectées, dans l'ordre
/// Kotlin (Binder → Crash → Kill → Touch).
pub fn analyze(entries: &[Entry], target_package: &str) -> Vec<Finding> {
    let mut findings = Vec::new();
    if let Some(f) = detect_binder_failures(entries, target_package) {
        findings.push(f);
    }
    if let Some(f) = detect_crashes(entries, target_package) {
        findings.push(f);
    }
    if let Some(f) = detect_process_kills(entries, target_package) {
        findings.push(f);
    }
    if let Some(f) = detect_untrusted_touch(entries, target_package) {
        findings.push(f);
    }
    findings
}

/// Rapport texte (équivalent `DiagnosticReport.toText()` sans la date,
/// générée côté Kotlin).
pub fn report_text(target_package: &str, analyzed_lines: usize, findings: &[Finding]) -> String {
    let mut out = String::new();
    out.push_str("# Vortex Inspector — rapport de diagnostic\n");
    out.push_str("# Package cible : ");
    out.push_str(if target_package.trim().is_empty() {
        "(tous)"
    } else {
        target_package
    });
    out.push('\n');
    out.push_str(&format!("# Lignes analysées : {analyzed_lines}\n"));
    out.push_str(&format!("# Anomalies détectées : {}\n\n", findings.len()));
    if findings.is_empty() {
        out.push_str("Aucune anomalie détectée dans les logs capturés.\n");
    }
    for (index, finding) in findings.iter().enumerate() {
        out.push_str(&format!(
            "## {}. {} — {}\n",
            index + 1,
            finding.severity_label(),
            finding.title
        ));
        out.push_str(&finding.description);
        out.push_str("\n\n");
        if !finding.evidence.is_empty() {
            out.push_str("Preuves :\n");
            for line in &finding.evidence {
                out.push_str("  ");
                out.push_str(line);
                out.push('\n');
            }
            out.push('\n');
        }
        out.push_str("Correctif recommandé :\n  ");
        out.push_str(&finding.recommendation);
        out.push_str("\n\n");
    }
    out
}

fn haystack(entry: &Entry) -> String {
    format!("{} {}", entry.tag, entry.message).to_lowercase()
}

fn entries_matching<'a>(entries: &'a [Entry], keywords: &[&str]) -> Vec<&'a Entry> {
    entries
        .iter()
        .filter(|entry| {
            let hay = haystack(entry);
            keywords.iter().any(|kw| hay.contains(kw))
        })
        .collect()
}

fn contains_ignore_case(haystack: &str, needle: &str) -> bool {
    haystack.to_lowercase().contains(needle)
}

/// Info extraite d'une ligne `Killing <pid>:<pkg> ... (adj <n>) ...`
/// (regex Kotlin `Killing\s+(\d+):([\w.]+)`, insensible à la casse).
struct KillInfo {
    pid: String,
    pkg: String,
    adj: Option<String>,
}

fn parse_kill(message: &str) -> Option<KillInfo> {
    let lower = message.to_lowercase();
    let start = lower.find("killing")?;
    let after = &lower[start + "killing".len()..];
    if !after.starts_with(|c: char| c.is_ascii_whitespace()) {
        return None;
    }
    let after = after.trim_start();
    let digits_end = after
        .find(|c: char| !c.is_ascii_digit())
        .unwrap_or(after.len());
    if digits_end == 0 {
        return None;
    }
    let pid = after[..digits_end].to_string();
    let rest = &after[digits_end..];
    let rest = rest.strip_prefix(':')?;
    let pkg_end = rest
        .find(|c: char| !(c.is_ascii_alphanumeric() || c == '_' || c == '.'))
        .unwrap_or(rest.len());
    if pkg_end == 0 {
        return None;
    }
    let pkg = rest[..pkg_end].to_string();
    Some(KillInfo {
        pid,
        pkg,
        adj: parse_adj(message),
    })
}

/// Premier `adj\s+(\d+)` du message (insensible à la casse), ou `None`.
fn parse_adj(message: &str) -> Option<String> {
    let lower = message.to_lowercase();
    let mut from = 0usize;
    while let Some(rel) = lower[from..].find("adj") {
        let idx = from + rel;
        let after = &lower[idx + 3..];
        if after.starts_with(|c: char| c.is_ascii_whitespace()) {
            let trimmed = after.trim_start();
            let end = trimmed
                .find(|c: char| !c.is_ascii_digit())
                .unwrap_or(trimmed.len());
            if end > 0 {
                return Some(trimmed[..end].to_string());
            }
        }
        from = idx + 3;
    }
    None
}

fn raw_line(entry: &Entry) -> String {
    format!(
        "{} {}/{} {} {}: {}",
        entry.timestamp,
        entry.pid,
        entry.tid,
        level_label(entry.level),
        entry.tag,
        entry.message
    )
}

fn detect_process_kills(entries: &[Entry], target_package: &str) -> Option<Finding> {
    let mut matches: Vec<&Entry> = entries_matching(entries, &LOW_MEMORY_KEYWORDS);
    for entry in entries {
        if contains_ignore_case(&entry.message, "killing")
            && parse_kill(&entry.message).is_some()
            && !matches.iter().any(|m| std::ptr::eq(*m, entry))
        {
            matches.push(entry);
        }
    }
    if matches.is_empty() {
        return None;
    }
    let killed = matches.iter().find_map(|e| parse_kill(&e.message));
    let pkg = killed
        .as_ref()
        .map(|k| k.pkg.clone())
        .filter(|p| !p.is_empty())
        .unwrap_or_else(|| target_package.to_string());
    let adj_text = killed
        .as_ref()
        .and_then(|k| k.adj.clone())
        .map(|adj| format!(" (adj {adj})"))
        .unwrap_or_default();
    let mut description = String::from("Un processus");
    if !pkg.is_empty() {
        description.push(' ');
        description.push_str(&pkg);
    }
    if let Some(k) = killed.as_ref() {
        description.push_str(&format!(" (PID {})", k.pid));
    }
    description.push_str(" a été terminé par l'ActivityManager / lmkd");
    description.push_str(&adj_text);
    description.push_str(
        ". Un passage en arrière-plan immédiat après l'initialisation (adj élevé) \
         provoque une terminaison forcée avant que l'application n'affiche sa surface.",
    );
    Some(Finding {
        id: "process_kill",
        severity: SEVERITY_CRITICAL,
        title: format!("Kill Process{adj_text} après démarrage"),
        description,
        recommendation: "Démarrer la capture avant de lancer la cible, lancer l'instance en \
            avant-plan (foreground service / activité visible), exclure le package de \
            l'optimisation de batterie et vérifier la mémoire disponible (lmkd) avant de relancer."
            .to_string(),
        evidence: matches
            .iter()
            .take(MAX_EVIDENCE)
            .map(|e| raw_line(e))
            .collect(),
    })
}

fn detect_untrusted_touch(entries: &[Entry], target_package: &str) -> Option<Finding> {
    let matches = entries_matching(entries, &TOUCH_KEYWORDS);
    if matches.is_empty() {
        return None;
    }
    let pkg = if target_package.trim().is_empty() {
        "l'application cible"
    } else {
        target_package
    };
    Some(Finding {
        id: "untrusted_touch",
        severity: SEVERITY_WARNING,
        title: "Untrusted touch & occlusion de fenêtre".to_string(),
        description: format!(
            "Une fenêtre superposée ou un SplashScreen résiduel intercepte les événements \
             tactiles (untrusted touch) au-dessus de {pkg}, ce qui bloque le focus de \
             MainActivity et peut déclencher un retour au launcher."
        ),
        recommendation: "Fermer les overlays résiduels (SplashScreen non terminé, bulles \
            système), appeler splashScreen.setKeepOnScreenCondition { false } après l'init, \
            vérifier les flags FLAG_NOT_TOUCHABLE / HIDING_NON_TOUCHABLE_WINDOWS des fenêtres \
            au-dessus de la cible et relancer l'instance sans overlay applicatif."
            .to_string(),
        evidence: matches
            .iter()
            .take(MAX_EVIDENCE)
            .map(|e| raw_line(e))
            .collect(),
    })
}

fn detect_crashes(entries: &[Entry], target_package: &str) -> Option<Finding> {
    let mut java_keywords: Vec<&str> = CRASH_KEYWORDS.to_vec();
    java_keywords.extend_from_slice(&ANR_KEYWORDS);
    let java_matches = entries_matching(entries, &java_keywords);
    let native_matches = entries_matching(entries, &NATIVE_CRASH_KEYWORDS);
    let mut raws: Vec<String> = Vec::new();
    let mut matches: Vec<&Entry> = Vec::new();
    for entry in java_matches.iter().chain(native_matches.iter()) {
        let raw = raw_line(entry);
        if !raws.contains(&raw) {
            raws.push(raw);
            matches.push(entry);
        }
    }
    if matches.is_empty() {
        return None;
    }
    let has_anr = java_matches
        .iter()
        .any(|e| ANR_KEYWORDS.iter().any(|kw| haystack(e).contains(kw)));
    let has_native = !native_matches.is_empty();
    let target = if target_package.trim().is_empty() {
        "l'application cible"
    } else {
        target_package
    };
    let (title, description, recommendation) = if has_anr {
        (
            "ANR — application non responsive".to_string(),
            format!(
                "Le thread principal de {target} n'a pas répondu à temps (ANR). \
                 L'ActivityManager a proposé la fermeture de l'application."
            ),
            "Identifier le blocage du main thread dans la stack trace (blocage JNI, binder, \
             verrou), déporter le travail lourd hors du thread principal et relancer la capture."
                .to_string(),
        )
    } else if has_native {
        (
            "Crash natif (signal fatal)".to_string(),
            format!(
                "Un signal fatal (SIGSEGV/SIGABRT) s'est produit dans le code natif de {target}. \
                 La backtrace dans le buffer crash identifie la bibliothèque fautive."
            ),
            "Relire la backtrace du buffer crash, vérifier l'ABI de la bibliothèque native \
             chargée et l'initialisation JNI (attach de thread, pointeurs) avant de relancer."
                .to_string(),
        )
    } else {
        (
            "Crash applicatif (exception fatale)".to_string(),
            format!(
                "Une exception non rattrapée a interrompu {target}. La stack trace \
                 AndroidRuntime dans le buffer crash indique la cause racine."
            ),
            "Lire la stack trace complète (première ligne 'Caused by'), corriger \
             l'initialisation en cause et relancer la capture pour confirmer."
                .to_string(),
        )
    };
    Some(Finding {
        id: "crash",
        severity: SEVERITY_CRITICAL,
        title,
        description,
        recommendation,
        evidence: matches
            .iter()
            .take(MAX_EVIDENCE)
            .map(|e| raw_line(e))
            .collect(),
    })
}

fn detect_binder_failures(entries: &[Entry], target_package: &str) -> Option<Finding> {
    let matches = entries_matching(entries, &BINDER_KEYWORDS);
    if matches.is_empty() {
        return None;
    }
    let target = if target_package.trim().is_empty() {
        "l'application cible"
    } else {
        target_package
    };
    Some(Finding {
        id: "binder_failure",
        severity: SEVERITY_WARNING,
        title: "Échecs de transactions Binder".to_string(),
        description: format!(
            "Des transactions Binder ont échoué pour {target} (TransactionTooLarge / \
             DeadObject) : un service distant est mort ou une charge utile dépasse la limite \
             du kernel (1 Mo). Les IPC suivants peuvent échouer en cascade."
        ),
        recommendation: "Réduire la taille des transactions (parcel), rebinde les services \
            distants après DeadObjectException et vérifier que le service utilisateur \
            Shizuku/Shevery est toujours connecté pendant la capture."
            .to_string(),
        evidence: matches
            .iter()
            .take(MAX_EVIDENCE)
            .map(|e| raw_line(e))
            .collect(),
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::parser::parse_line;

    fn entry(tag: &str, message: &str, level: u8, pid: i32) -> Entry {
        let line = format!(
            "01-01 13:30:00.000 {pid} {pid} {} {tag}: {message}",
            level_label(level)
        );
        parse_line(&line, None).expect("entête valide")
    }

    #[test]
    fn aucune_anomalie_sur_des_logs_sains() {
        let entries = vec![
            entry(
                "ActivityTaskManager",
                "Displayed com.vortex.droid/.MainActivity for user 0",
                2,
                11203,
            ),
            entry("chatty", "uid=1000 com.vortex.droid identical 5 lines", 2, 11203),
        ];
        let findings = analyze(&entries, "com.vortex.droid");
        assert!(findings.is_empty());
    }

    #[test]
    fn kill_process_adj_detecte_comme_critique() {
        let entries = vec![entry(
            "ActivityManager",
            "Killing 11203:com.vortex.droid/u0a448 (adj 900): crash",
            3,
            11203,
        )];
        let findings = analyze(&entries, "com.vortex.droid");
        assert_eq!(findings.len(), 1);
        let finding = &findings[0];
        assert_eq!(finding.id, "process_kill");
        assert_eq!(finding.severity, SEVERITY_CRITICAL);
        assert!(finding.title.contains("adj 900"));
        assert!(!finding.evidence.is_empty());
        assert!(!finding.recommendation.trim().is_empty());
    }

    #[test]
    fn untrusted_touch_detecte_comme_avertissement() {
        let entries = vec![entry(
            "InputDispatcher",
            "Untrusted touch event due to occlusion from window",
            3,
            11203,
        )];
        let findings = analyze(&entries, "com.vortex.droid");
        assert_eq!(findings.len(), 1);
        let finding = &findings[0];
        assert_eq!(finding.id, "untrusted_touch");
        assert_eq!(finding.severity, SEVERITY_WARNING);
        assert!(finding.title.contains("Untrusted touch"));
    }

    #[test]
    fn fatal_exception_detecte_comme_crash_critique() {
        let entries = vec![
            entry("AndroidRuntime", "FATAL EXCEPTION: main", 4, 11203),
            entry(
                "AndroidRuntime",
                "Process: com.vortex.droid, PID: 11203",
                4,
                11203,
            ),
        ];
        let findings = analyze(&entries, "com.vortex.droid");
        assert_eq!(findings.len(), 1);
        let finding = &findings[0];
        assert_eq!(finding.id, "crash");
        assert_eq!(finding.severity, SEVERITY_CRITICAL);
        assert!(finding.title.to_lowercase().contains("exception fatale"));
    }

    #[test]
    fn anr_detecte() {
        let entries = vec![entry(
            "ActivityManager",
            "ANR in com.vortex.droid (com.vortex.droid/.MainActivity)",
            2,
            11203,
        )];
        let findings = analyze(&entries, "com.vortex.droid");
        assert_eq!(findings.len(), 1);
        assert!(findings[0].title.contains("ANR"));
    }

    #[test]
    fn crash_natif_sigsegv_detecte() {
        let entries = vec![entry(
            "DEBUG",
            "signal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault addr 0x0",
            5,
            11203,
        )];
        let findings = analyze(&entries, "com.vortex.droid");
        assert_eq!(findings.len(), 1);
        assert!(findings[0].title.to_lowercase().contains("natif"));
    }

    #[test]
    fn echec_binder_detecte_comme_avertissement() {
        let entries = vec![
            entry(
                "JavaBinder",
                "*** Uncaught remote exception! (Exceptions are not yet supported across processes.)",
                4,
                11203,
            ),
            entry(" Binder ", "binder transaction failure", 4, 11203),
        ];
        let findings = analyze(&entries, "com.vortex.droid");
        assert_eq!(findings.len(), 1);
        assert_eq!(findings[0].id, "binder_failure");
    }

    #[test]
    fn anomalies_multiples_cumulees() {
        let entries = vec![
            entry(
                "ActivityManager",
                "Killing 11203:com.vortex.droid/u0a448 (adj 900): crash",
                3,
                11203,
            ),
            entry(
                "InputDispatcher",
                "Untrusted touch event due to occlusion",
                3,
                11203,
            ),
            entry("AndroidRuntime", "FATAL EXCEPTION: main", 4, 11203),
        ];
        let findings = analyze(&entries, "com.vortex.droid");
        assert_eq!(findings.len(), 3);
    }

    #[test]
    fn lots_vides_et_limitation_des_preuves() {
        assert!(analyze(&[], "com.vortex.droid").is_empty());
        let mut entries = Vec::new();
        for i in 0..20 {
            entries.push(entry(
                "InputDispatcher",
                "Untrusted touch event due to occlusion",
                3,
                1000 + i,
            ));
        }
        let findings = analyze(&entries, "com.vortex.droid");
        assert_eq!(findings.len(), 1);
        assert_eq!(findings[0].evidence.len(), MAX_EVIDENCE);
    }

    #[test]
    fn rapport_texte_contient_les_sections() {
        let entries = vec![entry(
            "ActivityManager",
            "Killing 11203:com.vortex.droid/u0a448 (adj 900): crash",
            3,
            11203,
        )];
        let findings = analyze(&entries, "com.vortex.droid");
        let text = report_text("com.vortex.droid", entries.len(), &findings);
        assert!(text.contains("# Vortex Inspector — rapport de diagnostic"));
        assert!(text.contains("com.vortex.droid"));
        assert!(text.contains("Correctif recommandé"));
        assert!(text.contains("adj 900"));
    }

    #[test]
    fn parse_kill_variants() {
        let k = parse_kill("Killing 11203:com.vortex.droid/u0a448 (adj 900): crash").unwrap();
        assert_eq!(k.pid, "11203");
        assert_eq!(k.pkg, "com.vortex.droid");
        assert_eq!(k.adj.as_deref(), Some("900"));
        assert!(parse_kill("processus terminé normalement").is_none());
    }
}
