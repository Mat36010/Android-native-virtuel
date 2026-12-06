//! Préparation des répertoires invités et construction des points de montage
//! partagés. Tous les montages restent confinés dans la racine privée de
//! l'instance : `/system` et `/data` de l'hôte ne sont jamais altérés.

use std::path::{Path, PathBuf};

use crate::config;
use crate::error::{CoreError, Result};
use crate::instance::{InstanceConfig, RootMode, SharedFolder};

/// Préfixe du point de vue invité sous lequel vivent les partages.
pub const GUEST_INSTANCE_PREFIX: &str = "/instance";

/// Crée l'arborescence privée de l'instance (rootfs, shared, logs).
pub fn prepare_instance_dirs(base_dir: &Path, id: &str) -> Result<PathBuf> {
    let root = base_dir.join(config::RUN_DIR_NAME).join(id);
    std::fs::create_dir_all(root.join(config::ROOTFS_DIR_NAME))?;
    std::fs::create_dir_all(root.join(config::SHARED_DIR_NAME))?;
    std::fs::create_dir_all(root.join(config::LOGS_DIR_NAME))?;
    Ok(root)
}

/// Recherche un binaire `proot` aux emplacements connus.
pub fn find_proot() -> Option<PathBuf> {
    config::PROOT_CANDIDATES
        .iter()
        .map(PathBuf::from)
        .find(|p| p.exists())
}

/// Rejette les chemins susceptibles de casser l'échappement shell/args.
fn assert_safe_path(path: &str, label: &str) -> Result<()> {
    if path.is_empty() {
        return Err(CoreError::Invalid(format!("{} vide", label)));
    }
    let forbidden = ['\'', '"', ' ', '\n', ';', '$', '`'];
    if path.chars().any(|c| forbidden.contains(&c)) {
        return Err(CoreError::Invalid(format!(
            "{} contient des caractères interdits: {}",
            label, path
        )));
    }
    Ok(())
}

/// Valide les dossiers partagés : chemin hôte existant et sûr, chemin invité
/// strictement confiné sous `/instance` (jamais `/system` ni `/data` hôtes).
pub fn validate_shared_folders(folders: &[SharedFolder]) -> Result<()> {
    for folder in folders {
        assert_safe_path(&folder.host_path, "chemin hôte")?;
        assert_safe_path(&folder.guest_path, "chemin invité")?;
        if !Path::new(&folder.host_path).exists() {
            return Err(CoreError::NotFound(format!(
                "chemin hôte inexistant: {}",
                folder.host_path
            )));
        }
        let under_prefix = folder.guest_path == GUEST_INSTANCE_PREFIX
            || folder
                .guest_path
                .starts_with(&format!("{}/", GUEST_INSTANCE_PREFIX));
        if !under_prefix {
            return Err(CoreError::Invalid(format!(
                "le chemin invité doit rester sous {}: {}",
                GUEST_INSTANCE_PREFIX, folder.guest_path
            )));
        }
    }
    Ok(())
}

/// Journalise la préparation des montages de dossiers partagés : une ligne
/// `[mount]` par partage (mode RO/RW) et un avertissement explicite lorsque
/// le RO n'est pas applicable (mode sans root : `proot` ne sait pas faire de
/// bind en lecture seule).
pub fn log_shared_folders(cfg: &InstanceConfig, warnings: &mut Vec<String>) {
    if cfg.shared_folders.is_empty() {
        return;
    }
    for folder in &cfg.shared_folders {
        let mode = if folder.read_only { "RO" } else { "RW" };
        match validate_shared_folders(std::slice::from_ref(folder)) {
            Ok(()) => {
                warnings.push(format!(
                    "[mount] partage '{}' -> '{}' ({})",
                    folder.host_path, folder.guest_path, mode
                ));
                if folder.read_only && cfg.root_mode == RootMode::NonRoot {
                    warnings.push(
                        "[mount] RO non applicable en mode sans root (proot) : le dossier \
                         sera accessible en lecture/écriture dans l'invité"
                            .to_string(),
                    );
                }
            }
            Err(e) => warnings.push(format!(
                "[mount] partage refusé à la validation ('{}' -> '{}') : {}",
                folder.host_path, folder.guest_path, e
            )),
        }
    }
}

/// Traduit un chemin invité `/instance/...` en chemin hôte sous la racine
/// privée de l'instance. Garantit le confinement.
fn guest_to_host_path(guest_path: &str, base: &Path) -> Result<PathBuf> {
    let relative = guest_path
        .strip_prefix(GUEST_INSTANCE_PREFIX)
        .ok_or_else(|| {
            CoreError::Invalid(format!(
                "chemin invité hors de {}: {}",
                GUEST_INSTANCE_PREFIX, guest_path
            ))
        })?;
    let relative = relative.trim_start_matches('/');
    if relative.is_empty() {
        Ok(base.to_path_buf())
    } else {
        Ok(base.join(relative))
    }
}

/// Arguments `proot` pour le mode sans root : rootfs + /proc, /dev, /sys +
/// l'espace `/instance` + les dossiers partagés (binds spécifiques en dernier,
/// ils prennent la priorité dans proot).
pub fn build_proot_args(instance_root: &Path, cfg: &InstanceConfig) -> Result<Vec<String>> {
    validate_shared_folders(&cfg.shared_folders)?;
    let rootfs = instance_root.join(config::ROOTFS_DIR_NAME);
    let mut args = vec![
        "-r".to_string(),
        rootfs.display().to_string(),
        "-0".to_string(),
        "-b".to_string(),
        "/proc".to_string(),
        "-b".to_string(),
        "/dev".to_string(),
        "-b".to_string(),
        "/sys".to_string(),
        "-b".to_string(),
        format!(
            "{}:{}",
            instance_root.display(),
            GUEST_INSTANCE_PREFIX
        ),
    ];
    for folder in &cfg.shared_folders {
        args.push("-b".to_string());
        args.push(format!("{}:{}", folder.host_path, folder.guest_path));
    }
    Ok(args)
}

/// Script shell exécuté via `su` en mode root. Les montages `--bind` sont
/// réalisés dans un namespace de montage dédié (`unshare -m`) afin de ne
/// jamais polluer le namespace de l'hôte ; un échec d'`unshare` est fatal.
pub fn build_root_script(
    instance_root: &Path,
    cfg: &InstanceConfig,
    shell: &str,
) -> Result<String> {
    validate_shared_folders(&cfg.shared_folders)?;
    let rootfs = instance_root.join(config::ROOTFS_DIR_NAME);
    let rootfs_str = rootfs.display().to_string();
    if rootfs_str.contains('\'') {
        return Err(CoreError::Invalid(
            "le chemin de l'instance contient un guillemet simple".to_string(),
        ));
    }

    let kernel_img = instance_root
        .join(config::KERNEL_DIR_NAME)
        .join(config::KERNEL_IMAGE_NAME);

    let mut inner = String::from("set -e; ");
    for folder in cfg.shared_folders.iter() {
        let target = guest_to_host_path(&folder.guest_path, &rootfs)?
            .display()
            .to_string();
        inner.push_str(&format!(
            "mkdir -p '{t}' && mount --bind '{h}' '{t}'",
            t = target,
            h = folder.host_path
        ));
        if folder.read_only {
            inner.push_str(&format!(
                " && mount -o remount,ro,bind '{t}'",
                t = target
            ));
        }
        inner.push_str("; ");
    }
    if kernel_img.is_file() {
        inner.push_str(&format!(
            "mkdir -p '$ROOTFS/boot' && mount --bind '{k}' '$ROOTFS/boot/kernel.img' \
             && mount -o remount,ro,bind '$ROOTFS/boot/kernel.img'; ",
            k = kernel_img.display()
        ));
    }
    inner.push_str(&format!("exec chroot '{}' '{}'", rootfs_str, shell));

    Ok(format!(
        "#!/system/bin/sh\nset -e\nROOTFS='{rootfs}'\nexport ROOTFS\nexec unshare -m sh -c '{inner}'\n",
        rootfs = rootfs_str,
        inner = inner
    ))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn folder(host: &str, guest: &str, read_only: bool) -> SharedFolder {
        SharedFolder {
            host_path: host.to_string(),
            guest_path: guest.to_string(),
            read_only,
        }
    }

    #[test]
    fn rejects_guest_path_outside_instance() {
        let dir = std::env::temp_dir();
        let err =
            validate_shared_folders(&[folder(dir.to_str().unwrap(), "/data", false)]).unwrap_err();
        assert!(matches!(err, CoreError::Invalid(_)));
    }

    #[test]
    fn rejects_missing_host_path() {
        let err =
            validate_shared_folders(&[folder("/no/such/path/zx", "/instance/shared/x", false)])
                .unwrap_err();
        assert!(matches!(err, CoreError::NotFound(_)));
    }

    #[test]
    fn accepts_valid_folder() {
        let dir = std::env::temp_dir();
        validate_shared_folders(&[folder(
            dir.to_str().unwrap(),
            "/instance/shared/data",
            true,
        )])
        .unwrap();
    }

    #[test]
    fn shared_folders_logging_reports_mode_and_proot_ro_limit() {
        let mut warnings = Vec::new();
        let cfg = InstanceConfig {
            id: "inst-1".into(),
            name: "test".into(),
            image_path: "/sdcard/rom.img".into(),
            root_mode: crate::instance::RootMode::NonRoot,
            hw_profile: crate::instance::HwProfile::Auto,
            shared_folders: vec![folder(
                std::env::temp_dir().to_str().unwrap(),
                "/instance/shared/Download",
                true,
            )],
            kernel_path: None,
            kernel_source: None,
            kernel_sha256: None,
            root_impl: None,
            bridge_backend: None,
            play_store: None,
            device_fingerprint: None,
        };
        log_shared_folders(&cfg, &mut warnings);
        assert!(warnings.iter().any(|w| w.contains("[mount] partage")));
        assert!(warnings.iter().any(|w| w.contains("(RO)")));
        assert!(warnings.iter().any(|w| w.contains("RO non applicable")));

        let mut warnings = Vec::new();
        let cfg = InstanceConfig {
            root_mode: crate::instance::RootMode::Root,
            shared_folders: vec![folder(
                std::env::temp_dir().to_str().unwrap(),
                "/instance/shared/Download",
                false,
            )],
            ..cfg
        };
        log_shared_folders(&cfg, &mut warnings);
        assert!(warnings.iter().any(|w| w.contains("(RW)")));
        assert!(!warnings.iter().any(|w| w.contains("RO non applicable")));
    }

    #[test]
    fn guest_mapping_stays_under_base() {
        let base = Path::new("/data/user/0/app/files/run/inst-1");
        let mapped = guest_to_host_path("/instance/shared/music", base).unwrap();
        assert!(mapped.starts_with(base));
        assert_eq!(
            mapped,
            base.join("shared/music")
        );
    }

    #[test]
    fn root_script_uses_private_namespace() {
        let cfg = InstanceConfig {
            id: "inst-1".into(),
            name: "test".into(),
            image_path: "/sdcard/rom.img".into(),
            root_mode: crate::instance::RootMode::Root,
            hw_profile: crate::instance::HwProfile::Auto,
            shared_folders: vec![folder(
                std::env::temp_dir().to_str().unwrap(),
                "/instance/shared/dl",
                true,
            )],
            kernel_path: None,
            kernel_source: None,
            kernel_sha256: None,
            root_impl: None,
            bridge_backend: None,
            play_store: None,
            device_fingerprint: None,
        };
        let script =
            build_root_script(Path::new("/data/run/inst-1"), &cfg, "/bin/sh").unwrap();
        assert!(script.contains("unshare -m"));
        assert!(script.contains("mount --bind '"));
        assert!(script.contains("remount,ro,bind"));
        assert!(script.contains("chroot '/data/run/inst-1/rootfs' '/bin/sh'"));
    }

    #[test]
    fn root_script_binds_kernel_image_when_present() {
        let instance_root = std::env::temp_dir().join(format!(
            "vc-kernel-test-{}",
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .unwrap()
                .as_nanos()
        ));
        std::fs::create_dir_all(instance_root.join("kernel")).unwrap();
        std::fs::write(instance_root.join("kernel/kernel.img"), b"KERNEL").unwrap();
        let cfg = InstanceConfig {
            id: "inst-k".into(),
            name: "k".into(),
            image_path: "/x".into(),
            root_mode: crate::instance::RootMode::Kernel,
            hw_profile: crate::instance::HwProfile::Auto,
            shared_folders: vec![],
            kernel_path: Some(instance_root.join("kernel/kernel.img").display().to_string()),
            kernel_source: Some("fichier local".into()),
            kernel_sha256: None,
            root_impl: None,
            bridge_backend: None,
            play_store: None,
            device_fingerprint: None,
        };
        let script = build_root_script(&instance_root, &cfg, "/bin/sh").unwrap();
        assert!(script.contains("mount --bind '"));
        assert!(script.contains("/boot/kernel.img'"));
        assert!(script.contains("remount,ro,bind '$ROOTFS/boot/kernel.img'"));
        let _ = std::fs::remove_dir_all(&instance_root);
    }

    #[test]
    fn proot_args_bind_shared_folders() {
        let cfg = InstanceConfig {
            id: "inst-1".into(),
            name: "test".into(),
            image_path: "/sdcard/rom.img".into(),
            root_mode: crate::instance::RootMode::NonRoot,
            hw_profile: crate::instance::HwProfile::Auto,
            shared_folders: vec![folder(
                std::env::temp_dir().to_str().unwrap(),
                "/instance/shared/dl",
                false,
            )],
            kernel_path: None,
            kernel_source: None,
            kernel_sha256: None,
            root_impl: None,
            bridge_backend: None,
            play_store: None,
            device_fingerprint: None,
        };
        let args = build_proot_args(Path::new("/data/run/inst-1"), &cfg).unwrap();
        let expected = format!(
            "{}:/instance/shared/dl",
            std::env::temp_dir().display()
        );
        assert!(args.windows(2).any(|w| w[0] == "-b" && w[1] == expected));
    }
}
