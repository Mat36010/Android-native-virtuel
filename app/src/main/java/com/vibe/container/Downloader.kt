package com.vibe.container

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class RomSource(
    val name: String,
    val url: String,
)

data class DownloadResult(
    val file: File,
    val sha256: String,
)

/** Destination de téléchargement/import : ROMs (rootfs/images) ou kernels. */
enum class DownloadKind(val dirName: String) {
    Rom("roms"),
    Kernel("kernels"),
}

/**
 * Catalogue de sources officielles (liens de référence, liens directs à
 * coller depuis ces pages officielles).
 */
object RomCatalog {
    const val AOSP_PAGE = "https://developer.android.com/topic/generic-system-image/releases"
    const val AOSP_TEMPLATE = "https://dl.google.com/developers/android/<release>/images/gsi/<fichier>.zip"
    const val LINEAGE_PAGE = "https://download.lineageos.org"
    const val LINEAGE_TEMPLATE = "https://mirror.lineageos.org/full/<appareil>/<fichier>.zip"
}

/** SHA-256 officiel r\u00e9cup\u00e9r\u00e9 automatiquement pour une URL de t\u00e9l\u00e9chargement. */
data class AutoSha256(
    val sha256: String,
    val origin: String,
)

/**
 * R\u00e9solution automatique du SHA-256 officiel d'un fichier \u00e0 t\u00e9l\u00e9charger :
 * - Images GSI Google (`dl.google.com/developers/android`) : le SHA-256 est
 *   publi\u00e9 sur la page officielle des GSI releases et le nom de fichier GSI
 *   contient les 8 premiers caract\u00e8res hexad\u00e9cimaux de son empreinte, ce qui
 *   permet une correspondance fiable (GMS / non-GMS d\u00e9partag\u00e9s par le nom).
 * - LineageOS (`mirror.*.lineageos.org/full/<appareil>/<fichier>`) : l'API
 *   publique v2 expose `filename` + `sha256` par appareil.
 * - Repli g\u00e9n\u00e9rique : fichiers voisins `<url>.sha256` / `<url>.sha256sum`.
 * Toute erreur r\u00e9seau ou de parsing renvoie null (saisie manuelle possible).
 */
object ShaResolver {

    private const val USER_AGENT = "Mozilla/5.0 (Linux; Android 13) VortexDroid"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000

    private val HEX_64 = Regex("[0-9a-fA-F]{64}")
    private val GSI_FRAGMENT = Regex("-([0-9a-f]{8})\\.zip$")
    private val FULL_DEVICE = Regex("/full/([^/]+)/")

    fun resolve(url: String): AutoSha256? {
        val target = url.trim()
        if (target.isBlank()) return null
        return when {
            target.contains("dl.google.com/developers/android") -> fromAospGsiPage(target)
            target.contains("lineageos.org") -> fromLineageApi(target) ?: fromSidecar(target)
            else -> fromSidecar(target)
        }
    }

    private fun fromAospGsiPage(url: String): AutoSha256? {
        val fragment = GSI_FRAGMENT.find(url)?.groupValues?.get(1)?.lowercase() ?: return null
        val page = httpGet(RomCatalog.AOSP_PAGE) ?: return null
        val wantGms = url.substringAfterLast('/').contains("gms", ignoreCase = true)
        val sha = pickChecksum(page, fragment, wantGms) ?: return null
        return AutoSha256(sha, "page GSI officielle Google")
    }

    private fun pickChecksum(page: String, fragment: String, wantGms: Boolean): String? {
        val lower = page.lowercase()
        val candidates = HEX_64.findAll(lower)
            .map { it.value }
            .filter { it.startsWith(fragment) }
            .distinct()
            .toList()
        if (candidates.isEmpty()) return null
        if (candidates.size == 1) return candidates[0]
        return candidates.firstOrNull { sha ->
            val idx = lower.indexOf(sha)
            if (idx < 0) {
                false
            } else {
                val context = lower.substring(0.coerceAtLeast(idx - 300), idx)
                context.contains("gms") == wantGms
            }
        } ?: candidates.first()
    }

    private fun fromLineageApi(url: String): AutoSha256? {
        val fileName = url.substringAfterLast('/').substringBefore('?')
        if (fileName.isBlank() || !fileName.contains('.')) return null
        val device = FULL_DEVICE.find(url)?.groupValues?.get(1) ?: return null
        val body = httpGet(
            "https://download.lineageos.org/api/v2/devices/$device/builds",
        ) ?: return null
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val array = when {
            json.has("response") -> json.optJSONArray("response")
            json.optJSONObject("data")?.has("response") == true ->
                json.optJSONObject("data")!!.optJSONArray("response")
            else -> null
        } ?: return null
        var latest: String? = null
        for (i in 0 until array.length()) {
            val entry = array.optJSONObject(i) ?: continue
            val sha = entry.optString("sha256", "").lowercase()
            if (!Regex("^[0-9a-f]{64}$").matches(sha)) continue
            if (entry.optString("filename", "").equals(fileName, ignoreCase = true)) {
                return AutoSha256(sha, "API LineageOS ($device)")
            }
            if (latest == null) latest = sha
        }
        return latest?.let { AutoSha256(it, "API LineageOS ($device, dernier build)") }
    }

    private fun fromSidecar(url: String): AutoSha256? {
        val name = url.substringAfterLast('/').substringBefore('?')
        for (suffix in listOf(".sha256", ".sha256sum", ".SHA256SUM")) {
            val body = httpGet(url + suffix) ?: continue
            val lines = body.lines().filter { it.isNotBlank() }
            val matching = lines.filter { it.contains(name, ignoreCase = true) }
            for (line in if (matching.isNotEmpty()) matching else lines) {
                val match = HEX_64.find(line) ?: continue
                return AutoSha256(match.value.lowercase(), "fichier ${suffix.removePrefix(".")}")
            }
        }
        return null
    }

    private fun httpGet(url: String): String? {
        return runCatching {
            var connection: HttpURLConnection? = null
            try {
                connection = URL(url).openConnection() as HttpURLConnection
                connection.connectTimeout = CONNECT_TIMEOUT_MS
                connection.readTimeout = READ_TIMEOUT_MS
                connection.instanceFollowRedirects = true
                connection.setRequestProperty("User-Agent", USER_AGENT)
                connection.setRequestProperty("Accept", "*/*")
                if (connection.responseCode !in 200..299) {
                    null
                } else {
                    connection.inputStream.bufferedReader().use { it.readText() }
                }
            } finally {
                connection?.disconnect()
            }
        }.getOrNull()
    }
}

/**
 * Gestionnaire de téléchargement de ROMs / images kernel.
 * - Sources du catalogue (Google AOSP, LineageOS) ou URL personnalisée
 * - Import de fichiers locaux depuis le sélecteur système
 * - Téléchargement en .part puis renommage atomique + vérification SHA-256 (optionnelle)
 * - Stockage dans <filesDir>/roms/ et <filesDir>/kernels/
 */
object Downloader {

    fun romsDir(filesDir: File): File = File(filesDir, "roms")

    fun kernelsDir(filesDir: File): File = File(filesDir, "kernels")

    fun dirFor(filesDir: File, kind: DownloadKind): File = when (kind) {
        DownloadKind.Rom -> romsDir(filesDir)
        DownloadKind.Kernel -> kernelsDir(filesDir)
    }

    /** Dossier partagé hôte <-> instance (pont : push fichiers / APK). */
    fun sharedDir(filesDir: File): File = File(filesDir, "shared")

    fun catalogFile(filesDir: File): File = File(romsDir(filesDir), "catalog.json")

    fun listDownloaded(filesDir: File, kind: DownloadKind): List<File> =
        dirFor(filesDir, kind).listFiles { f -> f.isFile && !f.name.endsWith(".part") }
            ?.sortedBy { it.name } ?: emptyList()

    fun loadCatalog(filesDir: File): List<RomSource> {
        val file = catalogFile(filesDir)
        if (!file.exists()) return emptyList()
        return try {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val url = o.optString("url")
                if (url.isBlank()) null else RomSource(o.optString("name", url), url)
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveCatalog(filesDir: File, sources: List<RomSource>) {
        romsDir(filesDir).mkdirs()
        val arr = JSONArray()
        sources.forEach { arr.put(JSONObject().put("name", it.name).put("url", it.url)) }
        catalogFile(filesDir).writeText(arr.toString())
    }

    fun deleteDownloaded(filesDir: File, kind: DownloadKind, file: File): Boolean {
        if (!file.exists()) return false
        val canonical = file.canonicalPath
        if (!canonical.startsWith(dirFor(filesDir, kind).canonicalPath)) return false
        return file.delete()
    }

    /** Importe un fichier local (stream du sélecteur système) dans le
     *  répertoire correspondant à [kind], sans le déplacer de son origine. */
    fun importLocal(
        filesDir: File,
        kind: DownloadKind,
        input: java.io.InputStream,
        displayName: String,
    ): File = importToDir(filesDir, dirFor(filesDir, kind), input, displayName)

    /** Importe un flux dans un dossier arbitraire de `<filesDir>` (shared, etc.). */
    fun importToDir(
        filesDir: File,
        dir: File,
        input: java.io.InputStream,
        displayName: String,
    ): File {
        dir.mkdirs()
        val safeName = displayName.substringAfterLast('/').ifBlank {
            "import-${System.currentTimeMillis()}"
        }
        val dest = File(dir, safeName)
        input.use { src -> dest.outputStream().use { out -> src.copyTo(out) } }
        return dest
    }

    /** Télécharge puis, si [expectedSha256] est fourni, vérifie l'intégrité. */
    fun downloadAndVerify(
        url: String,
        filesDir: File,
        kind: DownloadKind,
        expectedSha256: String = "",
        fileName: String? = null,
        onProgress: (bytesDone: Long, bytesTotal: Long) -> Unit = { _, _ -> },
    ): DownloadResult {
        val result = download(url, filesDir, kind, fileName, onProgress)
        val expected = expectedSha256.trim().lowercase()
        if (expected.isNotEmpty() && !expected.equals(result.sha256, ignoreCase = true)) {
            result.file.delete()
            throw java.io.IOException(
                "SHA-256 invalide: attendu $expected, obtenu ${result.sha256}",
            )
        }
        return result
    }

    fun download(
        url: String,
        filesDir: File,
        kind: DownloadKind,
        fileName: String? = null,
        onProgress: (bytesDone: Long, bytesTotal: Long) -> Unit = { _, _ -> },
    ): DownloadResult {
        val cleanUrl = url.trim()
        require(cleanUrl.startsWith("http://") || cleanUrl.startsWith("https://")) {
            "URL invalide (http/https attendu)"
        }
        val dir = dirFor(filesDir, kind)
        dir.mkdirs()
        val name = (fileName ?: cleanUrl.substringAfterLast('/').substringBefore('?'))
            .ifBlank { "rom-${System.currentTimeMillis()}" }
        val tmp = File(dir, "$name.part")
        val conn = URL(cleanUrl).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 60_000
            conn.instanceFollowRedirects = true
            conn.connect()
            if (conn.responseCode !in 200..299) {
                throw java.io.IOException("HTTP ${conn.responseCode} pour $cleanUrl")
            }
            val total = conn.contentLengthLong
            val digest = MessageDigest.getInstance("SHA-256")
            var done = 0L
            conn.inputStream.use { input ->
                tmp.outputStream().use { out ->
                    val buffer = ByteArray(1 shl 16)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        done += read
                        onProgress(done, total)
                    }
                }
            }
            if (total > 0 && done != total) {
                throw java.io.IOException("Téléchargement incomplet: $done / $total octets")
            }
            val hex = digest.digest().joinToString("") { "%02x".format(it) }
            val dest = File(dir, name)
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            return DownloadResult(dest, hex)
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        } finally {
            conn.disconnect()
        }
    }

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
