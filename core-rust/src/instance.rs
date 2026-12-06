//! Modèle et persistance des instances (JSON, un fichier par instance).

use std::fs;
use std::path::{Path, PathBuf};

use serde::{Deserialize, Serialize};

use crate::config;
use crate::error::{CoreError, Result};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum RootMode {
    #[default]
    NonRoot,
    Root,
    /// Root côté kernel : une image kernel (patchée ou fournie) est validée,
    /// copiée dans l'espace privé de l'instance et exposée en lecture seule
    /// à l'invité. L'hôte n'est jamais altéré (pas de kexec hôte).
    Kernel,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum HwProfile {
    #[default]
    Auto,
    Tensor,
    Snapdragon,
    Generic,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum InstanceState {
    Stopped,
    Running,
}

/// Implémentation root demandée pour l'instance (KernelSU ou Magisk
/// exposent tous deux le binaire `su`). `Su` = implémentation générique.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum RootImpl {
    Su,
    KernelSu,
    Magisk,
}

/// Backends privilégiés du pont hôte <-> instance. Priorité de repli
/// automatique : Root > Shizuku > Shevery > Dhizuku > Standard.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Backend {
    Root,
    Shizuku,
    Shevery,
    Dhizuku,
    Standard,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SharedFolder {
    pub host_path: String,
    pub guest_path: String,
    pub read_only: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct InstanceConfig {
    pub id: String,
    pub name: String,
    pub image_path: String,
    pub root_mode: RootMode,
    pub hw_profile: HwProfile,
    pub shared_folders: Vec<SharedFolder>,
    /// Image kernel pour le mode Root (Kernel). Optionnel ; les JSON
    /// existants (v1.0) continuent de se charger via `#[serde(default)]`.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub kernel_path: Option<String>,
    /// Libellé de la source de l'image kernel (catalogue AOSP/LineageOS,
    /// URL personnalisée ou fichier local). Journalisé au démarrage.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub kernel_source: Option<String>,
    /// Empreinte SHA-256 attendue de l'image kernel (optionnelle) ;
    /// validée par l'automatisation root avant injection.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub kernel_sha256: Option<String>,
    /// Implémentation root demandée (auto si None). Journalisée `[bridge]`.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub root_impl: Option<RootImpl>,
    /// Backend du pont forcé pour cette instance (auto si None).
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub bridge_backend: Option<Backend>,
    /// Google Play Store (GMS) optionnel dans l'invité.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub play_store: Option<bool>,
    /// Identité d'appareil (fingerprint) pour l'enregistrement Google
    /// (style WSA-Next) ; l'hôte n'est jamais modifié.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub device_fingerprint: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Instance {
    pub config: InstanceConfig,
    pub state: InstanceState,
}

/// Magasin d'instances : `<data_dir>/instances/<id>.json`.
pub struct InstanceStore {
    base_dir: PathBuf,
}

impl InstanceStore {
    pub fn new(base_dir: &Path) -> Result<Self> {
        let dir = base_dir.join(config::INSTANCE_DIR_NAME);
        fs::create_dir_all(&dir)?;
        Ok(InstanceStore {
            base_dir: base_dir.to_path_buf(),
        })
    }

    fn instance_file(&self, id: &str) -> PathBuf {
        self.base_dir
            .join(config::INSTANCE_DIR_NAME)
            .join(format!("{}.json", id))
    }

    /// Racine d'exécution privée de l'instance : `<data_dir>/run/<id>`.
    pub fn instance_root(&self, id: &str) -> PathBuf {
        self.base_dir.join(config::RUN_DIR_NAME).join(id)
    }

    pub fn create(&self, config: InstanceConfig) -> Result<Instance> {
        if config.name.trim().is_empty() {
            return Err(CoreError::Invalid(
                "le nom de l'instance ne doit pas être vide".to_string(),
            ));
        }
        if config.image_path.trim().is_empty() {
            return Err(CoreError::Invalid(
                "le chemin de l'image/ROM ne doit pas être vide".to_string(),
            ));
        }
        let instance = Instance {
            config,
            state: InstanceState::Stopped,
        };
        self.persist(&instance)?;
        Ok(instance)
    }

    pub fn persist(&self, instance: &Instance) -> Result<()> {
        let path = self.instance_file(&instance.config.id);
        let tmp = path.with_extension("json.tmp");
        fs::write(&tmp, serde_json::to_vec_pretty(instance)?)?;
        fs::rename(&tmp, &path)?;
        Ok(())
    }

    pub fn load(&self, id: &str) -> Result<Instance> {
        let path = self.instance_file(id);
        if !path.exists() {
            return Err(CoreError::NotFound(format!("instance {}", id)));
        }
        Ok(serde_json::from_slice(&fs::read(&path)?)?)
    }

    pub fn list(&self) -> Result<Vec<Instance>> {
        let mut out = Vec::new();
        let dir = self.base_dir.join(config::INSTANCE_DIR_NAME);
        for entry in fs::read_dir(&dir)? {
            let path = entry?.path();
            if path.extension().and_then(|e| e.to_str()) != Some("json") {
                continue;
            }
            if let Ok(data) = fs::read(&path) {
                if let Ok(instance) = serde_json::from_slice::<Instance>(&data) {
                    out.push(instance);
                }
            }
        }
        out.sort_by(|a, b| a.config.id.cmp(&b.config.id));
        Ok(out)
    }

    pub fn delete(&self, id: &str) -> Result<()> {
        let path = self.instance_file(id);
        if !path.exists() {
            return Err(CoreError::NotFound(format!("instance {}", id)));
        }
        fs::remove_file(path)?;
        let _ = fs::remove_dir_all(self.instance_root(id));
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn v1_json_without_kernel_path_still_loads() {
        let legacy = r#"{"config":{"id":"inst-1","name":"test","image_path":"/x","root_mode":"root","hw_profile":"auto","shared_folders":[]},"state":"stopped"}"#;
        let instance: Instance = serde_json::from_str(legacy).unwrap();
        assert_eq!(instance.config.root_mode, RootMode::Root);
        assert!(instance.config.kernel_path.is_none());
        assert!(instance.config.kernel_source.is_none());
    }

    #[test]
    fn kernel_mode_serializes_as_kernel() {
        let config = InstanceConfig {
            id: "inst-2".into(),
            name: "k".into(),
            image_path: "/x".into(),
            root_mode: RootMode::Kernel,
            hw_profile: HwProfile::Auto,
            shared_folders: vec![],
            kernel_path: Some("/data/local/tmp/kernel.img".into()),
            kernel_source: Some("url personnalisée".into()),
            kernel_sha256: None,
            root_impl: None,
            bridge_backend: None,
            play_store: None,
            device_fingerprint: None,
        };
        let json = serde_json::to_string(&config).unwrap();
        assert!(json.contains("\"root_mode\":\"kernel\""));
        assert!(json.contains("kernel_path"));
        let back: InstanceConfig = serde_json::from_str(&json).unwrap();
        assert_eq!(back.kernel_path.as_deref(), Some("/data/local/tmp/kernel.img"));
        assert_eq!(back.kernel_source.as_deref(), Some("url personnalisée"));
    }
}
