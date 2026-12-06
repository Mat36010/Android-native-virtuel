package com.vortex.droid

object NativeBridge {
    init {
        System.loadLibrary("core_rust")
    }

    @JvmStatic external fun setDataDir(path: String)

    @JvmStatic external fun detectHardware(): String

    @JvmStatic external fun isRootAvailable(): Boolean

    @JvmStatic external fun createInstance(
        name: String,
        imagePath: String,
        rootMode: String,
        hwProfile: String,
        sharedFoldersJson: String,
    ): String

    /** Extension v1.1 : création via un JSON de configuration complet
     *  (inclut root_mode "kernel" et kernel_path optionnel).
     *  Extension v1.2.7 : renvoie l'instance creee en JSON (id exploitable
     *  immédiatement pour enchaîner la préparation root auto). */
    @JvmStatic external fun createInstanceFromConfig(configJson: String): String

    @JvmStatic external fun listInstances(): String

    @JvmStatic external fun startInstance(id: String)

    @JvmStatic external fun stopInstance(id: String)

    @JvmStatic external fun deleteInstance(id: String)

    @JvmStatic external fun pollLogs(id: String, max: Int): String

    /** Extension v1.1.6 : statut des backends du pont hôte <-> instance
     *  (Root / Shizuku / Shevery / Dhizuku / Standard) en JSON. */
    @JvmStatic external fun detectBridge(): String

    /** Extension v1.1.6 : exécute une commande du pont (JSON `BridgeCommand`)
     *  pour une instance ; renvoie `{"ok":bool,"output":"..."}`. */
    @JvmStatic external fun bridgeSend(id: String, commandJson: String): String

    /** Extension v1.2.7 : automatisation du root (mode Kernel). Résout la
     *  cible kernel, valide le checksum, injecte l'image dans l'espace privé
     *  de l'instance (persistant) et choisit le repli (su/chroot ou proot).
     *  Renvoie le statut JSON
     *  {step: idle|resolving_kernel|injecting_root|ready|error, strategy,
     *   kernel_path?, kernel_sha256?, message?, updated_at}. */
    @JvmStatic external fun rootAutoPrepare(id: String): String

    /** Extension v1.2.7 : statut persistant de l'automatisation root
     *  (JSON, step "idle" si jamais préparée). */
    @JvmStatic external fun rootAutoStatus(id: String): String
}
