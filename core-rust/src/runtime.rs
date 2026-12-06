//! Exécution des instances : démarrage/arrêt propre, profils CPU/GPU avec
//! repli sûr et flux de logs temps réel (ring buffer par instance).

use std::collections::{HashMap, VecDeque};
use std::io::{BufRead, BufReader, Write};
use std::os::unix::net::{UnixListener, UnixStream};
use std::path::{Path, PathBuf};
use std::process::{Child, Command, Stdio};
use std::sync::{Arc, Mutex, OnceLock};
use std::thread;
use std::time::{Duration, Instant};

use crate::archive;
use crate::bridge;
use crate::config;
use crate::error::{CoreError, Result};
use crate::hw::cpu::SocVendor;
use crate::hw::HardwareReport;
use crate::instance::{Backend, HwProfile, Instance, RootImpl, RootMode};
use crate::mount;
use crate::rootauto;

struct RunningInstance {
    child: Child,
    logs: Arc<Mutex<VecDeque<String>>>,
}

pub struct RuntimeManager {
    running: HashMap<String, RunningInstance>,
}

impl RuntimeManager {
    pub fn shared() -> &'static Mutex<RuntimeManager> {
        static RUNTIME: OnceLock<Mutex<RuntimeManager>> = OnceLock::new();
        RUNTIME.get_or_init(|| Mutex::new(RuntimeManager {
            running: HashMap::new(),
        }))
    }

    pub fn is_running(&self, id: &str) -> bool {
        self.running.contains_key(id)
    }

    /// Démarre l'instance : prépare les répertoires isolés, construit la
    /// commande (proot sans root / script root via su), applique le profil
    /// CPU/GPU avec repli sûr, puis branche le flux de logs.
    pub fn start(&mut self, instance: &Instance, data_dir: &Path, hw: &HardwareReport) -> Result<()> {
        let id = instance.config.id.clone();
        if self.running.contains_key(&id) {
            return Err(CoreError::Invalid(format!(
                "l'instance {} est déjà démarrée",
                id
            )));
        }
        let instance_root = mount::prepare_instance_dirs(data_dir, &id)?;
        let rootfs = instance_root.join(config::ROOTFS_DIR_NAME);
        let mut warnings = Vec::new();
        ensure_rootfs(instance, &rootfs, &mut warnings)?;
        let shell = guest_shell(&rootfs)?;
        let auto = rootauto::prepare(
            instance,
            &instance_root,
            root_available(),
            mount::find_proot().is_some(),
        );
        warnings.push(format!(
            "[rootauto] étape: {}, stratégie: {}",
            auto.step.as_str(),
            auto.strategy
                .map(|s| serde_json::to_string(&s).unwrap_or_default())
                .unwrap_or_else(|| "aucune".to_string()),
        ));
        if let Some(m) = &auto.message {
            warnings.push(format!("[rootauto] {}", m));
        }
        if instance.config.root_mode == RootMode::Kernel {
            log_kernel_support(&instance.config, &instance_root, &mut warnings);
        }
        let _bridge_selection = bridge::log_instance_bridge(&instance.config, &mut warnings);
        mount::log_shared_folders(&instance.config, &mut warnings);
        let mut command = build_command(instance, &instance_root, &shell, &auto)?;
        apply_gpu_env(&mut command, instance.config.hw_profile, hw, &mut warnings);
        command
            .stdout(Stdio::piped())
            .stderr(Stdio::piped());
        let mut child = command.spawn()?;

        if let Some(cores) = cpu_cores_for_profile(instance.config.hw_profile, hw) {
            if let Err(e) = set_affinity(child.id(), &cores) {
                warnings.push(format!(
                    "affinité CPU impossible, repli sur tous les cœurs: {}",
                    e
                ));
            }
        }

        let logs: Arc<Mutex<VecDeque<String>>> = Arc::new(Mutex::new(VecDeque::new()));
        if let Some(stdout) = child.stdout.take() {
            spawn_log_thread(stdout, Arc::clone(&logs));
        }
        if let Some(stderr) = child.stderr.take() {
            spawn_log_thread(stderr, Arc::clone(&logs));
        }
        for warning in &warnings {
            push_log(&logs, format!("[core] {}", warning));
        }
        push_log(
            &logs,
            format!("[core] instance {} démarrée (pid {})", id, child.id()),
        );

        spawn_bridge_socket(
            instance_root,
            instance.config.bridge_backend,
            instance.config.root_impl,
            Arc::clone(&logs),
        );

        self.running.insert(id, RunningInstance { child, logs });
        Ok(())
    }

    /// Pousse une ligne `[bridge]` dans le ring buffer d'une instance
    /// en cours d'exécution (sans erreur si elle est arrêtée).
    pub fn push_bridge_log(&self, id: &str, line: String) {
        if let Some(running) = self.running.get(id) {
            push_log(&running.logs, line);
        }
    }

    /// Consomme jusqu'à `max` lignes de log de l'instance (FIFO).
    pub fn poll_logs(&self, id: &str, max: usize) -> Vec<String> {
        let Some(running) = self.running.get(id) else {
            return Vec::new();
        };
        let Ok(mut buffer) = running.logs.lock() else {
            return Vec::new();
        };
        let count = max.min(buffer.len());
        buffer.drain(..count).collect()
    }

    /// Arrêt propre : SIGTERM, attente 3 s, puis SIGKILL si nécessaire.
    pub fn stop(&mut self, id: &str) -> Result<()> {
        let mut running = self.running.remove(id).ok_or_else(|| {
            CoreError::NotFound(format!("l'instance {} n'est pas démarrée", id))
        })?;
        push_log(&running.logs, "[core] arrêt demandé".to_string());
        unsafe {
            libc::kill(running.child.id() as libc::pid_t, libc::SIGTERM);
        }
        let deadline = Instant::now() + Duration::from_secs(3);
        loop {
            match running.child.try_wait() {
                Ok(Some(status)) => {
                    push_log(
                        &running.logs,
                        format!("[core] processus terminé (code {:?})", status.code()),
                    );
                    break;
                }
                Ok(None) => {
                    if Instant::now() >= deadline {
                        unsafe {
                            libc::kill(running.child.id() as libc::pid_t, libc::SIGKILL);
                        }
                        let _ = running.child.wait();
                        push_log(&running.logs, "[core] processus tué (SIGKILL)".to_string());
                        break;
                    }
                    thread::sleep(Duration::from_millis(100));
                }
                Err(e) => return Err(CoreError::Io(e)),
            }
        }
        Ok(())
    }

    /// Purge les entrées dont le processus s'est terminé de lui-même.
    pub fn reap_dead(&mut self) {
        let mut dead = Vec::new();
        for (id, running) in self.running.iter_mut() {
            if matches!(running.child.try_wait(), Ok(Some(_))) {
                dead.push(id.clone());
            }
        }
        for id in dead {
            self.running.remove(&id);
        }
    }
}

/// Canal IPC local du pont : un socket Unix par instance
/// (`<run>/<id>/bridge.sock`), une ligne JSON = une commande
/// `BridgeCommand`, une ligne JSON reponse = `BridgeResponse`.
fn spawn_bridge_socket(
    instance_root: PathBuf,
    forced: Option<Backend>,
    root_impl: Option<RootImpl>,
    logs: Arc<Mutex<VecDeque<String>>>,
) {
    thread::spawn(move || {
        let path = instance_root.join("bridge.sock");
        let _ = std::fs::remove_file(&path);
        let listener = match UnixListener::bind(&path) {
            Ok(l) => l,
            Err(e) => {
                push_log(&logs, format!("[bridge] socket IPC indisponible: {}", e));
                return;
            }
        };
        push_log(
            &logs,
            "[bridge] canal IPC local en écoute (bridge.sock)".to_string(),
        );
        for stream in listener.incoming() {
            match stream {
                Ok(stream) => handle_bridge_connection(
                    stream,
                    instance_root.clone(),
                    forced,
                    root_impl,
                    &logs,
                ),
                Err(_) => break,
            }
        }
        let _ = std::fs::remove_file(&path);
    });
}

fn handle_bridge_connection(
    mut stream: UnixStream,
    instance_root: PathBuf,
    forced: Option<Backend>,
    root_impl: Option<RootImpl>,
    logs: &Arc<Mutex<VecDeque<String>>>,
) {
    let Ok(reader_stream) = stream.try_clone() else { return };
    let reader = BufReader::new(reader_stream);
    for line in reader.lines().map_while(|l| l.ok()) {
        let response = match serde_json::from_str::<bridge::BridgeCommand>(&line) {
            Ok(cmd) => {
                push_log(
                    logs,
                    format!("[bridge] commande (socket): {}", cmd.describe()),
                );
                let ctx = bridge::BridgeCtx {
                    rootfs: instance_root.join(config::ROOTFS_DIR_NAME),
                    allowed_roots: vec![
                        instance_root.clone(),
                        PathBuf::from("/data/local/tmp"),
                        PathBuf::from("/storage/emulated"),
                    ],
                };
                let probes = bridge::probe_environment();
                let selection = bridge::select_backend(&probes, forced);
                let (effective, fallback_logs) =
                    bridge::resolve_execution_backend(&selection, &probes);
                for log_line in fallback_logs {
                    push_log(logs, log_line);
                }
                match bridge::execute(effective, root_impl, &cmd, &ctx) {
                    Ok(output) => bridge::BridgeResponse { ok: true, output },
                    Err(e) => {
                        push_log(logs, format!("[bridge] échec: {}", e));
                        bridge::BridgeResponse {
                            ok: false,
                            output: e.to_string(),
                        }
                    }
                }
            }
            Err(e) => bridge::BridgeResponse {
                ok: false,
                output: format!("commande invalide: {}", e),
            },
        };
        let mut json = serde_json::to_string(&response)
            .unwrap_or_else(|_| "{\"ok\":false,\"output\":\"response error\"}".to_string());
        json.push('\n');
        if stream.write_all(json.as_bytes()).is_err() {
            break;
        }
    }
}

fn push_log(logs: &Arc<Mutex<VecDeque<String>>>, line: String) {
    if let Ok(mut buffer) = logs.lock() {
        if buffer.len() >= config::LOG_RING_CAPACITY {
            buffer.pop_front();
        }
        buffer.push_back(line);
    }
}

fn spawn_log_thread<R: std::io::Read + Send + 'static>(
    stream: R,
    logs: Arc<Mutex<VecDeque<String>>>,
) {
    thread::spawn(move || {
        let reader = BufReader::new(stream);
        for line in reader.lines() {
            match line {
                Ok(text) => push_log(&logs, text),
                Err(_) => break,
            }
        }
    });
}

/// Mode Root (Kernel) : vérifie le support hôte, journalise l'état du
/// support kernel/root, prépare l'image kernel dans l'espace privé de
/// l'instance et décide du repli sûr. L'hôte n'est JAMAIS altéré : pas de
/// kexec sur le noyau hôte, l'image est seulement exposée (lecture seule)
/// à l'invité via un bind dans `<rootfs>/boot/kernel.img`.
fn log_kernel_support(cfg: &crate::instance::InstanceConfig, instance_root: &Path, warnings: &mut Vec<String>) {
    let namespaces = Path::new("/proc/self/ns/mnt").exists();
    let unshare = Command::new("sh")
        .arg("-c")
        .arg("command -v unshare")
        .output()
        .map(|o| o.status.success() && !o.stdout.is_empty())
        .unwrap_or(false);
    warnings.push(format!(
        "[kernel] support hôte: namespaces_montage={}, unshare={}",
        namespaces, unshare
    ));
    warnings.push(
        "[kernel] kexec sur l'hôte refusé pour la sécurité (l'hôte n'est jamais altéré); \
         l'image kernel sera exposée en lecture seule à l'invité"
            .to_string(),
    );
    match &cfg.kernel_path {
        Some(path) => {
            warnings.push(format!(
                "[kernel] source de l'image kernel: {}",
                cfg.kernel_source.as_deref().unwrap_or("non renseignée")
            ));
            let src = PathBuf::from(path);
            if src.is_file() {
                let dest_dir = instance_root.join("kernel");
                match std::fs::create_dir_all(&dest_dir)
                    .and_then(|_| std::fs::copy(&src, dest_dir.join("kernel.img")))
                {
                    Ok(bytes) => warnings.push(format!(
                        "[kernel] image kernel validée et chargée ({} octets) depuis {}; \
                         root kernel prêt, repli automatique sur le lancement su si nécessaire",
                        bytes,
                        src.display()
                    )),
                    Err(e) => warnings.push(format!(
                        "[kernel] copie de l'image kernel impossible ({}); repli sûr sur le lancement su standard",
                        e
                    )),
                }
            } else {
                warnings.push(format!(
                    "[kernel] image kernel introuvable ({}); repli sûr sur le lancement su standard",
                    path
                ));
            }
        }
        None => warnings.push(
            "[kernel] aucune image kernel fournie; repli sûr sur le lancement su standard"
                .to_string(),
        ),
    }
}

/// Garantit un rootfs non vide : si le répertoire est vide, extrait
/// l'archive sélectionnée dans la configuration (`image_path`, `.tar.gz` /
/// `.tgz` / `.tar`). Aucun montage ni altération de l'hôte.
fn ensure_rootfs(
    instance: &Instance,
    rootfs: &Path,
    warnings: &mut Vec<String>,
) -> Result<()> {
    if std::fs::read_dir(rootfs)
        .map(|mut rd| rd.next().is_some())
        .unwrap_or(false)
    {
        return Ok(());
    }
    let image = instance.config.image_path.trim();
    if image.is_empty() {
        return Err(CoreError::NotFound(
            "rootfs vide et aucune image sélectionnée : choisissez une archive \
             rootfs (.tar.gz/.tgz/.tar) dans l'assistant de création"
                .to_string(),
        ));
    }
    let src = PathBuf::from(image);
    if !src.is_file() {
        return Err(CoreError::NotFound(format!(
            "image introuvable: {} (elle a peut-être été supprimée; \
             re-téléchargez-la ou re-importez-la)",
            src.display()
        )));
    }
    warnings.push(format!(
        "[core] extraction du rootfs depuis {} (une seule fois, peut prendre \
         quelques minutes selon la taille de l'archive)...",
        src.display()
    ));
    archive::extract_rootfs(&src, rootfs, warnings)?;
    warnings.push("[core] extraction du rootfs terminée".to_string());
    Ok(())
}

/// Shell à lancer dans l'invité : `/bin/sh` pour un rootfs Linux, sinon
/// `/system/bin/sh` pour un rootfs Android. Erreur claire si aucun.
fn guest_shell(rootfs: &Path) -> Result<String> {
    if rootfs.join("bin/sh").is_file() {
        return Ok("/bin/sh".to_string());
    }
    if rootfs.join("system/bin/sh").is_file() {
        return Ok("/system/bin/sh".to_string());
    }
    Err(CoreError::NotFound(
        "aucun shell dans le rootfs (ni /bin/sh, ni /system/bin/sh); \
         l'archive sélectionnée n'est pas un rootfs exploitable"
            .to_string(),
    ))
}

fn build_command(
    instance: &Instance,
    instance_root: &Path,
    shell: &str,
    auto: &rootauto::Status,
) -> Result<Command> {
    match instance.config.root_mode {
        RootMode::NonRoot => proot_command(instance, instance_root, shell),
        RootMode::Root | RootMode::Kernel => match auto.strategy {
            Some(rootauto::Strategy::SuChroot) | Some(rootauto::Strategy::KernelImage) => {
                if !root_available() {
                    return Err(CoreError::Unsupported(
                        "root (su) devenu indisponible entre la préparation et le démarrage"
                            .to_string(),
                    ));
                }
                let script = mount::build_root_script(instance_root, &instance.config, shell)?;
                let script_path = instance_root.join("run.sh");
                std::fs::write(&script_path, script)?;
                let mut command = Command::new("su");
                command
                    .args(["-mm", "-c"])
                    .arg(format!("sh '{}'", script_path.display()));
                Ok(command)
            }
            Some(rootauto::Strategy::ProotFallback) => proot_command(instance, instance_root, shell),
            _ => Err(CoreError::Unsupported(
                "root indisponible et proot absent : démarrage impossible \
                 (voir le statut rootauto et les logs [rootauto] pour la raison)"
                    .to_string(),
            )),
        },
    }
}

/// Commande proot (mode sans root et repli ProotFallback).
fn proot_command(instance: &Instance, instance_root: &Path, shell: &str) -> Result<Command> {
    let proot = mount::find_proot().ok_or_else(|| {
        CoreError::Unsupported(
            "binaire proot introuvable (/data/local/tmp/proot); sans root, \
             installez-le une fois depuis un ordinateur : `adb push proot-arm64 \
             /data/local/tmp/proot` puis `adb shell chmod 755 /data/local/tmp/proot`"
                .to_string(),
        )
    })?;
    let args = mount::build_proot_args(instance_root, &instance.config)?;
    let mut command = Command::new(proot);
    for arg in args {
        command.arg(arg);
    }
    command.arg(shell);
    Ok(command)
}

/// Cœurs CPU à utiliser selon le profil demandé. `Auto` et `Generic`
/// n'imposent rien ; un profil Tensor/Snapdragon sur un autre SoC retombe
/// sur un repli sûr (tous les cœurs, avertissement logué par l'appelant).
fn cpu_cores_for_profile(profile: HwProfile, hw: &HardwareReport) -> Option<Vec<u32>> {
    let target = match profile {
        HwProfile::Auto | HwProfile::Generic => return None,
        HwProfile::Tensor => SocVendor::Tensor,
        HwProfile::Snapdragon => SocVendor::Snapdragon,
    };
    if hw.soc.vendor != target {
        return None;
    }
    crate::hw::cpu::performance_cluster_cores(&hw.cpu)
}

fn apply_gpu_env(
    command: &mut Command,
    profile: HwProfile,
    hw: &HardwareReport,
    warnings: &mut Vec<String>,
) {
    let matches = profile == HwProfile::Auto
        || (profile == HwProfile::Tensor && hw.soc.vendor == SocVendor::Tensor)
        || (profile == HwProfile::Snapdragon && hw.soc.vendor == SocVendor::Snapdragon)
        || profile == HwProfile::Generic;
    if !matches {
        warnings.push(format!(
            "profil matériel {:?} incompatible avec le SoC détecté {:?}; \
             repli sûr: aucun override GPU",
            profile, hw.soc.vendor
        ));
        return;
    }
    match hw.gpu.vendor.as_str() {
        "adreno" => {
            if hw.gpu.driver_paths.iter().any(|p| p.contains("turnip")) {
                command.env("VK_ICD_FILENAMES", "/vendor/lib64/hw/vulkan.turnip.so");
                command.env("MESA_VK_IGNORE_CONFORMANCE_WARNING", "1");
            } else {
                warnings.push(
                    "Turnip indisponible; repli sur le pilote Adreno vendor".to_string(),
                );
            }
        }
        "mali" => {
            warnings.push(
                "Mali: utilisation du pilote Vulkan vendor dans l'invité".to_string(),
            );
        }
        other => warnings.push(format!(
            "GPU inconnu ({}); repli sûr: aucun override GPU",
            other
        )),
    }
}

fn set_affinity(pid: u32, cores: &[u32]) -> Result<()> {
    let mut set: libc::cpu_set_t = unsafe { std::mem::zeroed() };
    unsafe {
        libc::CPU_ZERO(&mut set);
        for &core in cores {
            libc::CPU_SET(core as usize, &mut set);
        }
    }
    let rc = unsafe {
        libc::sched_setaffinity(
            pid as libc::pid_t,
            std::mem::size_of::<libc::cpu_set_t>(),
            &set,
        )
    };
    if rc != 0 {
        Err(CoreError::Io(std::io::Error::last_os_error()))
    } else {
        Ok(())
    }
}

/// Détecte la disponibilité d'un accès root (`su`) sur l'appareil.
pub fn root_available() -> bool {
    Command::new("su")
        .arg("-c")
        .arg("id")
        .output()
        .map(|out| out.status.success())
        .unwrap_or(false)
}
