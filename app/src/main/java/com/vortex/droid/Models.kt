package com.vortex.droid

import org.json.JSONArray
import org.json.JSONObject

data class SocInfo(
    val vendor: String,
    val model: String,
    val boardPlatform: String,
)

data class CpuCluster(
    val coreIds: List<Int>,
    val minFreqKhz: Long,
    val maxFreqKhz: Long,
    val kind: String,
)

data class CpuTopology(
    val coreCount: Int,
    val arch: String,
    val clusters: List<CpuCluster>,
)

data class GpuInfo(
    val vendor: String,
    val renderer: String,
    val glesVersion: String,
    val vulkan: Boolean,
    val opencl: Boolean,
    val driverPaths: List<String>,
)

data class HardwareReport(
    val soc: SocInfo,
    val cpu: CpuTopology,
    val gpu: GpuInfo,
)

data class SharedFolder(
    val hostPath: String,
    val guestPath: String,
    val readOnly: Boolean,
) {
    fun toJson(): JSONObject =
        JSONObject()
            .put("host_path", hostPath)
            .put("guest_path", guestPath)
            .put("read_only", readOnly)

    companion object {
        fun fromJson(obj: JSONObject): SharedFolder =
            SharedFolder(
                hostPath = obj.optString("host_path"),
                guestPath = obj.optString("guest_path"),
                readOnly = obj.optBoolean("read_only", false),
            )
    }
}

data class InstanceUi(
    val id: String,
    val name: String,
    val imagePath: String,
    val rootMode: String,
    val hwProfile: String,
    val sharedFolders: List<SharedFolder>,
    val running: Boolean,
    val kernelPath: String?,
    val kernelSource: String?,
    val kernelSha256: String?,
    val rootImpl: String?,
    val bridgeBackend: String?,
    val playStore: Boolean,
    val deviceFingerprint: String?,
)

/** Statut d'un backend du pont (Root / Shizuku / Shevery / Dhizuku / Standard). */
data class BridgeStatusUi(
    val backend: String,
    val available: Boolean,
    val detail: String,
)

/** Rapport du pont hôte <-> instance (NativeBridge.detectBridge). */
data class BridgeReportUi(
    val selected: String,
    val rootImpl: String?,
    val statuses: List<BridgeStatusUi>,
)

/** Réponse d'une commande du pont (NativeBridge.bridgeSend). */
data class BridgeResponseUi(
    val ok: Boolean,
    val output: String,
)

fun parseHardware(json: String): HardwareReport {
    val root = JSONObject(json)
    val soc = root.getJSONObject("soc")
    val cpu = root.getJSONObject("cpu")
    val gpu = root.getJSONObject("gpu")
    val clusters = cpu.getJSONArray("clusters").let { arr ->
        (0 until arr.length()).map { i ->
            val c = arr.getJSONObject(i)
            CpuCluster(
                coreIds = c.getJSONArray("core_ids").let { ids ->
                    (0 until ids.length()).map { ids.getInt(it) }
                },
                minFreqKhz = c.optLong("min_freq_khz"),
                maxFreqKhz = c.optLong("max_freq_khz"),
                kind = c.optString("kind"),
            )
        }
    }
    return HardwareReport(
        soc = SocInfo(
            vendor = soc.optString("vendor"),
            model = soc.optString("model"),
            boardPlatform = soc.optString("board_platform"),
        ),
        cpu = CpuTopology(
            coreCount = cpu.optInt("core_count"),
            arch = cpu.optString("arch"),
            clusters = clusters,
        ),
        gpu = GpuInfo(
            vendor = gpu.optString("vendor"),
            renderer = gpu.optString("renderer"),
            glesVersion = gpu.optString("gles_version"),
            vulkan = gpu.optBoolean("vulkan"),
            opencl = gpu.optBoolean("opencl"),
            driverPaths = gpu.optJSONArray("driver_paths")?.let { arr ->
                (0 until arr.length()).map { arr.getString(it) }
            } ?: emptyList(),
        ),
    )
}

fun parseInstances(json: String): List<InstanceUi> {
    val arr = JSONArray(json)
    return (0 until arr.length()).map { i ->
        val obj = arr.getJSONObject(i)
        val config = obj.getJSONObject("config")
        InstanceUi(
            id = config.getString("id"),
            name = config.optString("name"),
            imagePath = config.optString("image_path"),
            rootMode = config.optString("root_mode"),
            hwProfile = config.optString("hw_profile"),
            sharedFolders = config.optJSONArray("shared_folders")?.let { folders ->
                (0 until folders.length()).map { SharedFolder.fromJson(folders.getJSONObject(it)) }
            } ?: emptyList(),
            running = obj.optString("state") == "running",
            kernelPath = config.optString("kernel_path").ifBlank { null },
            kernelSource = config.optString("kernel_source").ifBlank { null },
            kernelSha256 = config.optString("kernel_sha256").ifBlank { null },
            rootImpl = config.optString("root_impl").ifBlank { null },
            bridgeBackend = config.optString("bridge_backend").ifBlank { null },
            playStore = config.optBoolean("play_store", false),
            deviceFingerprint = config.optString("device_fingerprint").ifBlank { null },
        )
    }
}

fun instanceConfigJson(
    name: String,
    imagePath: String,
    rootMode: String,
    hwProfile: String,
    folders: List<SharedFolder>,
    kernelPath: String?,
    kernelSource: String? = null,
    kernelSha256: String? = null,
    rootImpl: String? = null,
    bridgeBackend: String? = null,
    playStore: Boolean = false,
    deviceFingerprint: String? = null,
): String {
    val shared = JSONArray()
    folders.forEach { shared.put(it.toJson()) }
    val obj = JSONObject()
        .put("name", name)
        .put("image_path", imagePath)
        .put("root_mode", rootMode)
        .put("hw_profile", hwProfile)
        .put("shared_folders", shared)
    if (!kernelPath.isNullOrBlank()) {
        obj.put("kernel_path", kernelPath)
        if (!kernelSource.isNullOrBlank()) {
            obj.put("kernel_source", kernelSource)
        }
        if (!kernelSha256.isNullOrBlank()) {
            obj.put("kernel_sha256", kernelSha256)
        }
    }
    if (!rootImpl.isNullOrBlank() && rootImpl != "auto") {
        obj.put("root_impl", rootImpl)
    }
    if (!bridgeBackend.isNullOrBlank() && bridgeBackend != "auto") {
        obj.put("bridge_backend", bridgeBackend)
    }
    if (playStore) {
        obj.put("play_store", true)
        if (!deviceFingerprint.isNullOrBlank()) {
            obj.put("device_fingerprint", deviceFingerprint)
        }
    }
    return obj.toString()
}

fun parseBridge(json: String): BridgeReportUi {
    val root = JSONObject(json)
    val statuses = root.optJSONArray("statuses")?.let { arr ->
        (0 until arr.length()).map { i ->
            val s = arr.getJSONObject(i)
            BridgeStatusUi(
                backend = s.optString("backend"),
                available = s.optBoolean("available", false),
                detail = s.optString("detail"),
            )
        }
    } ?: emptyList()
    return BridgeReportUi(
        selected = root.optString("selected"),
        rootImpl = root.optString("root_impl").ifBlank { null },
        statuses = statuses,
    )
}

fun parseBridgeResponse(json: String): BridgeResponseUi {
    val obj = JSONObject(json)
    return BridgeResponseUi(
        ok = obj.optBoolean("ok", false),
        output = obj.optString("output"),
    )
}

fun bridgeInstallApkJson(path: String): String =
    JSONObject().put("type", "install_apk").put("path", path).toString()

fun bridgeGetGsfIdJson(): String =
    JSONObject().put("type", "get_gsf_id").toString()

fun sharedFoldersJson(folders: List<SharedFolder>): String {
    val arr = JSONArray()
    folders.forEach { arr.put(it.toJson()) }
    return arr.toString()
}
