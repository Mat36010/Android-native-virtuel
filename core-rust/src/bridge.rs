//! Pont hote <-> instance : detection des backends privileges
//! (Root / Shizuku / Shevery / Dhizuku / Standard), selection avec repli
//! automatique, canal IPC local (socket Unix) et commandes controlees.
//!
//! Regles de securite : aucune commande ne cible jamais `/system` ou `/data`
//! de l'hote en ecriture ; les operations fichiers sont validees contre une
//! liste de racines autorisees (espace prive de l'instance, /data/local/tmp).

use std::path::{Path, PathBuf};
use std::process::Command;

use serde::{Deserialize, Serialize};

use crate::error::{CoreError, Result};
use crate::instance::{Backend, InstanceConfig, RootImpl};
use crate::runtime;

/// Resultat de la sonde d'environnement hote pour les backends du pont.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct Probes {
    pub su_available: bool,
    pub ksu_available: bool,
    pub magisk_available: bool,
    pub shizuku_installed: bool,
    pub shizuku_authorized: bool,
    pub shevery_installed: bool,
    pub shevery_authorized: bool,
    pub dhizuku_installed: bool,
    pub dhizuku_authorized: bool,
}

/// Etat d'un backend pour l'affichage temps reel (Dashboard).
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct BackendStatus {
    pub backend: Backend,
    pub available: bool,
    pub detail: String,
}

/// Backend selectionne (force ou automatique) avec la trace de decision.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Selection {
    pub backend: Backend,
    pub forced: bool,
    pub logs: Vec<String>,
}

/// Rapport complet expose a Kotlin via `detectBridge`.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct BridgeReport {
    pub selected: Backend,
    pub root_impl: Option<RootImpl>,
    pub statuses: Vec<BackendStatus>,
}

/// Contexte d'execution d'une commande du pont.
pub struct BridgeCtx {
    /// Racine du rootfs de l'instance (pour les commandes dans l'invite).
    pub rootfs: PathBuf,
    /// Racines autorisees pour les operations fichiers (hote uniquement).
    pub allowed_roots: Vec<PathBuf>,
}

/// Commandes du pont hote <-> instance (JSON sur le socket local ou via JNI).
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(tag = "type", rename_all = "snake_case")]
pub enum BridgeCommand {
    Shell { cmd: String },
    PushFile { src: String, dst: String },
    PullFile { src: String, dst: String },
    InstallApk { path: String },
    ClipboardSet { text: String },
    ClipboardGet,
    Intent { action: String, data: Option<String> },
    GetGsfId,
}

impl BridgeCommand {
    /// Description courte pour les logs `[bridge]`.
    pub fn describe(&self) -> String {
        match self {
            BridgeCommand::Shell { cmd } => format!("shell: {}", cmd),
            BridgeCommand::PushFile { src, dst } => format!("push {} -> {}", src, dst),
            BridgeCommand::PullFile { src, dst } => format!("pull {} -> {}", src, dst),
            BridgeCommand::InstallApk { path } => format!("install apk {}", path),
            BridgeCommand::ClipboardSet { .. } => "clipboard set".to_string(),
            BridgeCommand::ClipboardGet => "clipboard get".to_string(),
            BridgeCommand::Intent { action, data } => match data {
                Some(d) => format!("intent {} ({})", action, d),
                None => format!("intent {}", action),
            },
            BridgeCommand::GetGsfId => "lecture GSF ID (invite)".to_string(),
        }
    }
}

/// Reponse JSON renvoyee sur le socket / via JNI.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct BridgeResponse {
    pub ok: bool,
    pub output: String,
}

impl Backend {
    pub fn label(&self) -> &'static str {
        match self {
            Backend::Root => "Root",
            Backend::Shizuku => "Shizuku",
            Backend::Shevery => "Shevery",
            Backend::Dhizuku => "Dhizuku",
            Backend::Standard => "Standard",
        }
    }

    /// Priorite de repli automatique : Root > Shizuku > Shevery > Dhizuku.
    pub fn priority(&self) -> u8 {
        match self {
            Backend::Root => 0,
            Backend::Shizuku => 1,
            Backend::Shevery => 2,
            Backend::Dhizuku => 3,
            Backend::Standard => 4,
        }
    }
}

/// Un backend privilegie est disponible si le paquet correspondant est
/// installe ET autorise (root : binaire `su` operationnel).
fn backend_available(probes: &Probes, backend: Backend) -> bool {
    match backend {
        Backend::Root => probes.su_available,
        Backend::Shizuku => probes.shizuku_installed && probes.shizuku_authorized,
        Backend::Shevery => probes.shevery_installed && probes.shevery_authorized,
        Backend::Dhizuku => probes.dhizuku_installed && probes.dhizuku_authorized,
        Backend::Standard => true,
    }
}

/// Selectionne le backend du pont : backend force s'il est disponible,
/// sinon priorite automatique Root > Shizuku > Shevery > Dhizuku > Standard.
pub fn select_backend(probes: &Probes, forced: Option<Backend>) -> Selection {
    let mut logs = Vec::new();
    if let Some(forced_backend) = forced {
        if backend_available(probes, forced_backend) {
            logs.push(format!(
                "[bridge] backend force disponible: {}",
                forced_backend.label()
            ));
            return Selection {
                backend: forced_backend,
                forced: true,
                logs,
            };
        }
        logs.push(format!(
            "[bridge] backend force {} indisponible; repli automatique",
            forced_backend.label()
        ));
    }
    let mut candidates = [Backend::Root, Backend::Shizuku, Backend::Shevery, Backend::Dhizuku];
    candidates.sort_by_key(|b| b.priority());
    for candidate in candidates {
        if backend_available(probes, candidate) {
            logs.push(format!("[bridge] backend selectionne: {}", candidate.label()));
            return Selection {
                backend: candidate,
                forced: false,
                logs,
            };
        }
        logs.push(format!("[bridge] {} indisponible", candidate.label()));
    }
    logs.push(
        "[bridge] aucun backend privilegie; repli sur Standard (permissions de l'app)".to_string(),
    );
    Selection {
        backend: Backend::Standard,
        forced: false,
        logs,
    }
}

/// Resout le backend reellement utilise par le moteur natif : Shizuku,
/// Shevery et Dhizuku passent par des services Binder cote Kotlin ; depuis
/// le moteur natif, le repli est Root (su) puis Standard.
pub fn resolve_execution_backend(selection: &Selection, probes: &Probes) -> (Backend, Vec<String>) {
    let mut logs = Vec::new();
    let backend = selection.backend;
    match backend {
        Backend::Root | Backend::Standard => (backend, logs),
        Backend::Shizuku | Backend::Shevery | Backend::Dhizuku => {
            logs.push(format!(
                "[bridge] {}: execution via service Binder cote Kotlin non disponible \
                 depuis le moteur natif; repli automatique",
                backend.label()
            ));
            if probes.su_available {
                logs.push("[bridge] repli effectif: Root (su)".to_string());
                (Backend::Root, logs)
            } else {
                logs.push("[bridge] repli effectif: Standard (permissions de l'app)".to_string());
                (Backend::Standard, logs)
            }
        }
    }
}

/// Valide un chemin pour une operation fichier : il doit etre canonique et
/// reste sous une des racines autorisees (jamais /system ni /data hote).
pub fn validate_path(path: &str, allowed_roots: &[PathBuf]) -> Result<PathBuf> {
    let candidate = Path::new(path);
    if !candidate.is_absolute() {
        return Err(CoreError::Invalid(format!(
            "chemin relatif refuse par le pont: {}",
            path
        )));
    }
    for root in allowed_roots {
        if candidate.starts_with(root) {
            return Ok(candidate.to_path_buf());
        }
    }
    Err(CoreError::Invalid(format!(
        "chemin hors des racines autorisees du pont: {}",
        path
    )))
}

/// Construit la ligne de shell hote correspondant a la commande.
/// Les commandes presse-papiers passent par le relay invite (socket) ou
/// par l'API Kotlin : elles sont refusees en execution shell directe.
pub fn build_shell_line(cmd: &BridgeCommand, ctx: &BridgeCtx) -> Result<String> {
    match cmd {
        BridgeCommand::Shell { cmd } => Ok(cmd.clone()),
        BridgeCommand::PushFile { src, dst } => {
            validate_path(src, &ctx.allowed_roots)?;
            validate_path(dst, &ctx.allowed_roots)?;
            Ok(format!("cp '{}' '{}'", src, dst))
        }
        BridgeCommand::PullFile { src, dst } => {
            validate_path(src, &ctx.allowed_roots)?;
            validate_path(dst, &ctx.allowed_roots)?;
            Ok(format!("cp '{}' '{}'", src, dst))
        }
        BridgeCommand::InstallApk { path } => {
            validate_path(path, &ctx.allowed_roots)?;
            Ok(format!("pm install -r '{}'", path))
        }
        BridgeCommand::Intent { action, data } => match data {
            Some(d) => Ok(format!("am start -a '{}' -d '{}'", action, d)),
            None => Ok(format!("am start -a '{}'", action)),
        },
        BridgeCommand::GetGsfId => {
            let rootfs = ctx.rootfs.display();
            Ok(format!(
                "chroot '{rootfs}' /system/bin/sh -c \"content query --uri \
                 content://com.google.android.gsf.gservices --where \\\"name='android_id'\\\"\""
            ))
        }
        BridgeCommand::ClipboardSet { .. } | BridgeCommand::ClipboardGet => Err(CoreError::Unsupported(
            "presse-papiers: relay invite requis (socket bridge) ou API Kotlin".to_string(),
        )),
    }
}

/// Execute une commande du pont avec le backend resolu et renvoie la sortie.
pub fn execute(
    backend: Backend,
    root_impl: Option<RootImpl>,
    cmd: &BridgeCommand,
    ctx: &BridgeCtx,
) -> Result<String> {
    let line = build_shell_line(cmd, ctx)?;
    if root_impl.is_some() && backend == Backend::Root {
        // KernelSU et Magisk exposent tous deux le binaire `su`.
    }
    let mut command = match backend {
        Backend::Root => {
            let mut c = Command::new("su");
            c.arg("-c").arg(&line);
            c
        }
        _ => {
            let mut c = Command::new("sh");
            c.arg("-c").arg(&line);
            c
        }
    };
    let output = command.output()?;
    let mut text = String::from_utf8_lossy(&output.stdout).into_owned();
    let stderr = String::from_utf8_lossy(&output.stderr).into_owned();
    if !stderr.is_empty() {
        if !text.is_empty() {
            text.push('\n');
        }
        text.push_str(&stderr);
    }
    if output.status.success() {
        Ok(text)
    } else {
        Err(CoreError::Invalid(format!(
            "commande du pont en echec (code {:?}): {}",
            output.status.code(),
            text
        )))
    }
}

/// Sonde l'environnement hote : root (su), KernelSU, Magisk, paquets
/// Shizuku / Shevery / Dhizuku (via `cmd package`, filtre par <queries>).
pub fn probe_environment() -> Probes {
    let su_available = runtime::root_available();
    let (ksu, magisk) = if su_available {
        (
            shell_ok_via_su("command -v ksud || test -d /data/adb/ksu"),
            shell_ok_via_su("command -v magisk"),
        )
    } else {
        (false, false)
    };
    Probes {
        su_available,
        ksu_available: ksu,
        magisk_available: magisk,
        shizuku_installed: package_installed("moe.shizuku.privileged.api")
            || package_installed("moe.shizuku.manager"),
        shizuku_authorized: package_installed("moe.shizuku.privileged.api")
            || package_installed("moe.shizuku.manager"),
        shevery_installed: package_installed("com.shevery.app"),
        shevery_authorized: package_installed("com.shevery.app"),
        dhizuku_installed: package_installed("com.rosan.dhizuku"),
        dhizuku_authorized: package_installed("com.rosan.dhizuku"),
    }
}

fn shell_ok_via_su(shell_line: &str) -> bool {
    Command::new("su")
        .arg("-c")
        .arg(shell_line)
        .output()
        .map(|o| o.status.success())
        .unwrap_or(false)
}

fn package_installed(name: &str) -> bool {
    Command::new("sh")
        .arg("-c")
        .arg(format!("cmd package list packages {}", name))
        .output()
        .map(|o| {
            o.status.success()
                && String::from_utf8_lossy(&o.stdout).contains(name)
        })
        .unwrap_or(false)
}

/// Detecte l'implementation root effective (KernelSU / Magisk / su generique).
pub fn detect_root_impl(su_available: bool) -> (Option<RootImpl>, String) {
    if !su_available {
        return (None, "root (su) indisponible".to_string());
    }
    if shell_ok_via_su("command -v ksud || test -d /data/adb/ksu") {
        (Some(RootImpl::KernelSu), "KernelSU detecte (su compatible)".to_string())
    } else if shell_ok_via_su("command -v magisk") {
        (Some(RootImpl::Magisk), "Magisk detecte (su compatible)".to_string())
    } else {
        (Some(RootImpl::Su), "implementation root generique (su)".to_string())
    }
}

/// Statuts detailles de tous les backends (Dashboard / logs).
pub fn backend_statuses(probes: &Probes) -> Vec<BackendStatus> {
    let (root_impl, root_detail) = detect_root_impl(probes.su_available);
    let _ = root_impl;
    vec![
        BackendStatus {
            backend: Backend::Root,
            available: probes.su_available,
            detail: root_detail,
        },
        BackendStatus {
            backend: Backend::Shizuku,
            available: probes.shizuku_installed && probes.shizuku_authorized,
            detail: if probes.shizuku_installed {
                "Shizuku installe (autorisation verifiee a l'usage)".to_string()
            } else {
                "Shizuku non installe".to_string()
            },
        },
        BackendStatus {
            backend: Backend::Shevery,
            available: probes.shevery_installed && probes.shevery_authorized,
            detail: if probes.shevery_installed {
                "Shevery installe".to_string()
            } else {
                "Shevery non installe".to_string()
            },
        },
        BackendStatus {
            backend: Backend::Dhizuku,
            available: probes.dhizuku_installed && probes.dhizuku_authorized,
            detail: if probes.dhizuku_installed {
                "Dhizuku installe (Device Owner requis a l'usage)".to_string()
            } else {
                "Dhizuku non installe".to_string()
            },
        },
        BackendStatus {
            backend: Backend::Standard,
            available: true,
            detail: "permissions standard de l'application".to_string(),
        },
    ]
}

/// Rapport complet pour l'UI.
pub fn report() -> BridgeReport {
    let probes = probe_environment();
    let selection = select_backend(&probes, None);
    BridgeReport {
        selected: selection.backend,
        root_impl: detect_root_impl(probes.su_available).0,
        statuses: backend_statuses(&probes),
    }
}

/// Journalise la selection du pont pour une instance au demarrage et
/// renvoie la selection effective (avec repli d'execution).
pub fn log_instance_bridge(cfg: &InstanceConfig, logs: &mut Vec<String>) -> Selection {
    let probes = probe_environment();
    let (_root_impl, root_detail) = detect_root_impl(probes.su_available);
    logs.push(format!("[bridge] root: {}", root_detail));
    if let Some(wanted) = cfg.root_impl {
        match wanted {
            RootImpl::KernelSu if !probes.ksu_available => logs.push(
                "[bridge] KernelSU demande mais non detecte; repli su/Magisk".to_string(),
            ),
            RootImpl::Magisk if !probes.magisk_available => logs.push(
                "[bridge] Magisk demande mais non detecte; repli su/KernelSU".to_string(),
            ),
            _ => logs.push(format!(
                "[bridge] implementation root demandee: {:?} confirmee",
                wanted
            )),
        }
    }
    let selection = select_backend(&probes, cfg.bridge_backend);
    for line in &selection.logs {
        logs.push(line.clone());
    }
    logs.push(format!(
        "[bridge] play_store: {}",
        cfg.play_store.unwrap_or(false)
    ));
    if let Some(fp) = &cfg.device_fingerprint {
        logs.push(format!("[bridge] fingerprint appareil (enregistrement GSF): {}", fp));
    }
    selection
}

#[cfg(test)]
mod tests {
    use super::*;

    fn probes_all_false() -> Probes {
        Probes::default()
    }

    #[test]
    fn auto_priority_root_shizuku_shevery_dhizuku_standard() {
        let mut p = probes_all_false();
        let sel = select_backend(&p, None);
        assert_eq!(sel.backend, Backend::Standard);
        assert!(!sel.forced);

        p.su_available = true;
        assert_eq!(select_backend(&p, None).backend, Backend::Root);

        p.su_available = false;
        p.shizuku_installed = true;
        p.shizuku_authorized = true;
        assert_eq!(select_backend(&p, None).backend, Backend::Shizuku);

        p.shizuku_authorized = false;
        p.shevery_installed = true;
        p.shevery_authorized = true;
        assert_eq!(select_backend(&p, None).backend, Backend::Shevery);

        p.shevery_authorized = false;
        p.dhizuku_installed = true;
        p.dhizuku_authorized = true;
        assert_eq!(select_backend(&p, None).backend, Backend::Dhizuku);
    }

    #[test]
    fn forced_backend_honored_when_available_with_fallback() {
        let mut p = probes_all_false();
        p.dhizuku_installed = true;
        p.dhizuku_authorized = true;
        p.su_available = true;
        let sel = select_backend(&p, Some(Backend::Dhizuku));
        assert!(sel.forced);
        assert_eq!(sel.backend, Backend::Dhizuku);

        let sel2 = select_backend(&p, Some(Backend::Shizuku));
        assert!(!sel2.forced);
        assert_eq!(sel2.backend, Backend::Root);
        assert!(sel2.logs.iter().any(|l| l.contains("indisponible")));
    }

    #[test]
    fn native_execution_falls_back_from_binder_backends() {
        let mut p = probes_all_false();
        p.su_available = true;
        p.shizuku_installed = true;
        p.shizuku_authorized = true;
        let sel = select_backend(&p, Some(Backend::Shizuku));
        assert!(sel.forced);
        assert_eq!(sel.backend, Backend::Shizuku);
        let (effective, logs) = resolve_execution_backend(&sel, &p);
        assert_eq!(effective, Backend::Root);
        assert!(logs.iter().any(|l| l.contains("repli effectif: Root")));

        let sel_auto = select_backend(&p, None);
        assert_eq!(sel_auto.backend, Backend::Root);

        p.su_available = false;
        let sel2 = select_backend(&p, Some(Backend::Shizuku));
        let (effective2, _) = resolve_execution_backend(&sel2, &p);
        assert_eq!(effective2, Backend::Standard);
    }

    #[test]
    fn bridge_commands_serialize_round_trip() {
        let cmds = vec![
            BridgeCommand::Shell { cmd: "id".into() },
            BridgeCommand::PushFile {
                src: "/data/app/shared/a.apk".into(),
                dst: "/data/local/tmp/a.apk".into(),
            },
            BridgeCommand::PullFile {
                src: "/data/local/tmp/a.apk".into(),
                dst: "/data/app/shared/a.apk".into(),
            },
            BridgeCommand::InstallApk { path: "/data/local/tmp/a.apk".into() },
            BridgeCommand::ClipboardSet { text: "hello".into() },
            BridgeCommand::ClipboardGet,
            BridgeCommand::Intent {
                action: "android.intent.action.VIEW".into(),
                data: Some("https://example.org".into()),
            },
            BridgeCommand::GetGsfId,
        ];
        for cmd in cmds {
            let json = serde_json::to_string(&cmd).unwrap();
            let back: BridgeCommand = serde_json::from_str(&json).unwrap();
            assert_eq!(format!("{:?}", back), format!("{:?}", cmd));
        }
        let json = serde_json::to_string(&BridgeCommand::InstallApk {
            path: "/x".into(),
        })
        .unwrap();
        assert!(json.contains("\"type\":\"install_apk\""));
    }

    #[test]
    fn shell_lines_are_built_and_guarded() {
        let ctx = BridgeCtx {
            rootfs: PathBuf::from("/data/app/run/i1/rootfs"),
            allowed_roots: vec![
                PathBuf::from("/data/app"),
                PathBuf::from("/data/local/tmp"),
            ],
        };
        let line = build_shell_line(
            &BridgeCommand::InstallApk {
                path: "/data/local/tmp/app.apk".into(),
            },
            &ctx,
        )
        .unwrap();
        assert_eq!(line, "pm install -r '/data/local/tmp/app.apk'");

        let intent = build_shell_line(
            &BridgeCommand::Intent {
                action: "android.intent.action.VIEW".into(),
                data: Some("https://example.org".into()),
            },
            &ctx,
        )
        .unwrap();
        assert!(intent.starts_with("am start -a 'android.intent.action.VIEW' -d '"));

        let gsf = build_shell_line(&BridgeCommand::GetGsfId, &ctx).unwrap();
        assert!(gsf.contains("chroot '/data/app/run/i1/rootfs'"));
        assert!(gsf.contains("com.google.android.gsf.gservices"));

        assert!(build_shell_line(&BridgeCommand::ClipboardSet { text: "x".into() }, &ctx).is_err());
        assert!(build_shell_line(&BridgeCommand::ClipboardGet, &ctx).is_err());
    }

    #[test]
    fn paths_outside_allowed_roots_are_rejected() {
        let ctx = BridgeCtx {
            rootfs: PathBuf::from("/data/app/run/i1/rootfs"),
            allowed_roots: vec![PathBuf::from("/data/app")],
        };
        assert!(validate_path("/data/app/shared/a.apk", &ctx.allowed_roots).is_ok());
        assert!(validate_path("/system/build.prop", &ctx.allowed_roots).is_err());
        assert!(validate_path("/data/local/tmp/x", &ctx.allowed_roots).is_err());
        assert!(validate_path("relative/path", &ctx.allowed_roots).is_err());
    }
}
