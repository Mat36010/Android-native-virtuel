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

/**
 * Gestionnaire de téléchargement de ROMs / images kernel.
 * - URL de source configurable (catalogue persistant dans <filesDir>/roms/catalog.json)
 * - Téléchargement en .part puis renommage atomique + vérification d'intégrité SHA-256
 * - Stockage dans <filesDir>/roms/
 */
object Downloader {

    fun romsDir(filesDir: File): File = File(filesDir, "roms")

    fun catalogFile(filesDir: File): File = File(romsDir(filesDir), "catalog.json")

    fun listDownloaded(filesDir: File): List<File> =
        romsDir(filesDir).listFiles { f -> f.isFile && !f.name.endsWith(".part") }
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

    fun deleteDownloaded(filesDir: File, file: File): Boolean {
        if (!file.exists()) return false
        val canonical = file.canonicalPath
        if (!canonical.startsWith(romsDir(filesDir).canonicalPath)) return false
        return file.delete()
    }

    fun download(
        url: String,
        filesDir: File,
        fileName: String? = null,
        onProgress: (bytesDone: Long, bytesTotal: Long) -> Unit = { _, _ -> },
    ): DownloadResult {
        val cleanUrl = url.trim()
        require(cleanUrl.startsWith("http://") || cleanUrl.startsWith("https://")) {
            "URL invalide (http/https attendu)"
        }
        val dir = romsDir(filesDir)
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
