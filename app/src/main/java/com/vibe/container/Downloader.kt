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
