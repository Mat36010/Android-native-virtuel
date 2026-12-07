# VortexDroid (Vibe Container) — v1.2.7 (Rust + Kotlin)

Application Android hybride : moteur cœur en Rust (`core-rust/`) et interface
Jetpack Compose en Kotlin (`app/`), pour exécuter un environnement Android
secondaire local (mode Sans root via proot, mode Avec root via `su`/Magisk /
KernelSU / APatch), avec détection matérielle Tensor / Snapdragon.

## Vortex Inspector (application compagnon)

`inspector/` contient **Vortex Inspector**, une application Android autonome
(Kotlin + Jetpack Compose, package `com.vortex.inspector`) dédiée au
débogage et à la capture de logs d'une application cible (VortexDroid ou
toute autre app) via **Shizuku** :

- **Connexion Shizuku** : détection automatique (installé / serveur arrêté /
  permission requise / connecté / interrompu), demande de permission runtime
  et **vérification continue** de la connexion : un moniteur interroge
  Shizuku toutes les 3 s (`pingBinder` + `ping()` du service utilisateur
  AIDL), la connexion est revérifiée à chaque reprise de l'activité et avant
  chaque commande ; si le service distant est mort, il est rebindé
  automatiquement et la capture reprend toute seule.
- **Compatibilité Shevery** : Shevery (fork de Shizuku,
  `com.hamondev.shevery`) conserve l'autorité de provider Shizuku —
  l'Inspector le détecte automatiquement (`com.hamondev.shevery` ou
  l'ancien `com.shevery.app`), affiche son nom à la place de Shizuku dans
  la carte de statut, adapte les boutons (Ouvrir le gestionnaire Shevery,
  lien d'installation GitHub si aucun gestionnaire n'est présent) et
  utilise exactement le même service utilisateur AIDL et la même vérification
  continue. Aucune configuration : si Shevery remplace Shizuku sur
  l'appareil, l'application fonctionne telle quelle.
- **Service utilisateur Shizuku (AIDL)** : `InspectorService` expose
  `exec()` (commandes bloquantes : `pm list packages`, `pidof`…) et
  `stream()` (flux pipe `ParcelFileDescriptor`) pour lire `logcat -v
  threadtime` sur les buffers `main`, `system` et **`crash`** — les crashs
  et stack traces du package cible sont capturés même si l'application
  plante au démarrage.
- **Flux de logs** : parsing temps réel (`LogParser`, format threadtime,
  fusion des lignes de continuation), filtre par PID rafraîchi toutes les
  5 s (`pidof`) + lignes mentionnant le package, filtres par niveau
  (V/D/I/W/E/F) et par mot-clé ; buffer mémoire de 5 000 lignes exposé via
  `StateFlow` (publication throttlée à 120 ms).
- **Interface v1.2.0 (Material You sombre)** : palette dédiée (`bgMain
  #0F1115`, cartes `#181B20`, accents bleu `#8AB4F8` / violet `#C58AF9`),
  en-tête avec pastille d'état Shevery/Shizuku pulsante (un tap = reconnecter
  ou demander la permission), deux onglets **Inspecteur** et **Diagnostic** :
  carte package cible (badge PID, compte de lignes en mémoire, pause / copie /
  export `.log` / vidage, bouton « Capturer en direct » violet), barre de
  recherche + auto-scroll + boutons de niveaux V/D/I/W/E/F colorés, flux
  logcat sur fond `#090B0E` (tap sur une ligne = boîte de dialogue de détail
  avec copie).
- **Diagnostic intelligent** : analyse heuristique locale des logs capturés
  (`diag/DiagnosticAnalyzer.kt`, sans serveur) qui détecte les kills process
  `ActivityManager/lmkd` (adj), les crashs Java (`FATAL EXCEPTION`,
  AndroidRuntime), les ANR, les crashs natifs (SIGSEGV/SIGABRT) et les
  échecs de transactions Binder ; chaque anomalie est présentée en carte
  (sévérité, description, preuves de logs, patch recommandé) avec barre de
  progression par étapes pendant le scan et export du rapport `.txt` via SAF.
- **Architecture** : couches séparées `shizuku/` (ShizukuManager + service
  AIDL), `logs/` (LogParser/LogRepository, `StateFlow`), `diag/`
  (DiagnosticAnalyzer + rapport, testé unitairement dans
  `DiagnosticAnalyzerTest`) et `ui/` (Compose), thème Material 3 sombre
  (`ui/theme/Theme.kt`, `VortexColors`). La maquette de référence de l'UI
  v1.2.0 est dans `inspector/design/maquette-v1.2.0.html`.
- **Moteur Rust `inspector-core/` (opt-in)** : miroir Rust du parse/filtre
  et du diagnostic (22 tests `cargo test`), compilé en
  `libinspector_core.so` et branché via JNI (`logs/NativeCore.kt`) sur le
  filtrage par lot (≥ 16 entrées) et l'analyse de diagnostic. Sans le `.so`,
  l'application replie automatiquement sur l'implémentation Kotlin.

Build :

```bash
cd inspector && gradle :app:assembleDebug
```

Moteur natif Rust (optionnel, `libinspector_core.so` embarqué dans l'APK) :

```bash
scripts/build-inspector-core.sh              # arm64-v8a par défaut
scripts/build-inspector-core.sh all          # les 3 ABI
```

- APK v1.0.2 (debug, Android 8.0+, Shizuku ou Shevery requis) :
  [releases/VortexInspector-v1.0.2-debug.apk](releases/VortexInspector-v1.0.2-debug.apk)
  SHA-256 : `39576269b25af7b726458b92e506384b19e87015dc02327ed2f2af9546909784`.
- **v1.2.0 (code source)** : nouvelle UI Material You sombre (en-tête Shevery
  pulsant, onglets Inspecteur / Diagnostic, flux logcat stylé) et diagnostic
  intelligent heuristique (kills process, crashs Java/natif, ANR, untrusted
  touch, échecs Binder) avec export de rapport ; `versionCode 4`.
- APK v1.2.0 (debug, Android 8.0+, Shizuku ou Shevery requis) :
  [releases/VortexInspector-v1.2.0-debug.apk](releases/VortexInspector-v1.2.0-debug.apk)
  SHA-256 : `e86d259daec1ec28284f9e3581889dcfb4ae75f4b11b87f26953f8a8658c23c6`.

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
│       └── ffi.rs                  # Pont JNI -> com.vortex.droid.NativeBridge
├── inspector-core/                 # Moteur Rust de l'Inspector (parse/filtre/diag + JNI)
│   ├── Cargo.toml
│   └── src/{lib,parser,filter,diag,ffi}.rs
├── app/                            # Interface Android (Kotlin + Compose)
│   ├── build.gradle.kts            # Tâche cargo-ndk intégrée au build Gradle
│   └── src/main/
│       ├── AndroidManifest.xml
│       └── java/com/vortex/droid/
│           ├── NativeBridge.kt     # Déclarations external fun (JNI)
│           ├── Models.kt           # Parsing JSON (org.json) des rapports/instances
│           └── MainActivity.kt     # UI : matériel, instances, assistant, console logs
├── inspector/                       # Vortex Inspector (application compagnon Shizuku)
│   └── app/src/main/java/com/vortex/inspector/
│       ├── shizuku/                 # ShizukuManager + état de connexion
│       ├── service/                 # UserService AIDL (exec/stream, logcat)
│       ├── logs/                    # LogParser + LogRepository (StateFlow)
│       └── ui/                      # UI Compose (statut, filtres, flux de logs)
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
- **Nouveau v1.1.2 — Mode sombre** : suit strictement le mode système ; design
  extrait dans `app/src/main/java/com/vortex/droid/ui/Color.kt`
  (palettes claire/sombre) et `app/src/main/java/com/vortex/droid/ui/Theme.kt`
  (thème + barre de statut adaptée).
- **Nouveau v1.1.1 — Catalogue de téléchargement à 3 sources** :
  1. **Google AOSP** — images GSI officielles (page officielle ouverte depuis
     l'app, lien direct à coller) ;
  2. **LineageOS** — builds officiels (page officielle, lien direct à coller) ;
  3. **Option personnalisée** — URL directe libre ou **import d'un fichier
     local** (ROM, rootfs ou image kernel) via le sélecteur système.
  Barre de progression, vérification **SHA-256 optionnelle**, stockage dans
  `<filesDir>/roms/` (ROMs/rootfs) et `<filesDir>/kernels/` (images kernel).
  Les sources personnalisées restent enregistrables dans
  `<filesDir>/roms/catalog.json`.
- **Nouveau v1.1 — Mode Root (Kernel)** : en plus de `Sans root` (proot) et
  `Root (su / Magisk / KernelSU / APatch)`, une instance peut référencer une
  image kernel patchée/fournie/téléchargée (`kernel_path`). Le moteur valide
  l'image, la copie dans l'espace privé de l'instance, l'expose en lecture
  seule à l'invité (`<rootfs>/boot/kernel.img`) et journalise l'état du support
  (`[kernel] …` dans les logs, **source explicitement journalisée** :
  catalogue AOSP/LineageOS, URL personnalisée ou fichier local). Repli sûr
  automatique sur le lancement `su` standard si l'image est absente ; kexec
  sur l'hôte est refusé — `/system` et `/data` de l'hôte ne sont jamais
  altérés.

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
cd core-rust && cargo test   # 13 tests (validation mount, kernel, parsing, topologie, FFI)
```

## Téléchargement

- APK v1.2.7 (arm64-v8a, debug, Android 8.0+, paquet `com.vortex.droid`) : [releases/VortexDroid-v1.2.7-arm64-v8a-debug.apk](releases/VortexDroid-v1.2.7-arm64-v8a-debug.apk)
  SHA-256 : `b6fd402a7036f53bcc5ec7d3495e52f1cbbe6da287ffe37130b578d810b88d1b` —
  tous les checksums : [releases/SHA256SUMS.txt](releases/SHA256SUMS.txt).
- APK v1.2.6 (arm64-v8a, debug, Android 8.0+, paquet `com.vortex.droid`) : [releases/VortexDroid-v1.2.6-arm64-v8a-debug.apk](releases/VortexDroid-v1.2.6-arm64-v8a-debug.apk)
  SHA-256 : `2d90abe5d8711d885e65e8452c71b3c07e301476dc60f0a2bad3a69bf565def5` —
  tous les checksums : [releases/SHA256SUMS.txt](releases/SHA256SUMS.txt).
- APK v1.2.5 (arm64-v8a, debug, Android 8.0+, paquet `com.vortex.droid`) : [releases/VortexDroid-v1.2.5-arm64-v8a-debug.apk](releases/VortexDroid-v1.2.5-arm64-v8a-debug.apk)
  SHA-256 : `5a081f6338c0ded4d91b10e02dcaf24c0aef0bf1d25b0e3273413a07b1d3a8cb` —
  tous les checksums : [releases/SHA256SUMS.txt](releases/SHA256SUMS.txt).
- APK v1.2.4 (arm64-v8a, debug, Android 8.0+, paquet `com.vortex.droid`) : [releases/VortexDroid-v1.2.4-arm64-v8a-debug.apk](releases/VortexDroid-v1.2.4-arm64-v8a-debug.apk)
  SHA-256 : `68e10d8ea86524c773180006f4b1930b2379603bde3fbfe9d4c09b4ece1da8ca` —
  tous les checksums : [releases/SHA256SUMS.txt](releases/SHA256SUMS.txt).
- APK v1.2.3 (arm64-v8a, debug, Android 8.0+, paquet `com.vortex.droid`) : [releases/VibeContainer-v1.2.3-arm64-v8a-debug.apk](releases/VibeContainer-v1.2.3-arm64-v8a-debug.apk)
  SHA-256 : `f46dc8a89fa400bc3c913115c6e04379d69af849c2728eece25f00b74058bd5c` —
  tous les checksums : [releases/SHA256SUMS.txt](releases/SHA256SUMS.txt).
- APK v1.2.2 (arm64-v8a, debug, Android 8.0+) : [releases/VibeContainer-v1.2.2-arm64-v8a-debug.apk](releases/VibeContainer-v1.2.2-arm64-v8a-debug.apk)
  SHA-256 : `70e6b4c342a6f93efebb82a666ccd55f3598aba4b6636119e0d6d07799bd93fd` —
  tous les checksums : [releases/SHA256SUMS.txt](releases/SHA256SUMS.txt).
- APK v1.2.1 (arm64-v8a, debug, Android 8.0+) : [releases/VibeContainer-v1.2.1-arm64-v8a-debug.apk](releases/VibeContainer-v1.2.1-arm64-v8a-debug.apk)
  SHA-256 : `297873a2abfbada02c3ddd6f4000174f45356070965fe5bb5ccd3f30675269ee` —
  tous les checksums : [releases/SHA256SUMS.txt](releases/SHA256SUMS.txt).
- APK v1.2.0 (arm64-v8a, debug, Android 8.0+) : [releases/VibeContainer-v1.2.0-arm64-v8a-debug.apk](releases/VibeContainer-v1.2.0-arm64-v8a-debug.apk)
  SHA-256 : `49fc89ad3d78869d4779d20831fbeec8c0b365c78a3280e27d5b2b27fa675797`.
  Tous les checksums : [releases/SHA256SUMS.txt](releases/SHA256SUMS.txt).
- APK Vortex Inspector v1.0.2 (debug, Android 8.0+) : [releases/VortexInspector-v1.0.2-debug.apk](releases/VortexInspector-v1.0.2-debug.apk)
  SHA-256 : `39576269b25af7b726458b92e506384b19e87015dc02327ed2f2af9546909784`.
- Les versions officielles sont publiées via GitHub Actions (tag `v*` ou lancement manuel du workflow *Release APK*).

## Design (v1.1.4)

L'interface applique la maquette « Les deux thèmes » :

- **White Mode Material You** (clair) : fond `#FDFBFF`, surface `#F3EDF7`,
  primaire `#4F378B`, conteneur primaire `#EADDFF` (texte `#21005D`), bordures
  `#E6E0EC`.
- **Dark Mode AMOLED** (sombre) : fond `#090B0F`, surface `#141720`, surface
  haute `#1E222E`, primaire `#D0BCFF`, conteneur primaire `#381E72`, bordures
  `#242936`.
- Le thème **suit uniquement le système** (aucune bascule manuelle) ; palettes
  dans `app/src/main/java/com/vortex/droid/ui/Color.kt`, liaison Material 3
  dans `ui/Theme.kt`.
- Structure en 3 onglets (barre de navigation Material 3) : **Accueil**
  (matériel détecté + instances), **ROMs & Kernels** (catalogue 3 sources,
  import local), **Console** (logs temps réel avec bouton Copier).
- Icône adaptative « VortexDroid » (cube isométrique néon rose/violet → cyan
  avec Bugdroid, fond bleu nuit AMOLED, couche monochrome Android 13+) :
  `app/src/main/res/drawable/ic_launcher_foreground.xml`,
  `ic_launcher_background.xml`, `mipmap-anydpi-v26/`.
- **Thème Noir AMOLED par défaut** avec bascule instantanée vers le Mode
  Clair (bouton soleil/lune dans l'en-tête).

## Nouveautés v1.2.7

- **Automatisation complète du root (mode `Root (Kernel)`)** — nouveau module
  Rust `rootauto.rs` exposé via JNI :
  - Machine à états `Idle` / `ResolvingKernel` / `InjectingRoot` / `Ready` /
    `Error(reason)` visible dans la console (logs `[rootauto]`) et côté Kotlin.
  - Résolution automatique de la cible : `kernel_path` de l'instance
    (catalogue / URL personnalisée / import local), sinon image déjà injectée
    lors d'une préparation précédente (persistée).
  - Validation du checksum SHA-256 de l'image kernel quand disponible
    (champ `kernel_sha256` de la config, calculé automatiquement à la
    sélection du kernel).
  - Injection persistante : l'image validée est copiée dans
    `<filesDir>/run/<id>/kernel/kernel.img` (stockage non volatile, espace
    privé uniquement — jamais `/system` ni `/data` de l'hôte) et ré-appliquée
    en lecture seule à chaque démarrage.
  - Replis propres avec message clair : `su`/chroot si le kernel manque ou
    qu'un checksum est invalide, `proot` sans root si `su` est indisponible,
    erreur explicite si aucun repli n'existe. L'état et la stratégie sont
    persistés dans `<filesDir>/run/<id>/rootauto.json`.
  - Préparation automatique à la **création** (mode kernel) et à **chaque
    démarrage** d'instance ; `createInstanceFromConfig` renvoie désormais
    l'instance créée en JSON (les 13 autres symboles JNI sont inchangés).


## Nouveautés v1.2.6

- **Badge de version à nouveau cliquable** (fonction v1.1.7 perdue lors de la
  reconstruction v1.2.0) : un appui sur le numéro de version dans l'en-tête
  ouvre un dialogue avec l'historique récent (1.2.2 → 1.2.5) et un bouton
  « Ouvrir le dépôt GitHub » (notes complètes, code source, APK).
- Points 1 et 2 de la demande (permissions INTERNET, persistance de l'image,
  barre de progression avec %/octets et états Idle/Downloading/Success/Error)
  étaient déjà livrés en v1.2.5 — aucun changement additionnel.


## Nouveautés v1.2.5

- **Correction du téléchargement de ROM (« Permission denied (missing INTERNET
  permission?) »)** :
  - Ajout des permissions `INTERNET` et `ACCESS_NETWORK_STATE` dans le
    manifest — cause racine de l'erreur au lancement d'un téléchargement.
  - Client réseau fiabilisé : suivi manuel des redirections HTTP (jusqu'à 5),
    annulation propre des coroutines pendant la lecture, et messages
    d'erreur explicites (hôte inconnu, délai dépassé, connexion impossible,
    code HTTP <code>).
  - États de téléchargement unifiés (`Idle` / `Downloading` / `Success` /
    `Error`) dans le catalogue et l'assistant : barre de progression avec
    pourcentage, succès avec SHA-256 en couleur primaire, message d'erreur
    exact affiché en rouge ; le bouton « Créer » reste verrouillé tant que
    le fichier téléchargé/importé n'est pas prêt.
- Le fichier reste stocké en interne (`<filesDir>/roms/`, `<filesDir>/kernels/`),
  donc persistant entre les lancements — aucune permission de stockage ni
  accès SAF supplémentaire requis.


## Nouveautés v1.2.4

- **Versions prédéfinies dans le catalogue et l'assistant** :
  - *Google AOSP* : choix précis de la version (Android 15 QPR2, Android 16,
    Android 17 QPR3 bêta — en variante GMS « Play Store intégré » ou AOSP
    pur), avec **URL directe officielle et SHA-256 rempli automatiquement**
    (vérification d'intégrité systématique au téléchargement).
  - *LineageOS* : choix de la version (22.1, 21.0) via gabarit d'URL par
    appareil (`<appareil>` / `<date>` à remplacer, lien vers la page officielle).
  - *Personnalisée* : inchangée (URL directe + SHA-256 optionnel, import local).
- **Barres de défilement visibles** sur toutes les zones défilantes : accueil,
  catalogue ROMs & Kernels, console de logs, vue Diagnostic et modale
  « Nouvelle instance » (pouce fin, Material You, invisible si inutile).
- **Thème à 3 choix** : Sombre (AMOLED), Clair ou Système — sélecteur dans
  l'en-tête, choix **persisté** entre les lancements (défaut : Sombre).

## Nouveautés v1.2.3

- **Changement d'identifiant d'application** : `com.vortex.droid` →
  **`com.vortex.droid`** (namespace Gradle, `applicationId`, arborescence
  `app/src/main/java/com/vortex/droid/` et symboles JNI renommés
  `Java_com_vortex_droid_NativeBridge_*`). L'APK s'installe comme une
  **nouvelle application** : les données d'une installation précédente
  (`com.vortex.droid`) ne sont pas migrées automatiquement.
- Vortex Inspector : package cible d'exemple mis à jour (`com.vortex.droid`).

## Fonctionnement sur Pixel 7 (guide rapide)

Le moteur extrait maintenant automatiquement l'archive sélectionnée dans
l'assistant vers le rootfs de l'instance au premier démarrage.

1. **Télécharger un rootfs arm64** : onglet *ROMs & Kernels* → *Personnalisé*
   → *URL de téléchargement*, avec une archive `.tar.gz`/`.tgz`/`.tar`
   (rootfs Linux arm64, ex. Debian/Ubuntu arm64 base). Les images `.zip` GSI
   et `.img` ext4 ne sont pas extractibles en rootfs (erreur explicite).
2. **Mode Sans root (Pixel 7 non rooté)** : installer `proot` une seule fois
   depuis un ordinateur :
   `adb push proot-arm64 /data/local/tmp/proot` puis
   `adb shell chmod 755 /data/local/tmp/proot`.
   Avec root (KernelSU/Magisk), cette étape est inutile (mode `su` + chroot).
3. **Créer l'instance** (assistant → mode *Sans root* ou *Root*), puis
   **Démarrer** : le moteur extrait le rootfs (log `[core] extraction…`),
   détecte le shell invité (`/bin/sh` pour un rootfs Linux, `/system/bin/sh`
   pour un rootfs Android) et lance la console interactive. Les logs
   s'affichent en direct dans l'onglet *Console*.
4. **Profil matériel** : le profil *Tensor* est détecté automatiquement
   (GS201, 2×2.85 GHz + 2×2.35 GHz + 4×1.8 GHz, Mali-G710) et appliqué avec
   repli sûr si un pilote est indisponible.

## Nouveautés v1.2.2

- **Extraction automatique du rootfs** : nouveau module `archive.rs` dans le
  moteur — le démarrage d'une instance extrait l'archive `.tar.gz`/`.tgz`/
  `.tar` sélectionnée vers `<run>/<id>/rootfs/` (une seule fois). Protection
  contre l'échappement de chemin (entrées `../` ignorées et journalisées),
  aplatissement d'un dossier racine unique (ex. `ubuntu-rootfs/`), remise des
  bits d'exécution sur `bin/`/`sbin/`.
- **Shell invité détecté automatiquement** : `/bin/sh` (rootfs Linux) ou
  `/system/bin/sh` (rootfs Android) au lieu de l'ancien chemin codé en dur.
- **Messages d'erreur actionnables** : proot manquant (commandes `adb`
  exactes), image introuvable, format non extractible, rootfs sans shell.
- Nouvelles dépendances Rust : `tar 0.4`, `flate2 1` (backend pur Rust).
- Tests : 25/25 (`cargo test`), dont 5 nouveaux sur l'extraction.

## Nouveautés v1.2.1

- **Retrait des fonctions ajoutées entre la v1.1.6 et la v1.1.8** (suspectées
  dans le plantage « Nouvelle instance ») : assistant non défilant (retour à
  la modale v1.1.6), badge de version non cliquable (suppression des notes de
  version intégrées), SHA-256 **manuel uniquement** (l'objet `ShaResolver` et
  la récupération automatique sur liens prédéfinis sont supprimés), et bouton
  « Créer » revenu à la logique v1.1.6 (création locale uniquement, sans
  téléchargement avant création). La vérification SHA-256 optionnelle du
  téléchargement manuel (URL personnalisée) reste disponible.
- Le reste est inchangé : dossiers partagés SAF avec RO (1.1.9), diagnostic
  de démarrage CrashRecorder + BootLog (1.1.10/11), hooks de cycle de vie et
  visibilité Shevery/https (1.1.12), copie automatique du rapport de crash
  (v1.2.0). Moteur Rust inchangé (20/20 tests).

## Nouveautés v1.2.0

- **Reconstruction depuis la base v1.1.6** (version stable de référence) :
  les sources Kotlin ont été réinitialisées sur v1.1.6 (`e6b54b5`), puis les
  fonctions des versions 1.1.7 → 1.1.12 ont été réintégrées via leurs diffs
  historiques, avec un build vérifié à chaque étape. Le moteur Rust
  (`core-rust/`, 20/20 tests) est inchangé.
- **Rapport de crash copié automatiquement** : au relancement après un
  plantage, le rapport complet (`last-crash.txt` + buffer `[boot]`) est
  **copié dans le presse-papiers** avant même d'appuyer sur un bouton —
  il suffit de le coller pour le signaler. La modale de diagnostic est
  désormais rendue dans le thème de l'application.
- Fonctions conservées (identiques à v1.1.12) : assistant défilant + badge
  de version cliquable (1.1.7), SHA-256 automatique sur liens prédéfinis
  (1.1.8), dossiers partagés SAF avec RO (1.1.9), diagnostic de démarrage
  CrashRecorder + BootLog (1.1.10/11), hooks de cycle de vie et visibilité
  Shevery/https (1.1.12).

## Nouveautés v1.1.12

- **Hooks de cycle de vie** : `onResume` / `onPause` (avec repère TO_BACK),
  `onStop`, `onRestart` et `onWindowFocusChanged` sont journalisés dans le
  buffer `[boot]` — le diagnostic montre précisément le moment du passage en
  arrière-plan (TO_BACK / recents) et des pertes de focus.
- **Visibilité packages (AppsFilter / Android 11+)** : ajout de la visibilité
  Shevery `com.hamondev.shevery` (ID actuel du fork, l'ancien
  `com.shevery.app` reste déclaré) et d'un `<intent>` `ACTION_VIEW https`
  explicite pour l'ouverture des liens (pages GSI, GitHub, enregistrement
  Google) — les appels `startActivity` étaient déjà protégés par
  `runCatching` ; aucun `QUERY_ALL_PACKAGES`, aucune énumération de
  packages.
- **Splash / untrusted touch** : audit confirmé — l'application ne crée
  aucune fenêtre overlay ni flag `NOT_TOUCHABLE` ; la fenêtre « Splash
  Screen » bloquant les touches est le splash système Android 12+ pendant
  le chargement de `libcore_rust.so`. L'attribut public
  `windowSplashScreenBehavior` n'étant pas validable par AAPT2 avec le SDK
  34, aucune dépendance supplémentaire n'a été ajoutée ; les hooks de cycle
  de vie permettent de corréler précisément les touch perdus avec le splash.

## Nouveautés v1.1.11

- **Instrumentation du diagnostic des clics** : chaque action clé est
  journalisée dans le buffer `[boot]` (bouton **Nouvelle instance**,
  ouverture de la modale, clic **Créer**, appel JNI
  `createInstanceFromConfig`, bascule Console → **Diagnostic**).
- Objectif : localiser précisément le plantage signalé entre la v1.1.6 et
  la v1.1.8 — après un crash, la modale « Diagnostic — erreur au démarrage »
  affiche la stack trace complète + la dernière action enregistrée.
- Audit préalable : aucune boucle infinie détectée (polling Console borné
  `delay(300)`, boucle d'arrêt avec deadline 3 s, threads de lecture
  bloquants sans re-appel récursif) ; versions 1.1.11 (Cargo.toml,
  versionCode 13).

## Nouveautés v1.1.10

- **Diagnostic de démarrage** (`app/src/main/java/com/vortex/droid/Diagnostics.kt`) :
  un intercepteur de plantages est installé dès `Application.attachBaseContext`
  (`CrashRecorder`) — toute exception non attrapée, y compris pendant le
  lancement, écrit la stack trace dans `<filesDir>/logs/last-crash.txt` et
  journalise les 6 premières frames dans le buffer.
- **Buffer mémoire `BootLog`** : alimenté avant toute UI
  (`attachBaseContext`, `Application.onCreate`, `MainActivity.onCreate`,
  chargement JNI/setDataDir) ; `snapshot()` sert l'écran de diagnostic sans
  latence. Au lancement suivant, la modale « Diagnostic — erreur au
  démarrage » s'ouvre immédiatement avec la stack trace + le buffer
  (boutons Copier / Effacer et continuer).
- **Persistance & accès continu** : `boot.log` (plafonné à 256 Ko) conserve
  les événements ; l'onglet **Console** expose un bouton **Diagnostic** qui
  affiche les logs de démarrage (fichier persisté, repli buffer mémoire)
  même après la fermeture de l'écran d'erreur ou un redémarrage.

## Nouveautés v1.1.9

- **Dossiers partagés fiabilisés** : sélecteur de dossier système (Storage
  Access Framework, volumes primary/home convertis en chemin local) ou saisie
  manuelle d'un chemin absolu ; case **RO** (lecture seule par défaut) ;
  validation avant ajout (chemin absolu, doublons refusés) ; liste affichée
  supprimable avant création.
- **Montages journalisés** : au démarrage d'une instance, la Console affiche
  une ligne `[mount]` par partage (`'hôte' -> '/instance/shared/…' (RO/RW)`).
  En mode root, le RO est appliqué par `mount --bind` + `remount,ro,bind`
  dans le namespace privé ; en mode sans root (proot), un avertissement
  explicite signale que le RO n'est pas applicable (dossier monté RW).
  La persistance passe par `shared_folders` dans la configuration JSON
  (chemin hôte, cible `/instance/shared/...`, `read_only`).

## Nouveautés v1.1.8

- **Assistant « Nouvelle instance » finalisé** : chaque section (ROM/image,
  kernel) propose un choix unique « Fichier local » ou « Télécharger » —
  plus de duplication du sélecteur de source, des liens officiels ni des
  champs URL/SHA-256. Le bouton **Créer** télécharge automatiquement la ROM
  si une URL est renseignée (barre de progression + SHA-256 officiel),
  affiche la raison exacte si un champ bloque la création, et signale toute
  erreur de téléchargement directement dans la modale.
- **SHA-256 automatique dans l'application** : cliquer sur les liens
  prédéfinis du catalogue (« Ouvrir la page GSI + récupérer le SHA-256 »,
  « Ouvrir LineageOS + récupérer le SHA-256 ») ou sur le bouton
  « Récupérer le SHA-256 automatiquement » remplit le champ d'empreinte
  depuis la source officielle (page GSI Google + fragment du nom de fichier,
  API LineageOS v2, ou fichier `<url>.sha256` voisin). Le téléchargement
  vérifie l'empreinte officielle même si le champ est laissé vide.

## Nouveautés v1.1.7

- **Assistant « Nouvelle instance » défilant** : colonne scrollable
  (`verticalScroll`) pour que toutes les sections (nom, ROM/Kernel, source
  AOSP/LineageOS/Personnalisé, URL/SHA-256, mode d'exécution, boutons)
  restent accessibles sans coupure.
- **Badge de version cliquable** : ouvre les notes de version (historique
  1.1.7 → 1.1.4) et un lien direct vers le dépôt GitHub.
- Version 1.1.7 partout (`versionCode 9`, `versionName "1.1.7"`, Cargo.toml).

## Pont hôte ↔ instance (v1.1.6)

- **Backends** : détection et sélection automatique avec repli
  **Root (su / KernelSU / Magisk) > Shizuku > Shevery > Dhizuku > Standard**,
  ou backend forcé par instance. Statuts en direct sur l'Accueil ; logs
  préfixés `[bridge]` dans la Console.
- **Canal IPC local** : socket Unix par instance (`<run>/<id>/bridge.sock`),
  une ligne JSON = une commande (`shell`, `push_file`, `pull_file`,
  `install_apk`, `intent`, `get_gsf_id`, presse-papiers via relay invité).
- **Fichiers & APK** : import d'APK depuis l'hôte (bouton « APK » d'une
  instance) via `<filesDir>/shared/` + `pm install` à travers le pont ; les
  chemins sont validés contre des racines autorisées — jamais `/system` ni
  `/data` de l'hôte.
- **Root KernelSU / Magisk** : implémentation root sélectionnable par
  instance (auto détection `ksud`/`magisk`, repli `su` générique).
- **Google Play Store (optionnel)** : option par instance + enregistrement
  d'appareil style WSA-Next (lecture du GSF ID dans l'invité via le pont,
  ouverture de la page d'enregistrement Google).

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
