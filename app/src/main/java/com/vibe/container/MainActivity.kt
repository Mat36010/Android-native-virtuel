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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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

    LaunchedEffect(Unit) { refresh() }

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
            Button(onClick = { showCreate = true }) { Text("+ Nouvelle") }
        }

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
            onCreate = { name, imagePath, rootMode, profile, sharedJson ->
                showCreate = false
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            NativeBridge.createInstance(name, imagePath, rootMode, profile, sharedJson)
                        }
                        refresh()
                    } catch (t: Throwable) {
                        error = t.message ?: t.javaClass.simpleName
                    }
                }
            },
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
            Text(
                "Mode : ${if (instance.rootMode == "root") "Avec root" else "Sans root"} — " +
                    "Profil : ${instance.hwProfile} — " +
                    "${instance.sharedFolders.size} dossier(s) partagé(s)",
                style = MaterialTheme.typography.bodySmall,
            )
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
    onCreate: (name: String, imagePath: String, rootMode: String, hwProfile: String, sharedJson: String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var imagePath by remember { mutableStateOf("") }
    var rootMode by remember { mutableStateOf(false) }
    var profile by remember { mutableStateOf("auto") }
    val shared = remember { mutableStateListOf<SharedFolder>() }
    var hostPath by remember { mutableStateOf("") }
    var readOnly by remember { mutableStateOf(true) }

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
                OutlinedTextField(
                    value = imagePath,
                    onValueChange = { imagePath = it },
                    label = { Text("Chemin image / ROM") },
                    singleLine = true,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Mode : ")
                    Spacer(Modifier.width(8.dp))
                    FilterChip(
                        selected = !rootMode,
                        onClick = { rootMode = false },
                        label = { Text("Sans root") },
                    )
                    Spacer(Modifier.width(8.dp))
                    FilterChip(
                        selected = rootMode,
                        onClick = { rootMode = true },
                        label = { Text("Avec root") },
                    )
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
                        name.trim(),
                        imagePath.trim(),
                        if (rootMode) "root" else "non_root",
                        profile,
                        sharedFoldersJson(shared.toList()),
                    )
                },
            ) { Text("Créer") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Annuler") }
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
