package com.vibe.container

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ContainerApp : android.app.Application() {
    override fun onCreate() {
        super.onCreate()
        NativeBridge.setDataDir(filesDir.absolutePath)
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme()) {
                HomeScreen()
            }
        }
    }
}

@Composable
fun HomeScreen() {
    val scope = rememberCoroutineScope()
    var hardware by remember { mutableStateOf<HardwareReport?>(null) }
    var instances by remember { mutableStateOf<List<InstanceUi>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var showCreate by remember { mutableStateOf(false) }
    var showRomManager by remember { mutableStateOf(false) }
    var rootAvailable by remember { mutableStateOf(false) }
    var logFor by remember { mutableStateOf<String?>(null) }

    fun refresh() {
        scope.launch {
            try {
                instances = withContext(Dispatchers.IO) {
                    parseInstances(NativeBridge.listInstances())
                }
                if (hardware == null) {
                    hardware = withContext(Dispatchers.IO) {
                        parseHardware(NativeBridge.detectHardware())
                    }
                }
                error = null
            } catch (t: Throwable) {
                error = t.message ?: t.javaClass.simpleName
            }
        }
    }

    fun start(id: String) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) { NativeBridge.startInstance(id) }
                refresh()
            } catch (t: Throwable) {
                error = t.message ?: t.javaClass.simpleName
            }
        }
    }

    fun stop(id: String) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) { NativeBridge.stopInstance(id) }
                refresh()
            } catch (t: Throwable) {
                error = t.message ?: t.javaClass.simpleName
            }
        }
    }

    fun delete(id: String) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) { NativeBridge.deleteInstance(id) }
                refresh()
            } catch (t: Throwable) {
                error = t.message ?: t.javaClass.simpleName
            }
        }
    }

    LaunchedEffect(Unit) {
        refresh()
        rootAvailable = withContext(Dispatchers.IO) { NativeBridge.isRootAvailable() }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Instances Android",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { showRomManager = true }) { Text("ROMs") }
            Button(onClick = { showCreate = true }) { Text("+ Nouvelle") }
        }

        Text(
            "Root (su) : ${if (rootAvailable) "disponible" else "indisponible"}",
            style = MaterialTheme.typography.bodySmall,
        )

        error?.let {
            Text(
                it,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }

        hardware?.let { HardwareCard(it) }

        if (instances.isEmpty()) {
            Text(
                "Aucune instance. Créez-en une pour commencer.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(instances, key = { it.id }) { instance ->
                InstanceRow(
                    instance = instance,
                    onStart = { start(instance.id) },
                    onStop = { stop(instance.id) },
                    onLogs = { logFor = instance.id },
                    onDelete = { delete(instance.id) },
                )
            }
        }
    }

    if (showCreate) {
        CreateInstanceDialog(
            onDismiss = { showCreate = false },
            onCreate = { configJson ->
                showCreate = false
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            NativeBridge.createInstanceFromConfig(configJson)
                        }
                        refresh()
                    } catch (t: Throwable) {
                        error = t.message ?: t.javaClass.simpleName
                    }
                }
            },
        )
    }

    if (showRomManager) {
        RomManagerDialog(
            onSelect = null,
            onDismiss = { showRomManager = false },
        )
    }

    logFor?.let { id ->
        LogConsoleDialog(instanceId = id, onClose = { logFor = null })
    }
}

@Composable
fun HardwareCard(hw: HardwareReport) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("Matériel détecté", style = MaterialTheme.typography.titleMedium)
            Text(
                "SoC : ${hw.soc.vendor.replaceFirstChar { it.uppercase() }} " +
                    "${hw.soc.model} (${hw.soc.boardPlatform.ifEmpty { "n/a" }})",
            )
            Text("CPU : ${hw.cpu.arch}, ${hw.cpu.coreCount} cœurs")
            hw.cpu.clusters.forEach { cluster ->
                Text(
                    "  • Cluster ${cluster.kind} : ${cluster.coreIds.size} cœurs " +
                        "@ ${cluster.maxFreqKhz / 1000} MHz",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Text(
                "GPU : ${hw.gpu.renderer.ifEmpty { hw.gpu.vendor }} — " +
                    "Vulkan ${if (hw.gpu.vulkan) "oui" else "non"}, " +
                    "OpenCL ${if (hw.gpu.opencl) "oui" else "non"}",
            )
            if (hw.gpu.driverPaths.isNotEmpty()) {
                Text("Pilotes :", style = MaterialTheme.typography.bodySmall)
                hw.gpu.driverPaths.forEach { path ->
                    Text("  • $path", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
fun InstanceRow(
    instance: InstanceUi,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onLogs: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    instance.name,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                AssistChip(
                    onClick = {},
                    label = { Text(if (instance.running) "Démarrée" else "Arrêtée") },
                )
            }
            val modeLabel = when (instance.rootMode) {
                "root" -> "Avec root (su)"
                "kernel" -> "Root (Kernel)"
                else -> "Sans root"
            }
            Text(
                "Mode : $modeLabel — Profil : ${instance.hwProfile} — " +
                    "${instance.sharedFolders.size} dossier(s) partagé(s)",
                style = MaterialTheme.typography.bodySmall,
            )
            instance.kernelPath?.let {
                Text(
                    "Kernel : $it",
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (instance.running) {
                    Button(onClick = onStop) { Text("Arrêter") }
                } else {
                    Button(onClick = onStart) { Text("Démarrer") }
                }
                TextButton(onClick = onLogs) { Text("Logs") }
                TextButton(onClick = onDelete) { Text("Supprimer") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateInstanceDialog(
    onDismiss: () -> Unit,
    onCreate: (configJson: String) -> Unit,
) {
    val context = LocalContext.current
    var name by remember { mutableStateOf("") }
    var imagePath by remember { mutableStateOf("") }
    var rootMode by remember { mutableStateOf("non_root") }
    var profile by remember { mutableStateOf("auto") }
    var kernelPath by remember { mutableStateOf<String?>(null) }
    var kernelUrl by remember { mutableStateOf("") }
    val shared = remember { mutableStateListOf<SharedFolder>() }
    var hostPath by remember { mutableStateOf("") }
    var readOnly by remember { mutableStateOf(true) }
    var pickerTarget by remember { mutableStateOf<String?>(null) }
    var kernelBusy by remember { mutableStateOf(false) }
    var kernelError by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nouvelle instance") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Nom") },
                    singleLine = true,
                )

                Text("ROM / image :", style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        imagePath.ifBlank { "Aucun fichier (catalogue ou import local)" },
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    TextButton(onClick = { pickerTarget = "rom" }) { Text("Choisir…") }
                }

                Text("Mode d'exécution :", style = MaterialTheme.typography.bodySmall)
                Row {
                    FilterChip(
                        selected = rootMode == "non_root",
                        onClick = { rootMode = "non_root" },
                        label = { Text("Sans root") },
                        modifier = Modifier.padding(end = 6.dp),
                    )
                    FilterChip(
                        selected = rootMode == "root",
                        onClick = { rootMode = "root" },
                        label = { Text("Root (su)") },
                        modifier = Modifier.padding(end = 6.dp),
                    )
                    FilterChip(
                        selected = rootMode == "kernel",
                        onClick = { rootMode = "kernel" },
                        label = { Text("Root (Kernel)") },
                    )
                }

                if (rootMode == "kernel") {
                    Text(
                        "Image kernel (patchée / fournie / téléchargée) :",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            kernelPath ?: "Aucune (repli sûr : lancement su standard)",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        TextButton(onClick = { pickerTarget = "kernel" }) { Text("Choisir…") }
                        if (kernelPath != null) {
                            TextButton(onClick = { kernelPath = null }) { Text("Retirer") }
                        }
                    }
                    OutlinedTextField(
                        value = kernelUrl,
                        onValueChange = { kernelUrl = it },
                        label = { Text("… ou URL de kernel à télécharger") },
                        singleLine = true,
                        enabled = !kernelBusy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(
                            enabled = kernelUrl.isNotBlank() && !kernelBusy,
                            onClick = {
                                kernelBusy = true
                                kernelError = null
                                scope.launch {
                                    try {
                                        val result = withContext(Dispatchers.IO) {
                                            Downloader.download(kernelUrl.trim(), context.filesDir)
                                        }
                                        kernelPath = result.file.absolutePath
                                    } catch (t: Throwable) {
                                        kernelError = t.message ?: t.javaClass.simpleName
                                    } finally {
                                        kernelBusy = false
                                    }
                                }
                            },
                        ) { Text(if (kernelBusy) "Téléchargement…" else "Télécharger") }
                    }
                    if (kernelBusy) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    kernelError?.let {
                        Text(
                            it,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }

                Text("Profil matériel :", style = MaterialTheme.typography.bodySmall)
                Row {
                    listOf("auto", "tensor", "snapdragon", "generic").forEach { option ->
                        FilterChip(
                            selected = profile == option,
                            onClick = { profile = option },
                            label = { Text(option) },
                            modifier = Modifier.padding(end = 6.dp),
                        )
                    }
                }
                Text(
                    "Dossiers partagés (hôte → /instance/shared/…)",
                    style = MaterialTheme.typography.bodySmall,
                )
                shared.forEachIndexed { index, folder ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${folder.hostPath} → ${folder.guestPath}" +
                                if (folder.readOnly) " (RO)" else " (RW)",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        TextButton(onClick = { shared.removeAt(index) }) { Text("Retirer") }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = hostPath,
                        onValueChange = { hostPath = it },
                        label = { Text("Chemin hôte") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Checkbox(checked = readOnly, onCheckedChange = { readOnly = it })
                    Text("RO")
                    TextButton(onClick = {
                        val trimmed = hostPath.trim().trimEnd('/')
                        if (trimmed.isNotBlank()) {
                            val base = trimmed.substringAfterLast('/')
                            shared.add(
                                SharedFolder(
                                    hostPath = trimmed,
                                    guestPath = "/instance/shared/$base",
                                    readOnly = readOnly,
                                ),
                            )
                            hostPath = ""
                        }
                    }) { Text("Ajouter") }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && imagePath.isNotBlank(),
                onClick = {
                    onCreate(
                        instanceConfigJson(
                            name = name.trim(),
                            imagePath = imagePath,
                            rootMode = rootMode,
                            hwProfile = profile,
                            folders = shared.toList(),
                            kernelPath = kernelPath,
                        ),
                    )
                },
            ) { Text("Créer") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Annuler") }
        },
    )

    pickerTarget?.let { target ->
        RomManagerDialog(
            onSelect = { file ->
                if (target == "rom") imagePath = file.absolutePath else kernelPath = file.absolutePath
            },
            onDismiss = { pickerTarget = null },
        )
    }
}

/**
 * Catalogue / gestionnaire de téléchargement : sources URL configurables,
 * téléchargement avec progression + SHA-256, stockage dans <filesDir>/roms/.
 * Si [onSelect] est non nul, la boîte sert aussi de sélecteur de fichier
 * (import manuel ou fichier téléchargé).
 */
@Composable
fun RomManagerDialog(
    onSelect: ((File) -> Unit)?,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val filesDir = remember { context.filesDir }
    var sources by remember { mutableStateOf(Downloader.loadCatalog(filesDir)) }
    var downloaded by remember { mutableStateOf(Downloader.listDownloaded(filesDir)) }
    var sourceName by remember { mutableStateOf("") }
    var sourceUrl by remember { mutableStateOf("") }
    var busyUrl by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf(0f) }
    var message by remember { mutableStateOf<String?>(null) }
    var sha by remember { mutableStateOf<String?>(null) }

    fun persist() {
        Downloader.saveCatalog(filesDir, sources)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("ROMs — catalogue & téléchargements") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Sources (URL configurables) :", style = MaterialTheme.typography.bodySmall)
                if (sources.isEmpty()) {
                    Text(
                        "Aucune source. Ajoutez l'URL de vos images (ROM / rootfs / kernel).",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                LazyColumn(modifier = Modifier.heightIn(max = 150.dp)) {
                    items(sources.size) { index ->
                        val source = sources[index]
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(source.name, style = MaterialTheme.typography.bodySmall)
                                Text(
                                    source.url,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            TextButton(
                                enabled = busyUrl == null,
                                onClick = {
                                    busyUrl = source.url
                                    message = null
                                    sha = null
                                    progress = 0f
                                    scope.launch {
                                        try {
                                            val result = withContext(Dispatchers.IO) {
                                                Downloader.download(
                                                    source.url,
                                                    filesDir,
                                                ) { done, total ->
                                                    if (total > 0) {
                                                        progress = done.toFloat() / total
                                                    }
                                                }
                                            }
                                            downloaded = Downloader.listDownloaded(filesDir)
                                            sha = result.sha256
                                            message = "OK : ${result.file.name} (SHA-256 vérifié)"
                                        } catch (t: Throwable) {
                                            message = "Échec : ${t.message ?: t.javaClass.simpleName}"
                                        } finally {
                                            busyUrl = null
                                        }
                                    }
                                },
                            ) { Text(if (busyUrl == source.url) "…" else "Télécharger") }
                            TextButton(onClick = {
                                sources = sources.filterIndexed { i, _ -> i != index }
                                persist()
                            }) { Text("✕") }
                        }
                    }
                }
                if (busyUrl != null) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = sourceName,
                        onValueChange = { sourceName = it },
                        label = { Text("Nom") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    OutlinedTextField(
                        value = sourceUrl,
                        onValueChange = { sourceUrl = it },
                        label = { Text("URL") },
                        singleLine = true,
                        modifier = Modifier.weight(2f),
                    )
                    TextButton(onClick = {
                        val url = sourceUrl.trim()
                        if (url.startsWith("http")) {
                            sources = sources + RomSource(
                                sourceName.trim().ifBlank { url.substringAfterLast('/') },
                                url,
                            )
                            persist()
                            sourceName = ""
                            sourceUrl = ""
                        }
                    }) { Text("Ajouter") }
                }

                message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                sha?.let {
                    Text(
                        "SHA-256 : ${it.take(16)}…",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }

                Text("Fichiers dans <filesDir>/roms :", style = MaterialTheme.typography.bodySmall)
                if (downloaded.isEmpty()) {
                    Text("Aucun fichier.", style = MaterialTheme.typography.bodySmall)
                }
                LazyColumn(modifier = Modifier.heightIn(max = 180.dp)) {
                    items(downloaded) { file ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "${file.name} (${file.length() / (1024 * 1024)} Mo)",
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (onSelect != null) {
                                TextButton(onClick = {
                                    onSelect(file)
                                    onDismiss()
                                }) { Text("Choisir") }
                            }
                            TextButton(onClick = {
                                Downloader.deleteDownloaded(filesDir, file)
                                downloaded = Downloader.listDownloaded(filesDir)
                            }) { Text("Supprimer") }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Fermer") }
        },
    )
}

@Composable
fun LogConsoleDialog(instanceId: String, onClose: () -> Unit) {
    val lines = remember { mutableStateListOf<String>() }
    LaunchedEffect(instanceId) {
        while (true) {
            val chunk = withContext(Dispatchers.IO) {
                NativeBridge.pollLogs(instanceId, 200)
            }
            if (chunk.isNotEmpty()) {
                lines.addAll(chunk.split('\n'))
                if (lines.size > 2000) {
                    lines.subList(0, lines.size - 2000).clear()
                }
            }
            delay(300)
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Logs — $instanceId") },
        text = {
            LazyColumn(modifier = Modifier.heightIn(max = 400.dp)) {
                items(lines.size) { index ->
                    Text(lines[index], style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onClose) { Text("Fermer") }
        },
    )
}
