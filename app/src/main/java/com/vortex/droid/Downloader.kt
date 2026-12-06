package com.vortex.droid

import org.json.JSONArray
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class RomSource(
    val name: String,
    val url: String,
)

/** Version prédéfinie du catalogue : libellé affiché, URL directe (ou
 *  gabarit contenant des champs <appareil>/<date>) et empreinte SHA-256
 *  officielle (vide = vérification manuelle optionnelle). */
data class RomRelease(
    val label: String,
    val url: String,
    val sha256: String,
    val page: String,
)

data class DownloadResult(
    val file: File,
    val sha256: String,
)

/** Etat UI d'un telechargement (ou import) de fichier. */
sealed interface DownloadState {
    data object Idle : DownloadState
    data class Downloading(
        val progress: Float,
        val bytesDone: Long,
        val bytesTotal: Long,
    ) : DownloadState
    data class Success(val file: File, val sha256: String) : DownloadState
    data class Error(val message: String) : DownloadState
}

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

    /** Version d'Android (15 QPR2) : GSI GMS (Play Store intégré). */
    const val AOSP_15_QPR2_GMS_URL =
        "https://dl.google.com/developers/android/vic/images/gsi/gsi_gms_arm64-exp-BP11.241210.004-12926906-3af5521f.zip"
    const val AOSP_15_QPR2_GMS_SHA =
        "3af5521f160537f88d2d5fab33e119eb4c32f8185ef788e7fffc1fa0e3713ec9"

    /** Version d'Android (15 QPR2) : GSI AOSP pur. */
    const val AOSP_15_QPR2_URL =
        "https://dl.google.com/developers/android/vic/images/gsi/aosp_arm64-exp-BP11.241210.004-12926906-ac28fd4c.zip"
    const val AOSP_15_QPR2_SHA =
        "ac28fd4c189d1521c56b542a6391190f55d7059d8ebbc98d0eb817b058c76137"

    /** Version d'Android 16 (baklava) : GSI GMS (Play Store intégré). */
    const val AOSP_16_GMS_URL =
        "https://dl.google.com/developers/android/baklava/images/gsi/gsi_gms_arm64-exp-BP2A.250605.031.A3-13578795-38e52cb0.zip"
    const val AOSP_16_GMS_SHA =
        "38e52cb0a3331a5ee0c653a4da2401ce74598a955acbd00aa85b6326036154c5"

    /** Version d'Android 16 (baklava) : GSI AOSP pur. */
    const val AOSP_16_URL =
        "https://dl.google.com/developers/android/baklava/images/gsi/aosp_arm64-exp-BP2A.250605.031.A3-13578795-82277143.zip"
    const val AOSP_16_SHA =
        "8227714351abe504eb27920d0e95c1b672722d2b7c9c9610dad2aee768624add"

    /** Version d'Android 17 QPR3 (bêta) : GSI GMS. */
    const val AOSP_17_QPR3_GMS_URL =
        "https://dl.google.com/developers/android/cinnamonbun/images/gsi/gsi_gms_arm64-exp-DP11.261109.008-17035420-b08ce6a3.zip"
    const val AOSP_17_QPR3_GMS_SHA =
        "b08ce6a3fd9ff0285f4d0cd59777bb211336d80be243ef284f94d6b5be5bcfa8"

    /** Version d'Android 17 QPR3 (bêta) : GSI AOSP pur. */
    const val AOSP_17_QPR3_URL =
        "https://dl.google.com/developers/android/cinnamonbun/images/gsi/aosp_arm64-exp-DP11.261109.008-17035420-a06d64a4.zip"
    const val AOSP_17_QPR3_SHA =
        "a06d64a4e534c4d73c8efeeb06e03d90dfbbde991fc26ec9fb429c88da44a7b9"

    /** Gabarits LineageOS : les builds étant propres à chaque appareil,
     *  l'URL contient les champs <appareil> et <date> à remplacer. */
    const val LINEAGE_22_1_TEMPLATE =
        "https://mirror.lineageos.org/full/<appareil>/lineage-22.1-<date>-signed.zip"
    const val LINEAGE_21_TEMPLATE =
        "https://mirror.lineageos.org/full/<appareil>/lineage-21.0-<date>-signed.zip"

    /** Versions AOSP prédéfinies (URL directe + SHA-256 officiel). */
    val AOSP_RELEASES: List<RomRelease> = listOf(
        RomRelease("Android 15 QPR2 (GMS)", AOSP_15_QPR2_GMS_URL, AOSP_15_QPR2_GMS_SHA, AOSP_PAGE),
        RomRelease("Android 15 QPR2", AOSP_15_QPR2_URL, AOSP_15_QPR2_SHA, AOSP_PAGE),
        RomRelease("Android 16 (GMS)", AOSP_16_GMS_URL, AOSP_16_GMS_SHA, AOSP_PAGE),
        RomRelease("Android 16", AOSP_16_URL, AOSP_16_SHA, AOSP_PAGE),
        RomRelease("Android 17 QPR3 bêta (GMS)", AOSP_17_QPR3_GMS_URL, AOSP_17_QPR3_GMS_SHA, AOSP_PAGE),
        RomRelease("Android 17 QPR3 bêta", AOSP_17_QPR3_URL, AOSP_17_QPR3_SHA, AOSP_PAGE),
    )

    /** Versions LineageOS prédéfinies (gabarits par appareil). */
    val LINEAGE_RELEASES: List<RomRelease> = listOf(
        RomRelease("LineageOS 22.1", LINEAGE_22_1_TEMPLATE, "", LINEAGE_PAGE),
        RomRelease("LineageOS 21.0", LINEAGE_21_TEMPLATE, "", LINEAGE_PAGE),
    )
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
    suspend fun downloadAndVerify(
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

    suspend fun download(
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
        var currentUrl = cleanUrl
        var conn = URL(cleanUrl).openConnection() as HttpURLConnection
        try {
            var redirects = 0
            while (true) {
                conn.connectTimeout = 15_000
                conn.readTimeout = 60_000
                conn.instanceFollowRedirects = false
                try {
                    conn.connect()
                } catch (e: java.net.SocketException) {
                    throw java.io.IOException(
                        "Connexion impossible (permission INTERNET manquante ou reseau bloqu\u00e9) : ${e.message}",
                        e,
                    )
                } catch (e: java.net.UnknownHostException) {
                    throw java.io.IOException("H\u00f4te inconnu : ${conn.url.host}", e)
                } catch (e: java.net.SocketTimeoutException) {
                    throw java.io.IOException("D\u00e9lai d\u00e9pass\u00e9 : ${conn.url.host}", e)
                }
                if (conn.responseCode in 300..399) {
                    val location = conn.getHeaderField("Location")
                    if (location.isNullOrBlank() || redirects >= 5) {
                        throw java.io.IOException(
                            "Redirection invalide (HTTP ${conn.responseCode}) : ${conn.url.host}",
                        )
                    }
                    val next = URL(URL(currentUrl), location).toString()
                    conn.disconnect()
                    currentUrl = next
                    conn = URL(next).openConnection() as HttpURLConnection
                    redirects++
                    continue
                }
                break
            }
            if (conn.responseCode !in 200..299) {
                throw java.io.IOException(
                    "HTTP ${conn.responseCode} (${conn.responseMessage}) : ${conn.url.host}",
                )
            }
            val total = conn.contentLengthLong
            val digest = MessageDigest.getInstance("SHA-256")
            var done = 0L
            conn.inputStream.use { input ->
                tmp.outputStream().use { out ->
                    val buffer = ByteArray(1 shl 16)
                    while (true) {
                        coroutineContext.ensureActive()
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
