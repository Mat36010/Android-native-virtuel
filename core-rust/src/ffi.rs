//! Pont JNI vers Kotlin (`com.vortex.droid.NativeBridge`).
//!
//! Toutes les méthodes sont statiques côté Java/Kotlin ; les erreurs Rust
//! sont remontées sous forme d'exceptions `RuntimeException`.

use std::path::PathBuf;
use std::sync::{MutexGuard, OnceLock};
use std::time::{SystemTime, UNIX_EPOCH};

use jni::objects::{JClass, JString};
use jni::sys::{jboolean, jint, jstring};
use jni::JNIEnv;

use crate::bridge;
use crate::config;
use crate::error::{CoreError, Result};
use crate::hw;
use crate::instance::{
    HwProfile, InstanceConfig, InstanceState, InstanceStore, RootMode,
};
use crate::mount;
use crate::rootauto;
use crate::runtime::RuntimeManager;

static DATA_DIR: OnceLock<PathBuf> = OnceLock::new();

fn data_dir() -> Result<&'static PathBuf> {
    DATA_DIR.get().ok_or_else(|| {
        CoreError::Invalid(
            "répertoire de données non initialisé (appelez setDataDir d'abord)".to_string(),
        )
    })
}

fn get_string(env: &mut JNIEnv, value: &JString) -> Result<String> {
    Ok(env.get_string(value)?.to_string_lossy().into_owned())
}

fn to_jstring(env: &mut JNIEnv, value: &str) -> Result<jstring> {
    Ok(env.new_string(value)?.into_raw())
}

fn throw(env: &mut JNIEnv, err: CoreError) {
    let _ = env.throw_new("java/lang/RuntimeException", &err.to_string());
}

fn lock_runtime() -> Result<MutexGuard<'static, RuntimeManager>> {
    RuntimeManager::shared()
        .lock()
        .map_err(|_| CoreError::Invalid("verrou runtime empoisonné".to_string()))
}

fn parse_root_mode(value: &str) -> Result<RootMode> {
    match value {
        "root" => Ok(RootMode::Root),
        "non_root" => Ok(RootMode::NonRoot),
        "kernel" => Ok(RootMode::Kernel),
        other => Err(CoreError::Invalid(format!("mode root inconnu: {}", other))),
    }
}

/// Entrée de configuration tolérante (champs optionnels) pour
/// `createInstanceFromConfig`.
#[derive(serde::Deserialize)]
struct ConfigInput {
    #[serde(default)]
    name: String,
    #[serde(default)]
    image_path: String,
    #[serde(default)]
    root_mode: RootMode,
    #[serde(default)]
    hw_profile: HwProfile,
    #[serde(default)]
    shared_folders: Vec<crate::instance::SharedFolder>,
    #[serde(default)]
    kernel_path: Option<String>,
    #[serde(default)]
    kernel_source: Option<String>,
    #[serde(default)]
    kernel_sha256: Option<String>,
    #[serde(default)]
    root_impl: Option<crate::instance::RootImpl>,
    #[serde(default)]
    bridge_backend: Option<crate::instance::Backend>,
    #[serde(default)]
    play_store: Option<bool>,
    #[serde(default)]
    device_fingerprint: Option<String>,
}

fn parse_hw_profile(value: &str) -> Result<HwProfile> {
    match value {
        "auto" => Ok(HwProfile::Auto),
        "tensor" => Ok(HwProfile::Tensor),
        "snapdragon" => Ok(HwProfile::Snapdragon),
        "generic" => Ok(HwProfile::Generic),
        other => Err(CoreError::Invalid(format!(
            "profil matériel inconnu: {}",
            other
        ))),
    }
}

fn new_instance_id() -> String {
    let nanos = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_nanos())
        .unwrap_or(0);
    format!("inst-{:x}", nanos)
}

// ---------------------------------------------------------------------------
// Points d'entrée JNI
// ---------------------------------------------------------------------------

#[no_mangle]
pub extern "system" fn Java_com_vortex_droid_NativeBridge_setDataDir(
    mut env: JNIEnv,
    _class: JClass,
    path: JString,
) {
    if let Err(e) = set_data_dir(&mut env, &path) {
        throw(&mut env, e);
    }
}

fn set_data_dir(env: &mut JNIEnv, path: &JString) -> Result<()> {
    let path = get_string(env, path)?;
    let _ = DATA_DIR.set(PathBuf::from(path));
    Ok(())
}

#[no_mangle]
pub extern "system" fn Java_com_vortex_droid_NativeBridge_detectHardware(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    match detect_hardware(&mut env) {
        Ok(s) => s,
        Err(e) => {
            throw(&mut env, e);
            std::ptr::null_mut()
        }
    }
}

fn detect_hardware(env: &mut JNIEnv) -> Result<jstring> {
    let report = hw::detect();
    to_jstring(env, &serde_json::to_string(&report)?)
}

#[no_mangle]
pub extern "system" fn Java_com_vortex_droid_NativeBridge_isRootAvailable(
    _env: JNIEnv,
    _class: JClass,
) -> jboolean {
    if crate::runtime::root_available() {
        1
    } else {
        0
    }
}

#[no_mangle]
pub extern "system" fn Java_com_vortex_droid_NativeBridge_createInstance(
    mut env: JNIEnv,
    _class: JClass,
    name: JString,
    image_path: JString,
    root_mode: JString,
    hw_profile: JString,
    shared_folders_json: JString,
) -> jstring {
    match create_instance(
        &mut env,
        &name,
        &image_path,
        &root_mode,
        &hw_profile,
        &shared_folders_json,
    ) {
        Ok(s) => s,
        Err(e) => {
            throw(&mut env, e);
            std::ptr::null_mut()
        }
    }
}

fn create_instance(
    env: &mut JNIEnv,
    name: &JString,
    image_path: &JString,
    root_mode: &JString,
    hw_profile: &JString,
    shared_folders_json: &JString,
) -> Result<jstring> {
    let store = InstanceStore::new(data_dir()?)?;
    let name = get_string(env, name)?;
    let image_path = get_string(env, image_path)?;
    let root_mode = parse_root_mode(&get_string(env, root_mode)?)?;
    let hw_profile = parse_hw_profile(&get_string(env, hw_profile)?)?;
    let shared_json = get_string(env, shared_folders_json)?;
    let shared_folders = if shared_json.trim().is_empty() {
        Vec::new()
    } else {
        serde_json::from_str(&shared_json)?
    };
    let config = InstanceConfig {
        id: new_instance_id(),
        name,
        image_path,
        root_mode,
        hw_profile,
        shared_folders,
        kernel_path: None,
        kernel_source: None,
        kernel_sha256: None,
        root_impl: None,
        bridge_backend: None,
        play_store: None,
        device_fingerprint: None,
    };
    let instance = store.create(config)?;
    to_jstring(env, &serde_json::to_string(&instance)?)
}

#[no_mangle]
pub extern "system" fn Java_com_vortex_droid_NativeBridge_createInstanceFromConfig(
    mut env: JNIEnv,
    _class: JClass,
    config_json: JString,
) -> jstring {
    match create_instance_from_config(&mut env, &config_json) {
        Ok(s) => s,
        Err(e) => {
            throw(&mut env, e);
            std::ptr::null_mut()
        }
    }
}

/// Création via un JSON de configuration complet (nom, image, mode root
/// y compris `kernel`, profil, dossiers partagés, kernel_path optionnel).
/// Extension v1.1 : l'ancienne API `createInstance(...)` reste inchangée.
/// Extension v1.2.7 : renvoie l'instance créée en JSON (id exploitable
/// immédiatement côté Kotlin pour enchaîner la préparation root auto).
fn create_instance_from_config(env: &mut JNIEnv, config_json: &JString) -> Result<jstring> {
    let store = InstanceStore::new(data_dir()?)?;
    let json = get_string(env, config_json)?;
    let input: ConfigInput = serde_json::from_str(&json)?;
    let config = InstanceConfig {
        id: new_instance_id(),
        name: input.name,
        image_path: input.image_path,
        root_mode: input.root_mode,
        hw_profile: input.hw_profile,
        shared_folders: input.shared_folders,
        kernel_path: input.kernel_path,
        kernel_source: input.kernel_source,
        kernel_sha256: input.kernel_sha256,
        root_impl: input.root_impl,
        bridge_backend: input.bridge_backend,
        play_store: input.play_store,
        device_fingerprint: input.device_fingerprint,
    };
    let instance = store.create(config)?;
    to_jstring(env, &serde_json::to_string(&instance)?)
}

#[no_mangle]
pub extern "system" fn Java_com_vortex_droid_NativeBridge_listInstances(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    match list_instances(&mut env) {
        Ok(s) => s,
        Err(e) => {
            throw(&mut env, e);
            std::ptr::null_mut()
        }
    }
}

fn list_instances(env: &mut JNIEnv) -> Result<jstring> {
    let store = InstanceStore::new(data_dir()?)?;
    let mut runtime = lock_runtime()?;
    runtime.reap_dead();
    let mut instances = store.list()?;
    for instance in &mut instances {
        instance.state = if runtime.is_running(&instance.config.id) {
            InstanceState::Running
        } else {
            InstanceState::Stopped
        };
    }
    drop(runtime);
    to_jstring(env, &serde_json::to_string(&instances)?)
}

#[no_mangle]
pub extern "system" fn Java_com_vortex_droid_NativeBridge_startInstance(
    mut env: JNIEnv,
    _class: JClass,
    id: JString,
) {
    if let Err(e) = start_instance(&mut env, &id) {
        throw(&mut env, e);
    }
}

fn start_instance(env: &mut JNIEnv, id: &JString) -> Result<()> {
    let id = get_string(env, id)?;
    let data_dir = data_dir()?;
    let store = InstanceStore::new(data_dir)?;
    let mut instance = store.load(&id)?;
    let hw_report = hw::detect();
    {
        let mut runtime = lock_runtime()?;
        runtime.start(&instance, data_dir, &hw_report)?;
        instance.state = InstanceState::Running;
    }
    store.persist(&instance)?;
    Ok(())
}

#[no_mangle]
pub extern "system" fn Java_com_vortex_droid_NativeBridge_stopInstance(
    mut env: JNIEnv,
    _class: JClass,
    id: JString,
) {
    if let Err(e) = stop_instance(&mut env, &id) {
        throw(&mut env, e);
    }
}

fn stop_instance(env: &mut JNIEnv, id: &JString) -> Result<()> {
    let id = get_string(env, id)?;
    {
        let mut runtime = lock_runtime()?;
        runtime.stop(&id)?;
    }
    let store = InstanceStore::new(data_dir()?)?;
    let mut instance = store.load(&id)?;
    instance.state = InstanceState::Stopped;
    store.persist(&instance)?;
    Ok(())
}

#[no_mangle]
pub extern "system" fn Java_com_vortex_droid_NativeBridge_deleteInstance(
    mut env: JNIEnv,
    _class: JClass,
    id: JString,
) {
    if let Err(e) = delete_instance(&mut env, &id) {
        throw(&mut env, e);
    }
}

fn delete_instance(env: &mut JNIEnv, id: &JString) -> Result<()> {
    let id = get_string(env, id)?;
    {
        let mut runtime = lock_runtime()?;
        if runtime.is_running(&id) {
            runtime.stop(&id)?;
        }
    }
    let store = InstanceStore::new(data_dir()?)?;
    store.delete(&id)
}

#[no_mangle]
pub extern "system" fn Java_com_vortex_droid_NativeBridge_pollLogs(
    mut env: JNIEnv,
    _class: JClass,
    id: JString,
    max: jint,
) -> jstring {
    match poll_logs(&mut env, &id, max) {
        Ok(s) => s,
        Err(e) => {
            throw(&mut env, e);
            std::ptr::null_mut()
        }
    }
}

fn poll_logs(env: &mut JNIEnv, id: &JString, max: jint) -> Result<jstring> {
    let id = get_string(env, id)?;
    let runtime = lock_runtime()?;
    let lines = runtime.poll_logs(&id, max.max(0) as usize);
    to_jstring(env, &lines.join("\n"))
}

#[no_mangle]
pub extern "system" fn Java_com_vortex_droid_NativeBridge_detectBridge(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    match detect_bridge(&mut env) {
        Ok(s) => s,
        Err(e) => {
            throw(&mut env, e);
            std::ptr::null_mut()
        }
    }
}

fn detect_bridge(env: &mut JNIEnv) -> Result<jstring> {
    let report = bridge::report();
    to_jstring(env, &serde_json::to_string(&report)?)
}

#[no_mangle]
pub extern "system" fn Java_com_vortex_droid_NativeBridge_bridgeSend(
    mut env: JNIEnv,
    _class: JClass,
    id: JString,
    command_json: JString,
) -> jstring {
    match bridge_send(&mut env, &id, &command_json) {
        Ok(s) => s,
        Err(e) => {
            throw(&mut env, e);
            std::ptr::null_mut()
        }
    }
}

/// Execution cote hote d'une commande du pont pour une instance :
/// selection du backend (force par l'instance ou auto), repli automatique,
/// journalisation `[bridge]` dans la console si l'instance tourne.
fn bridge_send(env: &mut JNIEnv, id: &JString, command_json: &JString) -> Result<jstring> {
    let id = get_string(env, id)?;
    let cmd_json = get_string(env, command_json)?;
    let cmd: bridge::BridgeCommand = serde_json::from_str(&cmd_json)?;
    let data_dir = data_dir()?;
    let store = InstanceStore::new(data_dir)?;
    let instance = store.load(&id)?;
    let instance_root = store.instance_root(&id);
    let ctx = bridge::BridgeCtx {
        rootfs: instance_root.join(crate::config::ROOTFS_DIR_NAME),
        allowed_roots: vec![
            data_dir.clone(),
            PathBuf::from("/data/local/tmp"),
            PathBuf::from("/storage/emulated"),
        ],
    };
    let probes = bridge::probe_environment();
    let selection = bridge::select_backend(&probes, instance.config.bridge_backend);
    let (effective, fallback_logs) = bridge::resolve_execution_backend(&selection, &probes);
    let root_impl = bridge::detect_root_impl(probes.su_available).0;

    let result = bridge::execute(effective, root_impl, &cmd, &ctx);
    let (ok, output) = match &result {
        Ok(text) => (true, text.clone()),
        Err(e) => (false, e.to_string()),
    };
    if let Ok(runtime) = RuntimeManager::shared().lock() {
        runtime.push_bridge_log(
            &id,
            format!("[bridge] {} -> {}", cmd.describe(), if ok { "ok" } else { "echec" }),
        );
        for log_line in &fallback_logs {
            runtime.push_bridge_log(&id, log_line.clone());
        }
    }
    drop(fallback_logs);
    let response = bridge::BridgeResponse { ok, output };
    to_jstring(env, &serde_json::to_string(&response)?)
}

// ---------------------------------------------------------------------------
// Automatisation du root (extension v1.2.7)
// ---------------------------------------------------------------------------

#[no_mangle]
pub extern "system" fn Java_com_vortex_droid_NativeBridge_rootAutoPrepare(
    mut env: JNIEnv,
    _class: JClass,
    id: JString,
) -> jstring {
    match root_auto_prepare(&mut env, &id) {
        Ok(s) => s,
        Err(e) => {
            throw(&mut env, e);
            std::ptr::null_mut()
        }
    }
}

/// Lance la préparation root auto (résolution kernel, validation checksum,
/// injection persistante, choix du repli) et renvoie le statut JSON.
fn root_auto_prepare(env: &mut JNIEnv, id: &JString) -> Result<jstring> {
    let id = get_string(env, id)?;
    let data_dir = data_dir()?;
    let store = InstanceStore::new(data_dir)?;
    let instance = store.load(&id)?;
    let instance_root = mount::prepare_instance_dirs(data_dir, &id)?;
    let status = rootauto::prepare(
        &instance,
        &instance_root,
        crate::runtime::root_available(),
        mount::find_proot().is_some(),
    );
    rootauto::save_status(&instance_root, &status)?;
    to_jstring(env, &serde_json::to_string(&status)?)
}

#[no_mangle]
pub extern "system" fn Java_com_vortex_droid_NativeBridge_rootAutoStatus(
    mut env: JNIEnv,
    _class: JClass,
    id: JString,
) -> jstring {
    match root_auto_status(&mut env, &id) {
        Ok(s) => s,
        Err(e) => {
            throw(&mut env, e);
            std::ptr::null_mut()
        }
    }
}

/// Statut persistant de l'automatisation root (`Idle` si jamais préparée).
fn root_auto_status(env: &mut JNIEnv, id: &JString) -> Result<jstring> {
    let id = get_string(env, id)?;
    let data_dir = data_dir()?;
    let instance_root = data_dir.join(config::RUN_DIR_NAME).join(&id);
    let status = rootauto::load_status(&instance_root);
    to_jstring(env, &serde_json::to_string(&status)?)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parse_root_modes_including_kernel() {
        assert_eq!(parse_root_mode("non_root").unwrap(), RootMode::NonRoot);
        assert_eq!(parse_root_mode("root").unwrap(), RootMode::Root);
        assert_eq!(parse_root_mode("kernel").unwrap(), RootMode::Kernel);
        assert!(parse_root_mode("autre").is_err());
    }

    #[test]
    fn config_input_defaults() {
        let input: ConfigInput = serde_json::from_str("{}").unwrap();
        assert_eq!(input.root_mode, RootMode::NonRoot);
        assert_eq!(input.hw_profile, HwProfile::Auto);
        assert!(input.shared_folders.is_empty());
        assert!(input.kernel_path.is_none());
        assert!(input.kernel_source.is_none());
    }
}
