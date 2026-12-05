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

    @JvmStatic external fun listInstances(): String

    @JvmStatic external fun startInstance(id: String)

    @JvmStatic external fun stopInstance(id: String)

    @JvmStatic external fun deleteInstance(id: String)

    @JvmStatic external fun pollLogs(id: String, max: Int): String
}
