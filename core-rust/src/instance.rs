//! Modèle et persistance des instances (JSON, un fichier par instance).

use std::fs;
use std::path::{Path, PathBuf};

use serde::{Deserialize, Serialize};

use crate::config;
use crate::error::{CoreError, Result};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum RootMode {
    Root,
    NonRoot,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum HwProfile {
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
