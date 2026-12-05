# Vibe Container — v1 (Rust + Kotlin)

Application Android hybride : moteur cœur en Rust (`core-rust/`) et interface
Jetpack Compose en Kotlin (`app/`), pour exécuter un environnement Android
secondaire local (mode Sans root via proot, mode Avec root via `su`/Magisk /
KernelSU / APatch), avec détection matérielle Tensor / Snapdragon.

## Arborescence

```
vibe-container/
├── Cargo.toml (aucun — workspace non requis, voir core-rust/Cargo.toml)
├── settings.gradle.kts
├── build.gradle.kts
├── gradle.properties
├── core-rust/                      # Moteur Rust (FFI/JNI)
│   ├── Cargo.toml
│   └── src/
│       ├── lib.rs                  # Racine des modules
│       ├── config.rs               # Constantes centralisées
│       ├── error.rs                # CoreError + Result<T, E>
│       ├── hw/
│       │   ├── mod.rs              # HardwareReport (detect())
│       │   ├── cpu.rs              # SoC (Tensor/Snapdragon/Generic) + clusters CPU
│       │   └── gpu.rs              # Mali/Adreno, Vulkan, OpenCL, GLES, pilotes
│       ├── instance.rs             # InstanceConfig/Instance + InstanceStore (JSON)
│       ├── mount.rs                # Répertoires isolés, binds proot, script root (unshare -m)
│       ├── runtime.rs              # RuntimeManager : start/stop, profils CPU/GPU, logs
│       └── ffi.rs                  # Pont JNI -> com.vibe.container.NativeBridge
├── app/                            # Interface Android (Kotlin + Compose)
│   ├── build.gradle.kts            # Tâche cargo-ndk intégrée au build Gradle
│   └── src/main/
│       ├── AndroidManifest.xml
│       └── java/com/vibe/container/
│           ├── NativeBridge.kt     # Déclarations external fun (JNI)
│           ├── Models.kt           # Parsing JSON (org.json) des rapports/instances
│           └── MainActivity.kt     # UI : matériel, instances, assistant, console logs
└── scripts/
    ├── build-rust.sh               # cargo ndk -> app/src/main/jniLibs
    └── build-apk.sh                # Rust + assembleDebug
```

## Fonctionnement v1

- **Détection matérielle** : `hw::detect()` lit `getprop` (`ro.soc.manufacturer`,
  `ro.soc.model`, `ro.board.platform`), `/proc/cpuinfo`,
  `/sys/devices/system/cpu/*` (clusters par fréquence), `dumpsys SurfaceFlinger`
  (renderer GLES) et teste les chemins de pilotes (`vulkan.*.so`, KGSL,
  libOpenCL, Turnip). Repli sûr `Generic`/`other` si rien n'est identifiable.
- **Instances** : persistées en JSON dans `<filesDir>/instances/`. Chaque
  instance référence une image/ROM dont le rootfs doit être extrait dans
  `<filesDir>/run/<id>/rootfs/`.
- **Sans root** : lancement via `proot` (`-r rootfs -0 -b /proc -b /dev -b /sys
  -b run/<id>:/instance ...`). Placez un binaire proot dans
  `/data/local/tmp/proot`.
- **Avec root** : génération d'un script exécuté via `su -mm -c` ; les montages
  `--bind` des dossiers partagés sont faits dans un namespace dédié
  (`unshare -m`) pour ne jamais altérer `/system` ni `/data` de l'hôte.
- **Profils CPU/GPU** : affinité sur le cluster performance quand le profil
  (Tensor/Snapdragon) correspond au SoC détecté, sinon repli sûr + avertissement
  dans les logs ; Turnip activé uniquement si le driver est présent.
- **Logs temps réel** : stdout/stderr du processus capturés dans un ring buffer
  (1024 lignes), consommés par l'UI via `pollLogs` (rafraîchi toutes les 300 ms).

## Compilation

Prérequis : Rust (`rustup`), Android SDK 34 + NDK, Gradle 8.x, JDK 17.

```bash
rustup target add aarch64-linux-android
cargo install cargo-ndk

# 1) Bibliothèque Rust -> libcore_rust.so (arm64-v8a)
./scripts/build-rust.sh
# équivalent à :
cd core-rust && cargo ndk -t arm64-v8a -o ../app/src/main/jniLibs build --release

# 2) APK debug (la tâche Gradle buildRustCore relance cargo-ndk automatiquement)
./gradlew :app:assembleDebug
# ou tout-en-un :
./scripts/build-apk.sh
```

APK produit : `app/build/outputs/apk/debug/app-debug.apk`.

## Tests

```bash
cd core-rust && cargo test   # 8 tests (validation mount, parsing, topologie)
```

## Téléchargement

- APK v1.0.0 (arm64-v8a, debug, Android 8.0+) : [releases/VibeContainer-v1.0.0-arm64-v8a-debug.apk](releases/VibeContainer-v1.0.0-arm64-v8a-debug.apk)
- Les versions officielles sont publiées via GitHub Actions (tag `v*` ou lancement manuel du workflow *Release APK*).

## Licence

Apache-2.0 — voir [LICENSE](LICENSE).

## Vérification sur appareil

1. Installer l'APK, ouvrir l'app : la carte « Matériel détecté » doit afficher
   le SoC (Tensor/Snapdragon/Generic), les clusters CPU et le GPU.
2. Créer une instance (assistant : mode root/sans root, profil, dossiers
   partagés) puis « Démarrer » après avoir extrait un rootfs dans
   `<filesDir>/run/<id>/rootfs/` (via `adb push` + `run-as`, ou stockage app).
3. « Logs » affiche le flux temps réel du moteur Rust (avertissements de repli
   GPU/CPU inclus).
