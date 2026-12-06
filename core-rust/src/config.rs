//! Constantes centralisées du moteur.

/// Nom du composant dans les logs.
pub const LOG_TAG: &str = "core-rust";

/// Nombre maximal de lignes conservées en mémoire par instance (ring buffer).
pub const LOG_RING_CAPACITY: usize = 1024;

/// Nombre maximal de lignes renvoyées par un appel `pollLogs`.
pub const MAX_LOG_BATCH: usize = 200;

/// Répertoire des définitions d'instances (JSON), relatif au data dir de l'app.
pub const INSTANCE_DIR_NAME: &str = "instances";

/// Répertoire racine d'exécution des instances, relatif au data dir de l'app.
pub const RUN_DIR_NAME: &str = "run";

/// Sous-répertoire contenant le rootfs extrait de l'image/ROM.
pub const ROOTFS_DIR_NAME: &str = "rootfs";

/// Sous-répertoire des points de montage partagés avec l'hôte.
pub const SHARED_DIR_NAME: &str = "shared";

/// Sous-répertoire des fichiers de log persistés.
pub const LOGS_DIR_NAME: &str = "logs";

/// Sous-répertoire de l'image kernel injectée (mode Root (Kernel)).
pub const KERNEL_DIR_NAME: &str = "kernel";

/// Nom de fichier de l'image kernel injectée.
pub const KERNEL_IMAGE_NAME: &str = "kernel.img";

/// Emplacements où chercher le binaire `proot` (mode sans root).
pub const PROOT_CANDIDATES: &[&str] = &["/data/local/tmp/proot", "/system/bin/proot"];

/// Fréquence (kHz) au-delà de laquelle un cluster CPU est considéré "performance".
pub const PERF_FREQ_THRESHOLD_KHZ: u64 = 2_000_000;
