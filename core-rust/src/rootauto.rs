//! Automatisation du root (mode `Root (Kernel)`) : résolution de la cible
//! kernel, validation du checksum quand disponible, injection persistante
//! dans l'espace privé de l'instance et machine à états exposée via JNI.
//!
//! Aucune opération n'altère l'hôte : tout est écrit sous
//! `<filesDir>/run/<id>/` (stockage privé de l'application).

use std::fs;
use std::path::{Path, PathBuf};
use std::time::{SystemTime, UNIX_EPOCH};

use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};

use crate::config;
use crate::instance::{Instance, RootMode};

/// Étapes de l'automatisation, exposées telles quelles côté Kotlin
/// (`Idle`, `ResolvingKernel`, `InjectingRoot`, `Ready`, `Error`).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Step {
    Idle,
    ResolvingKernel,
    InjectingRoot,
    Ready,
    Error,
}

impl Step {
    pub fn as_str(&self) -> &'static str {
        match self {
            Step::Idle => "idle",
            Step::ResolvingKernel => "resolving_kernel",
            Step::InjectingRoot => "injecting_root",
            Step::Ready => "ready",
            Step::Error => "error",
        }
    }
}

/// Stratégie d'exécution retenue après résolution.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Strategy {
    /// Mode sans root assumé (proot), rien à injecter.
    None,
    /// `su` + chroot via l'implémentation root de l'hôte
    /// (KernelSU / Magisk / APatch), dans un namespace de montage dédié.
    SuChroot,
    /// Image kernel validée, copiée dans l'espace privé de l'instance et
    /// exposée en lecture seule à l'invité au démarrage.
    KernelImage,
    /// Repli : root indisponible, exécution proot sans root.
    ProotFallback,
}

/// Statut persistant de l'automatisation
/// (`<filesDir>/run/<id>/rootauto.json`, non volatile).
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Status {
    pub step: Step,
    pub strategy: Option<Strategy>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub kernel_path: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub kernel_sha256: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub message: Option<String>,
    pub updated_at: u64,
}

impl Status {
    fn now() -> u64 {
        SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| d.as_secs())
            .unwrap_or(0)
    }

    fn new(step: Step, strategy: Option<Strategy>, message: Option<String>) -> Status {
        Status {
            step,
            strategy,
            kernel_path: None,
            kernel_sha256: None,
            message,
            updated_at: Status::now(),
        }
    }
}

/// Chemin du statut persistant : `<run>/<id>/rootauto.json`.
pub fn status_path(instance_root: &Path) -> PathBuf {
    instance_root.join("rootauto.json")
}

/// Charge le statut persistant (`Idle` si jamais préparé ou illisible).
pub fn load_status(instance_root: &Path) -> Status {
    fs::read_to_string(status_path(instance_root))
        .ok()
        .and_then(|json| serde_json::from_str(&json).ok())
        .unwrap_or_else(|| Status {
            step: Step::Idle,
            strategy: None,
            kernel_path: None,
            kernel_sha256: None,
            message: None,
            updated_at: 0,
        })
}

/// Persiste le statut (stockage non volatile de l'application).
pub fn save_status(instance_root: &Path, status: &Status) -> crate::error::Result<()> {
    let path = status_path(instance_root);
    if let Some(parent) = path.parent() {
        fs::create_dir_all(parent)?;
    }
    fs::write(&path, serde_json::to_string_pretty(status)?)?;
    Ok(())
}

/// Machine à états complète : résout la cible kernel compatible avec
/// l'instance, valide le checksum quand disponible, copie l'image dans
/// l'espace privé (persistant) et choisit un repli propre en cas d'échec.
/// Ne jette jamais : les erreurs sont portées par `Step::Error` + message.
pub fn prepare(
    instance: &Instance,
    instance_root: &Path,
    root_available: bool,
    proot_available: bool,
) -> Status {
    let status = match instance.config.root_mode {
        RootMode::NonRoot => Status::new(
            Step::Ready,
            Some(Strategy::None),
            Some("mode sans root : exécution proot".to_string()),
        ),
        RootMode::Root => {
            if root_available {
                Status::new(
                    Step::Ready,
                    Some(Strategy::SuChroot),
                    Some("root via su + chroot (namespace de montage dédié)".to_string()),
                )
            } else {
                fallback("root (su) indisponible", root_available, proot_available)
            }
        }
        RootMode::Kernel => {
            prepare_kernel(instance, instance_root, root_available, proot_available)
        }
    };
    let _ = save_status(instance_root, &status);
    status
}

/// Résolution + injection pour le mode `Root (Kernel)`.
fn prepare_kernel(
    instance: &Instance,
    instance_root: &Path,
    root_available: bool,
    proot_available: bool,
) -> Status {
    let Some((source, source_desc)) = resolve_kernel(instance, instance_root) else {
        return fallback(
            "aucune image kernel trouvée (ni kernel_path, ni injection précédente)",
            root_available,
            proot_available,
        );
    };

    if let Some(expected) = instance
        .config
        .kernel_sha256
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
    {
        match sha256_file(&source) {
            Ok(actual) if actual.eq_ignore_ascii_case(expected) => {}
            Ok(actual) => {
                return fallback(
                    &format!(
                        "checksum kernel invalide (attendu {}…, obtenu {}…)",
                        &expected[..expected.len().min(12)],
                        &actual[..actual.len().min(12)],
                    ),
                    root_available,
                    proot_available,
                );
            }
            Err(e) => {
                return fallback(
                    &format!("checksum kernel illisible: {}", e),
                    root_available,
                    proot_available,
                );
            }
        }
    }

    // Injection : copie persistante dans <run>/<id>/kernel/kernel.img
    // (idempotente ; conservée entre les redémarrages, espace privé only).
    let staged = instance_root
        .join(config::KERNEL_DIR_NAME)
        .join(config::KERNEL_IMAGE_NAME);
    if source != staged {
        if let Err(e) = fs::copy(&source, &staged) {
            return fallback(
                &format!("copie du kernel dans l'instance impossible: {}", e),
                root_available,
                proot_available,
            );
        }
    }
    let sha = sha256_file(&staged).ok();
    Status {
        step: Step::Ready,
        strategy: Some(Strategy::KernelImage),
        kernel_path: Some(staged.display().to_string()),
        kernel_sha256: sha,
        message: Some(format!("kernel prêt ({})", source_desc)),
        updated_at: Status::now(),
    }
}

/// Ordre de résolution : 1) kernel_path de la config (ROM/catalogue/import),
/// 2) image déjà injectée lors d'une préparation précédente (persistée).
fn resolve_kernel(instance: &Instance, instance_root: &Path) -> Option<(PathBuf, String)> {
    if let Some(p) = instance.config.kernel_path.as_deref() {
        let path = PathBuf::from(p);
        if path.is_file() {
            return Some((
                path,
                instance
                    .config
                    .kernel_source
                    .clone()
                    .unwrap_or_else(|| "config instance".to_string()),
            ));
        }
    }
    let staged = instance_root
        .join(config::KERNEL_DIR_NAME)
        .join(config::KERNEL_IMAGE_NAME);
    if staged.is_file() {
        return Some((staged, "injection précédente (persistée)".to_string()));
    }
    None
}

/// Repli propre : on explique l'échec et on garde la meilleure exécution
/// encore possible (su/chroot, sinon proot, sinon erreur explicite).
fn fallback(reason: &str, root_available: bool, proot_available: bool) -> Status {
    let (strategy, repli) = if root_available {
        (Some(Strategy::SuChroot), "repli: exécution via su + chroot")
    } else if proot_available {
        (Some(Strategy::ProotFallback), "repli: exécution proot sans root")
    } else {
        (None, "aucun repli disponible (ni su, ni proot)")
    };
    Status::new(
        Step::Error,
        strategy,
        Some(format!("{}; {}", reason, repli)),
    )
}

/// SHA-256 d'un fichier (streaming, empreinte hexadécimale minuscule).
pub fn sha256_file(path: &Path) -> crate::error::Result<String> {
    let mut file = fs::File::open(path)?;
    let mut digest = Sha256::new();
    std::io::copy(&mut file, &mut digest)?;
    Ok(format!("{:x}", digest.finalize()))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::instance::{HwProfile, InstanceConfig};

    fn config(root_mode: RootMode, kernel_path: Option<String>) -> InstanceConfig {
        InstanceConfig {
            id: "inst-auto".into(),
            name: "auto".into(),
            image_path: "/x".into(),
            root_mode,
            hw_profile: HwProfile::Auto,
            shared_folders: vec![],
            kernel_path,
            kernel_sha256: None,
            kernel_source: None,
            root_impl: None,
            bridge_backend: None,
            play_store: None,
            device_fingerprint: None,
        }
    }

    fn instance(cfg: InstanceConfig) -> Instance {
        Instance {
            config: cfg,
            state: crate::instance::InstanceState::Stopped,
        }
    }

    #[test]
    fn sha256_known_vector() {
        let dir = std::env::temp_dir().join("vortexdroid-rootauto-sha");
        fs::create_dir_all(&dir).unwrap();
        let file = dir.join("abc.bin");
        fs::write(&file, b"abc").unwrap();
        assert_eq!(
            sha256_file(&file).unwrap(),
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        );
    }

    #[test]
    fn non_root_is_ready_without_injection() {
        let dir = std::env::temp_dir().join("vortexdroid-rootauto-nonroot");
        fs::create_dir_all(&dir).unwrap();
        let status = prepare(&instance(config(RootMode::NonRoot, None)), &dir, false, false);
        assert_eq!(status.step, Step::Ready);
        assert_eq!(status.strategy, Some(Strategy::None));
    }

    #[test]
    fn root_without_su_and_proot_is_explicit_error() {
        let dir = std::env::temp_dir().join("vortexdroid-rootauto-nosu");
        fs::create_dir_all(&dir).unwrap();
        let status = prepare(&instance(config(RootMode::Root, None)), &dir, false, false);
        assert_eq!(status.step, Step::Error);
        assert_eq!(status.strategy, None);
        assert!(status.message.unwrap().contains("root (su) indisponible"));
    }

    #[test]
    fn root_without_su_falls_back_to_proot() {
        let dir = std::env::temp_dir().join("vortexdroid-rootauto-proot");
        fs::create_dir_all(&dir).unwrap();
        let status = prepare(&instance(config(RootMode::Root, None)), &dir, false, true);
        assert_eq!(status.step, Step::Error);
        assert_eq!(status.strategy, Some(Strategy::ProotFallback));
    }

    #[test]
    fn kernel_mode_stages_image_and_persists_status() {
        let root = std::env::temp_dir().join("vortexdroid-rootauto-stage");
        let kernel_dir = root.join(config::KERNEL_DIR_NAME);
        fs::create_dir_all(&kernel_dir).unwrap();
        let source = root.join("downloaded-kernel.img");
        fs::write(&source, b"KERNEL-BYTES").unwrap();
        let mut cfg = config(RootMode::Kernel, Some(source.display().to_string()));
        cfg.kernel_source = Some("fichier local".into());
        let status = prepare(&instance(cfg), &root, true, true);
        assert_eq!(status.step, Step::Ready);
        assert_eq!(status.strategy, Some(Strategy::KernelImage));
        let staged = kernel_dir.join(config::KERNEL_IMAGE_NAME);
        assert!(staged.is_file());
        assert_eq!(
            status.kernel_sha256.as_deref(),
            Some(sha256_file(&staged).unwrap().as_str())
        );
        let loaded = load_status(&root);
        assert_eq!(loaded.step, Step::Ready);
        assert_eq!(loaded.strategy, Some(Strategy::KernelImage));
    }

    #[test]
    fn kernel_checksum_mismatch_errors_with_su_fallback() {
        let root = std::env::temp_dir().join("vortexdroid-rootauto-badsha");
        fs::create_dir_all(&root).unwrap();
        let source = root.join("kernel.img");
        fs::write(&source, b"KERNEL").unwrap();
        let mut cfg = config(RootMode::Kernel, Some(source.display().to_string()));
        cfg.kernel_sha256 = Some("deadbeef".into());
        let status = prepare(&instance(cfg), &root, true, true);
        assert_eq!(status.step, Step::Error);
        assert_eq!(status.strategy, Some(Strategy::SuChroot));
        assert!(status.message.unwrap().contains("checksum kernel invalide"));
    }

    #[test]
    fn kernel_missing_falls_back_to_su() {
        let root = std::env::temp_dir().join("vortexdroid-rootauto-nokernel");
        fs::create_dir_all(&root).unwrap();
        let status = prepare(&instance(config(RootMode::Kernel, None)), &root, true, true);
        assert_eq!(status.step, Step::Error);
        assert_eq!(status.strategy, Some(Strategy::SuChroot));
        assert!(status.message.unwrap().contains("aucune image kernel"));
    }

    #[test]
    fn staged_image_wins_when_config_path_missing() {
        let root = std::env::temp_dir().join("vortexdroid-rootauto-persisted");
        let kernel_dir = root.join(config::KERNEL_DIR_NAME);
        fs::create_dir_all(&kernel_dir).unwrap();
        fs::write(kernel_dir.join(config::KERNEL_IMAGE_NAME), b"OLD").unwrap();
        let cfg = config(
            RootMode::Kernel,
            Some("/no/such/kernel-xyz.img".to_string()),
        );
        let status = prepare(&instance(cfg), &root, false, false);
        assert_eq!(status.step, Step::Ready);
        assert_eq!(status.strategy, Some(Strategy::KernelImage));
        assert!(status.message.unwrap().contains("injection précédente"));
    }
}
