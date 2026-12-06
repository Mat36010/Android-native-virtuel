package com.vibe.container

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
     *  (inclut root_mode "kernel" et kernel_path optionnel). */
    @JvmStatic external fun createInstanceFromConfig(configJson: String)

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
}
