package com.vibe.container

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vibe.container.ui.AppTheme
import com.vibe.container.ui.StatusOk
import com.vibe.container.ui.StatusOff
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val AppCardShape = RoundedCornerShape(24.dp)

private enum class AppTab(val label: String, val icon: ImageVector) {
    Accueil("Accueil", Icons.Filled.Home),
    Fichiers("ROMs & Kernels", Icons.Filled.Download),
    Console("Console", Icons.Filled.Terminal),
}

class ContainerApp : android.app.Application() {
    override fun attachBaseContext(base: android.content.Context) {
        super.attachBaseContext(base)
        BootLog.init(this)
        CrashRecorder.install(this)
        BootLog.record("intercepteur de plantages installé")
    }

    override fun onCreate() {
        super.onCreate()
        BootLog.record("Application.onCreate")
        runCatching {
            NativeBridge.setDataDir(filesDir.absolutePath)
            BootLog.record("NativeBridge.setDataDir OK (${filesDir.absolutePath})")
        }.onFailure {
            BootLog.record("ERREUR NativeBridge.setDataDir: ${it.message ?: it.javaClass.simpleName}")
        }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        BootLog.record("MainActivity.onCreate")
        super.onCreate(savedInstanceState)
        setContent {
            HomeRoot()
        }
        BootLog.record("HomeRoot composé")
    }

    override fun onResume() {
        super.onResume()
        BootLog.record("MainActivity.onResume")
    }

    override fun onPause() {
        BootLog.record("MainActivity.onPause (TO_BACK si geste recents)")
        super.onPause()
    }

    override fun onStop() {
        BootLog.record("MainActivity.onStop")
        super.onStop()
    }

    override fun onRestart() {
        super.onRestart()
        BootLog.record("MainActivity.onRestart")
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        BootLog.record(if (hasFocus) "MainActivity.focus acquis" else "MainActivity.focus perdu")
    }
}

/** Thème Noir AMOLED par défaut, bascule instantanée vers le Mode Clair. */
@Composable
fun HomeRoot() {
    var darkMode by remember { mutableStateOf(true) }
    val context = LocalContext.current
    var crashReport by remember {
        mutableStateOf(runCatching { CrashRecorder.pendingReport(context) }.getOrNull())
    }
    if (crashReport != null) {
        runCatching {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText("vortexdroid-crash", crashReport))
            BootLog.record("rapport de crash copie automatiquement dans le presse-papiers")
        }
    }
    AppTheme(darkTheme = darkMode) {
        HomeScreen(
            darkMode = darkMode,
            onToggleTheme = { darkMode = !darkMode },
        )
        crashReport?.let { report ->
            CrashReportDialog(
                report = report,
                alreadyCopied = true,
                onDismiss = {
                    CrashRecorder.clear(context)
                    crashReport = null
                },
            )
        }
    }
}

/**
 * Vue de diagnostic ouverte immediatement au lancement si un plantage a ete
 * intercepte : stack trace persistee + buffer de demarrage (BootLog),
 * consultables a nouveau dans l'onglet Console (bouton Diagnostic).
 */
@Composable
fun CrashReportDialog(report: String, alreadyCopied: Boolean, onDismiss: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Diagnostic — erreur au démarrage") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    if (alreadyCopied) {
                        "Le rapport complet est déjà copié dans le presse-papiers — " +
                            "colle-le tel quel pour le signaler."
                    } else {
                        "L'application a été relancée après un plantage. " +
                            "Stack trace et événements de démarrage :"
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    report,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.error,
                )
                Text(
                    "Buffer de démarrage :",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    BootLog.snapshot().joinToString("\n"),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                clipboard.setText(AnnotatedString(report))
            }) { Text("Copier") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Effacer et continuer") }
        },
    )
}

@Composable
fun HomeScreen(darkMode: Boolean, onToggleTheme: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var tab by remember { mutableStateOf(0) }
    var hardware by remember { mutableStateOf<HardwareReport?>(null) }
    var instances by remember { mutableStateOf<List<InstanceUi>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var showCreate by remember { mutableStateOf(false) }
    var rootAvailable by remember { mutableStateOf(false) }
    var consoleInstance by remember { mutableStateOf<String?>(null) }
    var bridge by remember { mutableStateOf<BridgeReportUi?>(null) }
    var apkFor by remember { mutableStateOf<String?>(null) }
    var gsfFor by remember { mutableStateOf<String?>(null) }
    var showVersion by remember { mutableStateOf(false) }

    val apkLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri ->
        val id = apkFor
        apkFor = null
        if (uri != null && id != null) {
            scope.launch {
                try {
                    val apkPath = withContext(Dispatchers.IO) {
                        val input = context.contentResolver.openInputStream(uri)
                            ?: throw java.io.IOException("APK illisible : $uri")
                        val name = uri.lastPathSegment
                            ?: "app-${System.currentTimeMillis()}.apk"
                        Downloader.importToDir(
                            context.filesDir,
                            Downloader.sharedDir(context.filesDir),
                            input,
                            name,
                        )
                    }.absolutePath
                    val response = withContext(Dispatchers.IO) {
                        parseBridgeResponse(
                            NativeBridge.bridgeSend(id, bridgeInstallApkJson(apkPath)),
                        )
                    }
                    if (response.ok) {
                        message = "APK transmis au pont : $apkPath"
                        error = null
                    } else {
                        error = "[bridge] installation APK : ${response.output}"
                    }
                } catch (t: Throwable) {
                    error = "[bridge] APK : ${t.message ?: t.javaClass.simpleName}"
                }
            }
        }
    }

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
                if (consoleInstance == id) consoleInstance = null
                refresh()
            } catch (t: Throwable) {
                error = t.message ?: t.javaClass.simpleName
            }
        }
    }

    LaunchedEffect(Unit) {
        refresh()
        rootAvailable = withContext(Dispatchers.IO) { NativeBridge.isRootAvailable() }
        bridge = runCatching {
            withContext(Dispatchers.IO) { parseBridge(NativeBridge.detectBridge()) }
        }.getOrNull()
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                AppTab.entries.forEach { entry ->
                    NavigationBarItem(
                        selected = tab == entry.ordinal,
                        onClick = { tab = entry.ordinal },
                        icon = { Icon(entry.icon, contentDescription = entry.label) },
                        label = { Text(entry.label) },
                    )
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            AppHeader(
                version = BuildConfig.VERSION_NAME,
                rootAvailable = rootAvailable,
                darkMode = darkMode,
                onToggleTheme = onToggleTheme,
                onVersionClick = { showVersion = true },
            )
            Box(modifier = Modifier.fillMaxSize()) {
                when (tab) {
                    0 -> HomeTab(
                        hardware = hardware,
                        instances = instances,
                        error = error,
                        message = message,
                        bridge = bridge,
                        onStart = { id -> start(id) },
                        onStop = { id -> stop(id) },
                        onLogs = { id ->
                            consoleInstance = id
                            tab = 2
                        },
                        onDelete = { id -> delete(id) },
                        onCreate = {
                            BootLog.record("clic: bouton Nouvelle instance")
                            showCreate = true
                        },
                        onInstallApk = { id ->
                            apkFor = id
                            apkLauncher.launch("*/*")
                        },
                        onGsf = { id -> gsfFor = id },
                    )
                    1 -> RomsTab()
                    else -> ConsoleTab(
                        instances = instances,
                        selectedId = consoleInstance,
                        onSelect = { consoleInstance = it },
                    )
                }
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
                        BootLog.record("cr\u00e9ation instance: appel JNI createInstanceFromConfig")
                        withContext(Dispatchers.IO) {
                            NativeBridge.createInstanceFromConfig(configJson)
                        }
                        BootLog.record("cr\u00e9ation instance: OK")
                        refresh()
                    } catch (t: Throwable) {
                        BootLog.record("ERREUR cr\u00e9ation instance: ${t.javaClass.simpleName}: ${t.message}")
                        error = t.message ?: t.javaClass.simpleName
                    }
                }
            },
        )
    }

    gsfFor?.let { id ->
        DeviceRegistrationDialog(
            instanceId = id,
            onDismiss = { gsfFor = null },
        )
    }

    if (showVersion) {
        VersionNotesDialog(onDismiss = { showVersion = false })
    }
}

@Composable
fun AppHeader(
    version: String,
    rootAvailable: Boolean,
    darkMode: Boolean,
    onToggleTheme: () -> Unit,
    onVersionClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 20.dp, vertical = 12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                "VortexDroid",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            IconButton(onClick = onToggleTheme) {
                Icon(
                    if (darkMode) Icons.Filled.LightMode else Icons.Filled.DarkMode,
                    contentDescription = if (darkMode) "Mode clair" else "Mode sombre",
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
            Text(
                version,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier
                    .clickable(onClick = onVersionClick)
                    .background(
                        MaterialTheme.colorScheme.primaryContainer,
                        RoundedCornerShape(50),
                    )
                    .padding(horizontal = 10.dp, vertical = 3.dp),
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(top = 6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(if (rootAvailable) StatusOk else StatusOff),
            )
            Text(
                "Root (su) : ${if (rootAvailable) "disponible" else "indisponible"}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun HomeTab(
    hardware: HardwareReport?,
    instances: List<InstanceUi>,
    error: String?,
    message: String?,
    bridge: BridgeReportUi?,
    onStart: (String) -> Unit,
    onStop: (String) -> Unit,
    onLogs: (String) -> Unit,
    onDelete: (String) -> Unit,
    onCreate: () -> Unit,
    onInstallApk: (String) -> Unit,
    onGsf: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Spacer(Modifier.height(4.dp))

        error?.let {
            Text(
                it,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }

        message?.let {
            Text(
                it,
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.bodySmall,
            )
        }

        hardware?.let { HardwareCard(it) }

        bridge?.let { BridgeStatusCard(it) }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Mes instances (${instances.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            Button(onClick = onCreate) { Text("+ Nouvelle") }
        }

        if (instances.isEmpty()) {
            Text(
                "Aucune instance. Créez-en une pour commencer.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        instances.forEach { instance ->
            InstanceRow(
                instance = instance,
                onStart = { onStart(instance.id) },
                onStop = { onStop(instance.id) },
                onLogs = { onLogs(instance.id) },
                onDelete = { onDelete(instance.id) },
                onInstallApk = { onInstallApk(instance.id) },
                onGsf = { onGsf(instance.id) },
            )
        }

        Spacer(Modifier.height(16.dp))
    }
}

@Composable
fun HardwareCard(hw: HardwareReport) {
    var showDrivers by remember { mutableStateOf(false) }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = AppCardShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.Memory,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(16.dp),
                    )
                }
                Text(
                    "Matériel détecté",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "${hw.cpu.arch}, ${hw.cpu.coreCount} c\u0153urs",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier
                        .background(
                            MaterialTheme.colorScheme.primaryContainer,
                            RoundedCornerShape(8.dp),
                        )
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        MaterialTheme.colorScheme.surfaceContainerHigh,
                        RoundedCornerShape(16.dp),
                    )
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    "SoC : ${hw.soc.vendor.replaceFirstChar { it.uppercase() }} " +
                        "${hw.soc.model} (${hw.soc.boardPlatform.ifEmpty { "n/a" }})",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                hw.cpu.clusters.forEach { cluster ->
                    Text(
                        "\u2022 Cluster ${cluster.kind} : ${cluster.coreIds.size} c\u0153urs " +
                            "@ ${cluster.maxFreqKhz / 1000} MHz",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        MaterialTheme.colorScheme.surfaceContainerHigh,
                        RoundedCornerShape(16.dp),
                    )
                    .padding(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        "GPU : ${hw.gpu.renderer.ifEmpty { hw.gpu.vendor }} \u2014 " +
                            "Vulkan ${if (hw.gpu.vulkan) "oui" else "non"}, " +
                            "OpenCL ${if (hw.gpu.opencl) "oui" else "non"}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { showDrivers = !showDrivers }) {
                        Text("Pilotes")
                    }
                }
                if (showDrivers && hw.gpu.driverPaths.isNotEmpty()) {
                    Column(
                        modifier = Modifier.padding(top = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        hw.gpu.driverPaths.forEach { path ->
                            Text(
                                "\u2022 $path",
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Carte des statuts du pont hôte <-> instance (Root / Shizuku / Shevery / Dhizuku). */
@Composable
fun BridgeStatusCard(report: BridgeReportUi) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = AppCardShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "Pont hôte ↔ instance",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "actif : ${report.selected}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier
                        .background(
                            MaterialTheme.colorScheme.primaryContainer,
                            RoundedCornerShape(8.dp),
                        )
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.horizontalScroll(rememberScrollState()),
            ) {
                report.statuses.forEach { status ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(
                                    if (status.available) StatusOk else StatusOff,
                                ),
                        )
                        Text(
                            status.backend,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }
            Text(
                report.statuses.firstOrNull { it.backend == report.selected }?.detail
                    ?: "backend sélectionné automatiquement",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            report.rootImpl?.let {
                Text(
                    "implémentation root : $it",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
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
    onInstallApk: () -> Unit,
    onGsf: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = AppCardShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    instance.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (instance.playStore) {
                    Text(
                        "Play",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier
                            .background(
                                MaterialTheme.colorScheme.primaryContainer,
                                RoundedCornerShape(50),
                            )
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .background(
                            MaterialTheme.colorScheme.surfaceContainerHigh,
                            RoundedCornerShape(50),
                        )
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(if (instance.running) StatusOk else StatusOff),
                    )
                    Text(
                        if (instance.running) "Démarrée" else "Arrêtée",
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            val modeLabel = when (instance.rootMode) {
                "root" -> "Avec root (su)"
                "kernel" -> "Root (Kernel)"
                else -> "Sans root"
            }
            Text(
                "Mode : $modeLabel \u2014 Profil : ${instance.hwProfile} \u2014 " +
                    "${instance.sharedFolders.size} dossier(s) partagé(s)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            instance.kernelPath?.let {
                Text(
                    "Kernel (${instance.kernelSource ?: "source inconnue"}) : $it",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (instance.running) {
                    Button(onClick = onStop) { Text("Arrêter") }
                } else {
                    Button(onClick = onStart) { Text("Démarrer") }
                }
                TextButton(onClick = onInstallApk) { Text("APK") }
                TextButton(onClick = onLogs) { Text("Logs") }
                if (instance.playStore) {
                    TextButton(onClick = onGsf) { Text("GSF") }
                }
                TextButton(onClick = onDelete) { Text("Supprimer") }
            }
        }
    }
}

@Composable
fun RomsTab() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Spacer(Modifier.height(4.dp))
        Column {
            Text(
                "Catalogue ROMs & Kernels",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                "Téléchargez une image officielle ou importez vos propres fichiers.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        RomManagerPanel(kind = DownloadKind.Rom, onSelect = null)
        RomManagerPanel(kind = DownloadKind.Kernel, onSelect = null)
        Spacer(Modifier.height(16.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadPickSection(
    title: String,
    kind: DownloadKind,
    selectedPath: String?,
    onSelected: (path: String, sourceLabel: String) -> Unit,
    onCleared: () -> Unit,
    onDownloadInfoChanged: ((url: String, sha: String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val filesDir = remember { context.filesDir }
    var source by remember { mutableStateOf("aosp") }
    var customSource by remember { mutableStateOf("catalog") }
    var url by remember { mutableStateOf("") }
    var expectedSha by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var shaBusy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    var message by remember { mutableStateOf<String?>(null) }
    var showPicker by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf("local") }

    LaunchedEffect(url, expectedSha) {
        onDownloadInfoChanged?.invoke(url.trim(), expectedSha.trim())
    }

    val fetchAutoSha: (Boolean, String) -> Unit = { openPage, pageUrl ->
        if (openPage) {
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(pageUrl)))
            }
        }
        val target = url.trim()
        if (target.isBlank()) {
            message = "Collez d'abord le lien direct du fichier pour r\u00e9cup\u00e9rer " +
                "son SHA-256 automatiquement."
        } else {
            shaBusy = true
            message = null
            scope.launch {
                val auto = withContext(Dispatchers.IO) { ShaResolver.resolve(target) }
                shaBusy = false
                if (auto != null) {
                    expectedSha = auto.sha256
                    message = "SHA-256 r\u00e9cup\u00e9r\u00e9 automatiquement (${auto.origin})."
                } else {
                    message = "SHA-256 introuvable automatiquement \u2014 v\u00e9rifiez l'URL " +
                        "ou saisissez l'empreinte manuellement."
                }
            }
        }
    }

    val sourceLabel = when {
        customSource == "custom" -> "URL personnalisée"
        source == "aosp" -> "Google AOSP (catalogue)"
        else -> "LineageOS (catalogue)"
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null) {
            busy = true
            message = null
            scope.launch {
                try {
                    val file = withContext(Dispatchers.IO) {
                        val input = context.contentResolver.openInputStream(uri)
                            ?: throw java.io.IOException("fichier illisible: $uri")
                        val name = uri.lastPathSegment
                            ?: "import-${System.currentTimeMillis()}"
                        Downloader.importLocal(filesDir, kind, input, name)
                    }
                    onSelected(file.absolutePath, "fichier local")
                    message = "Importé : ${file.name}"
                } catch (t: Throwable) {
                    message = "Échec import : ${t.message ?: t.javaClass.simpleName}"
                } finally {
                    busy = false
                }
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.bodySmall)
        Row {
            FilterChip(
                selected = mode == "local",
                onClick = { mode = "local" },
                label = { Text("Fichier local") },
                modifier = Modifier.padding(end = 6.dp),
            )
            FilterChip(
                selected = mode == "download",
                onClick = { mode = "download" },
                label = { Text("Télécharger") },
            )
        }
        if (mode == "local") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    selectedPath ?: "Aucun fichier sélectionné",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                TextButton(onClick = { showPicker = true }) { Text("Fichiers\u2026") }
                TextButton(
                    enabled = !busy,
                    onClick = { importLauncher.launch("*/*") },
                ) { Text("Import local\u2026") }
                if (selectedPath != null) {
                    TextButton(onClick = onCleared) { Text("Retirer") }
                }
            }
        }
        if (mode != "download") {
            message?.let {
                Text(it, style = MaterialTheme.typography.bodySmall)
            }
            return@Column
        }

        Text(
            "Source de téléchargement :",
            style = MaterialTheme.typography.bodySmall,
        )
        Row {
            FilterChip(
                selected = source == "aosp" && customSource == "catalog",
                onClick = {
                    source = "aosp"
                    customSource = "catalog"
                    url = RomCatalog.AOSP_TEMPLATE
                },
                label = { Text("AOSP") },
                modifier = Modifier.padding(end = 6.dp),
            )
            FilterChip(
                selected = source == "lineage" && customSource == "catalog",
                onClick = {
                    source = "lineage"
                    customSource = "catalog"
                    url = RomCatalog.LINEAGE_TEMPLATE
                },
                label = { Text("LineageOS") },
                modifier = Modifier.padding(end = 6.dp),
            )
            FilterChip(
                selected = customSource == "custom",
                onClick = { customSource = "custom" },
                label = { Text("Personnalisé") },
            )
        }

        when {
            customSource == "catalog" && source == "aosp" -> {
                Text(
                    "Page officielle des GSI (copiez-y le lien direct de l'image arm64) :",
                    style = MaterialTheme.typography.bodySmall,
                )
                TextButton(
                    onClick = { fetchAutoSha(true, RomCatalog.AOSP_PAGE) },
                ) { Text("Ouvrir la page GSI + r\u00e9cup\u00e9rer le SHA-256") }
            }
            customSource == "catalog" && source == "lineage" -> {
                Text(
                    "Page officielle des builds (choisissez votre appareil, copiez le lien direct) :",
                    style = MaterialTheme.typography.bodySmall,
                )
                TextButton(
                    onClick = { fetchAutoSha(true, RomCatalog.LINEAGE_PAGE) },
                ) { Text("Ouvrir LineageOS + r\u00e9cup\u00e9rer le SHA-256") }
            }
            else -> {
                Text(
                    "URL directe de votre fichier (ROM, rootfs ou kernel) :",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        OutlinedTextField(
            value = url,
            onValueChange = { url = it },
            label = { Text("URL de téléchargement") },
            singleLine = true,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = expectedSha,
            onValueChange = { expectedSha = it },
            label = { Text("SHA-256 attendu (auto si vide)") },
            singleLine = true,
            enabled = !busy && !shaBusy,
            modifier = Modifier.fillMaxWidth(),
        )
        TextButton(
            enabled = !busy && !shaBusy && url.isNotBlank(),
            onClick = { fetchAutoSha(false, "") },
        ) { Text(if (shaBusy) "R\u00e9cup\u00e9ration du SHA-256\u2026" else "R\u00e9cup\u00e9rer le SHA-256 automatiquement") }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(
                enabled = url.isNotBlank() && !busy,
                onClick = {
                    busy = true
                    message = null
                    progress = 0f
                    scope.launch {
                        try {
                            val auto = if (expectedSha.isBlank()) {
                                withContext(Dispatchers.IO) { ShaResolver.resolve(url.trim()) }
                            } else {
                                null
                            }
                            val effectiveSha = auto?.sha256 ?: expectedSha
                            val result = withContext(Dispatchers.IO) {
                                Downloader.downloadAndVerify(
                                    url = url.trim(),
                                    filesDir = filesDir,
                                    kind = kind,
                                    expectedSha256 = effectiveSha,
                                ) { done, total ->
                                    if (total > 0) progress = done.toFloat() / total
                                }
                            }
                            onSelected(result.file.absolutePath, sourceLabel)
                            mode = "local"
                            message = "OK : ${result.file.name} \u2014 SHA-256 ${result.sha256.take(12)}\u2026" +
                                if (auto != null) " (v\u00e9rifi\u00e9 contre l'empreinte officielle)" else ""
                        } catch (t: Throwable) {
                            message = "Échec : ${t.message ?: t.javaClass.simpleName}"
                        } finally {
                            busy = false
                        }
                    }
                },
            ) { Text(if (busy) "Téléchargement…" else "Télécharger") }
        }
        if (busy) {
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        message?.let {
            Text(it, style = MaterialTheme.typography.bodySmall)
        }
    }

    if (showPicker) {
        RomManagerDialog(
            kind = kind,
            onSelect = { file -> onSelected(file.absolutePath, "fichier local") },
            onDismiss = { showPicker = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateInstanceDialog(
    onDismiss: () -> Unit,
    onCreate: (configJson: String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var imagePath by remember { mutableStateOf("") }
    var rootMode by remember { mutableStateOf("non_root") }
    var profile by remember { mutableStateOf("auto") }
    var rootImpl by remember { mutableStateOf("auto") }
    var bridgeBackend by remember { mutableStateOf("auto") }
    var playStore by remember { mutableStateOf(false) }
    var fingerprint by remember { mutableStateOf("") }
    var kernelPath by remember { mutableStateOf<String?>(null) }
    var kernelSource by remember { mutableStateOf<String?>(null) }
    val shared = remember { mutableStateListOf<SharedFolder>() }
    var hostPath by remember { mutableStateOf("") }
    var readOnly by remember { mutableStateOf(true) }
    var romUrl by remember { mutableStateOf("") }
    var romSha by remember { mutableStateOf("") }
    var shareHint by remember { mutableStateOf<String?>(null) }
    val dirPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) {
            val path = treeUriToPath(uri)
            if (path == null) {
                shareHint = "Dossier non convertible en chemin local " +
                    "(stockage non primaire) — saisissez le chemin manuellement."
            } else {
                hostPath = path
                shareHint = null
            }
        }
    }
    var creating by remember { mutableStateOf(false) }
    var createProgress by remember { mutableStateOf(0f) }
    var createMessage by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        BootLog.record("modale Nouvelle instance compos\u00e9e")
    }

    val buildConfigJson = {
        instanceConfigJson(
            name = name.trim(),
            imagePath = imagePath,
            rootMode = rootMode,
            hwProfile = profile,
            folders = shared.toList(),
            kernelPath = kernelPath,
            kernelSource = kernelSource,
            rootImpl = rootImpl,
            bridgeBackend = bridgeBackend,
            playStore = playStore,
            deviceFingerprint = fingerprint.trim().takeIf { it.isNotBlank() },
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nouvelle instance") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Nom") },
                    singleLine = true,
                )

                DownloadPickSection(
                    title = "ROM / image",
                    kind = DownloadKind.Rom,
                    selectedPath = imagePath.takeIf { it.isNotBlank() },
                    onSelected = { path, _ -> imagePath = path },
                    onCleared = { imagePath = "" },
                    onDownloadInfoChanged = { url, sha ->
                        romUrl = url
                        romSha = sha
                    },
                )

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
                    DownloadPickSection(
                        title = "Image kernel (patchée / fournie / téléchargée \u2014 repli sûr : su)",
                        kind = DownloadKind.Kernel,
                        selectedPath = kernelPath,
                        onSelected = { path, src ->
                            kernelPath = path
                            kernelSource = src
                        },
                        onCleared = {
                            kernelPath = null
                            kernelSource = null
                        },
                    )
                }

                if (rootMode != "non_root") {
                    Text("Implémentation root :", style = MaterialTheme.typography.bodySmall)
                    Row {
                        listOf("auto", "kernelsu", "magisk").forEach { option ->
                            FilterChip(
                                selected = rootImpl == option,
                                onClick = { rootImpl = option },
                                label = {
                                    Text(
                                        when (option) {
                                            "auto" -> "Auto"
                                            "kernelsu" -> "KernelSU"
                                            else -> "Magisk"
                                        },
                                    )
                                },
                                modifier = Modifier.padding(end = 6.dp),
                            )
                        }
                    }
                }

                Text(
                    "Backend du pont (fichiers, APK, commandes) :",
                    style = MaterialTheme.typography.bodySmall,
                )
                Row {
                    listOf("auto", "root", "shizuku").forEach { option ->
                        FilterChip(
                            selected = bridgeBackend == option,
                            onClick = { bridgeBackend = option },
                            label = {
                                Text(
                                    when (option) {
                                        "auto" -> "Auto"
                                        "root" -> "Root"
                                        else -> "Shizuku"
                                    },
                                )
                            },
                            modifier = Modifier.padding(end = 6.dp),
                        )
                    }
                }
                Row {
                    listOf("shevery", "dhizuku", "standard").forEach { option ->
                        FilterChip(
                            selected = bridgeBackend == option,
                            onClick = { bridgeBackend = option },
                            label = {
                                Text(
                                    when (option) {
                                        "shevery" -> "Shevery"
                                        "dhizuku" -> "Dhizuku"
                                        else -> "Standard"
                                    },
                                )
                            },
                            modifier = Modifier.padding(end = 6.dp),
                        )
                    }
                }

                Text(
                    "Google Play Store (GMS) :",
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = playStore, onCheckedChange = { playStore = it })
                    Text(
                        "Activer le Play Store dans l'instance",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
                if (playStore) {
                    OutlinedTextField(
                        value = fingerprint,
                        onValueChange = { fingerprint = it },
                        label = { Text("Fingerprint appareil (enregistrement GSF)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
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
                    "Dossiers partagés (hôte \u2192 /instance/shared/\u2026)",
                    style = MaterialTheme.typography.bodySmall,
                )
                shared.forEachIndexed { index, folder ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${folder.hostPath} \u2192 ${folder.guestPath}" +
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
                    Text("RO (lecture seule)")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        enabled = !creating,
                        onClick = { dirPicker.launch(null) },
                    ) { Text("Choisir un dossier\u2026") }
                    TextButton(onClick = {
                        val trimmed = hostPath.trim().trimEnd('/')
                        when {
                            trimmed.isBlank() ->
                                shareHint = "Chemin hôte vide."
                            !trimmed.startsWith("/") ->
                                shareHint = "Le chemin doit être absolu " +
                                    "(/storage/emulated/0/\u2026)."
                            shared.any { it.hostPath == trimmed } ->
                                shareHint = "Dossier déjà ajouté."
                            else -> {
                                val base = trimmed.substringAfterLast('/')
                                shared.add(
                                    SharedFolder(
                                        hostPath = trimmed,
                                        guestPath = "/instance/shared/$base",
                                        readOnly = readOnly,
                                    ),
                                )
                                hostPath = ""
                                shareHint = null
                            }
                        }
                    }) { Text("Ajouter") }
                }
                shareHint?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }

                if (creating) {
                    Text(
                        "Téléchargement de la ROM avant création…",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    LinearProgressIndicator(
                        progress = { createProgress },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                val createHint = when {
                    creating -> null
                    name.isBlank() && (imagePath.isNotBlank() || romUrl.isNotBlank()) ->
                        "Saisissez un nom d'instance."
                    name.isNotBlank() && imagePath.isBlank() && romUrl.isBlank() ->
                        "Aucune ROM/image sélectionnée : choisissez un fichier local " +
                            "(Fichiers… / Import local…) ou basculez sur « Télécharger », " +
                            "puis appuyez sur Créer."
                    else -> null
                }
                createHint?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                createMessage?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() &&
                    (imagePath.isNotBlank() || romUrl.isNotBlank()) &&
                    !creating,
                onClick = {
                    BootLog.record("clic: Cr\u00e9er (image=${imagePath.isNotBlank()}, url=${romUrl.isNotBlank()})")
                    if (imagePath.isNotBlank()) {
                        onCreate(buildConfigJson())
                    } else {
                        creating = true
                        createMessage = null
                        createProgress = 0f
                        scope.launch {
                            try {
                                val auto = if (romSha.isBlank()) {
                                    withContext(Dispatchers.IO) { ShaResolver.resolve(romUrl.trim()) }
                                } else {
                                    null
                                }
                                val result = withContext(Dispatchers.IO) {
                                    Downloader.downloadAndVerify(
                                        url = romUrl.trim(),
                                        filesDir = context.filesDir,
                                        kind = DownloadKind.Rom,
                                        expectedSha256 = auto?.sha256 ?: romSha,
                                    ) { done, total ->
                                        if (total > 0) createProgress = done.toFloat() / total
                                    }
                                }
                                imagePath = result.file.absolutePath
                                creating = false
                                onCreate(buildConfigJson())
                            } catch (t: Throwable) {
                                creating = false
                                createMessage = "Échec du téléchargement de la ROM : " +
                                    "${t.message ?: t.javaClass.simpleName}"
                            }
                        }
                    }
                },
            ) { Text(if (creating) "Création…" else "Créer") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Annuler") }
        },
    )
}

@Composable
fun RomManagerPanel(
    kind: DownloadKind,
    onSelect: ((File) -> Unit)?,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val filesDir = remember { context.filesDir }
    var sources by remember { mutableStateOf(Downloader.loadCatalog(filesDir)) }
    var downloaded by remember { mutableStateOf(Downloader.listDownloaded(filesDir, kind)) }
    var sourceName by remember { mutableStateOf("") }
    var sourceUrl by remember { mutableStateOf("") }
    var busyUrl by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf(0f) }
    var message by remember { mutableStateOf<String?>(null) }

    fun persist() {
        Downloader.saveCatalog(filesDir, sources)
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = AppCardShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "Fichiers \u2014 ${kind.dirName}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "<filesDir>/${kind.dirName}/",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (sources.isNotEmpty()) {
                Text(
                    "Sources personnalisées :",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                sources.forEachIndexed { index, source ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(source.name, style = MaterialTheme.typography.bodySmall)
                            Text(
                                source.url,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TextButton(
                            enabled = busyUrl == null,
                            onClick = {
                                busyUrl = source.url
                                message = null
                                progress = 0f
                                scope.launch {
                                    try {
                                        val result = withContext(Dispatchers.IO) {
                                            Downloader.downloadAndVerify(
                                                url = source.url,
                                                filesDir = filesDir,
                                                kind = kind,
                                            ) { done, total ->
                                                if (total > 0) {
                                                    progress = done.toFloat() / total
                                                }
                                            }
                                        }
                                        downloaded = Downloader.listDownloaded(filesDir, kind)
                                        message = "OK : ${result.file.name} (SHA-256 vérifié)"
                                    } catch (t: Throwable) {
                                        message =
                                            "Échec : ${t.message ?: t.javaClass.simpleName}"
                                    } finally {
                                        busyUrl = null
                                    }
                                }
                            },
                        ) { Text(if (busyUrl == source.url) "\u2026" else "Télécharger") }
                        TextButton(onClick = {
                            sources = sources.filterIndexed { i, _ -> i != index }
                            persist()
                        }) { Text("\u2715") }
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
            }

            message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

            if (downloaded.isEmpty()) {
                Text(
                    "Aucun fichier.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            downloaded.forEach { file ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${file.name} (${file.length() / (1024 * 1024)} Mo)",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (onSelect != null) {
                        TextButton(onClick = { onSelect(file) }) { Text("Choisir") }
                    }
                    TextButton(onClick = {
                        Downloader.deleteDownloaded(filesDir, kind, file)
                        downloaded = Downloader.listDownloaded(filesDir, kind)
                    }) { Text("Supprimer") }
                }
            }
        }
    }
}

@Composable
fun RomManagerDialog(
    kind: DownloadKind,
    onSelect: ((File) -> Unit)?,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Fichiers \u2014 ${kind.dirName}") },
        text = {
            RomManagerPanel(kind = kind, onSelect = onSelect)
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Fermer") }
        },
    )
}

@Composable
fun ConsoleTab(
    instances: List<InstanceUi>,
    selectedId: String?,
    onSelect: (String) -> Unit,
) {
    val lines = remember { mutableStateListOf<String>() }
    val clipboard = LocalClipboardManager.current
    var showDiagnostics by remember { mutableStateOf(false) }

    LaunchedEffect(selectedId) {
        lines.clear()
        while (true) {
            val id = selectedId
            if (id != null) {
                val chunk = withContext(Dispatchers.IO) {
                    runCatching { NativeBridge.pollLogs(id, 200) }.getOrDefault("")
                }
                if (chunk.isNotEmpty()) {
                    lines.addAll(chunk.split('\n').filter { it.isNotBlank() })
                    if (lines.size > 2000) {
                        lines.subList(0, lines.size - 2000).clear()
                    }
                }
            }
            delay(300)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Spacer(Modifier.height(4.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                Icons.Filled.Terminal,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Text(
                "Console temps réel",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                enabled = lines.isNotEmpty() && !showDiagnostics,
                onClick = {
                    clipboard.setText(AnnotatedString(lines.joinToString("\n")))
                },
            ) {
                Icon(
                    Icons.Filled.ContentCopy,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text("Copier")
            }
            TextButton(
                onClick = {
                    BootLog.record("clic: Console \u2192 vue ${if (showDiagnostics) "Instances" else "Diagnostic"}")
                    showDiagnostics = !showDiagnostics
                },
            ) { Text(if (showDiagnostics) "Instances" else "Diagnostic") }
        }

        if (showDiagnostics) {
            val diagLines = remember(showDiagnostics) {
                val persisted = BootLog.readPersisted()
                if (persisted.isEmpty()) BootLog.snapshot() else persisted
            }
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                shape = AppCardShape,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                if (diagLines.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "Aucun événement de démarrage enregistré.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        items(diagLines.size) { index ->
                            Text(
                                diagLines[index],
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = if (diagLines[index].contains("CRASH") ||
                                    diagLines[index].contains("ERREUR")
                                ) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            return@Column
        }

        if (instances.isEmpty()) {
            Text(
                "Aucune instance. Démarrez-en une pour voir ses logs.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(instances, key = { it.id }) { instance ->
                    FilterChip(
                        selected = selectedId == instance.id,
                        onClick = { onSelect(instance.id) },
                        label = { Text(instance.name) },
                    )
                }
            }
        }

        Card(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            shape = AppCardShape,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            if (selectedId == null) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "Sélectionnez une instance pour afficher ses logs.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(lines.size) { index ->
                        Text(
                            lines[index],
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

/**
 * Enregistrement d'appareil (style WSA-Next) : prépare l'instance pour le
 * Google Play Store en lisant le GSF ID de l'invité via le pont et en
 * guidant l'enregistrement sur la page Google dédiée. L'hôte n'est jamais
 * modifié : la lecture se fait dans le rootfs de l'instance.
 */
@Composable
fun DeviceRegistrationDialog(instanceId: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Enregistrement appareil (GSF)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Pour activer le Play Store dans cette instance :",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "1. Démarrez l'instance (mode root de préférence).\n" +
                        "2. Connectez un compte Google dans l'invité.\n" +
                        "3. Lisez le GSF ID via le pont ci-dessous.\n" +
                        "4. Enregistrez l'appareil sur la page Google " +
                        "(signature non certifiée) avec ce GSF ID.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(
                    enabled = !busy,
                    onClick = {
                        busy = true
                        result = null
                        failed = false
                        scope.launch {
                            try {
                                val response = withContext(Dispatchers.IO) {
                                    parseBridgeResponse(
                                        NativeBridge.bridgeSend(
                                            instanceId,
                                            bridgeGetGsfIdJson(),
                                        ),
                                    )
                                }
                                failed = !response.ok
                                result = response.output.ifBlank {
                                    if (response.ok) "aucune sortie" else "échec"
                                }
                            } catch (t: Throwable) {
                                failed = true
                                result = t.message ?: t.javaClass.simpleName
                            } finally {
                                busy = false
                            }
                        }
                    },
                ) {
                    Text(if (busy) "Lecture via le pont…" else "Lire le GSF ID")
                }
                result?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = if (failed) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                    )
                }
                TextButton(onClick = {
                    runCatching {
                        context.startActivity(
                            Intent(
                                Intent.ACTION_VIEW,
                                Uri.parse("https://www.google.com/android/uncertified"),
                            ),
                        )
                    }
                }) { Text("Ouvrir la page d'enregistrement Google") }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Fermer") }
        },
    )
}

/**
 * Notes de version affichees au clic sur le badge de version de l'en-tete,
 * avec l'historique recent et un lien direct vers le depot GitHub.
 */
@Composable
fun VersionNotesDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("VortexDroid \u2014 notes de version") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    "v1.2.0",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "\u2022 Reconstruction depuis la base v1.1.6 : les fonctions " +
                        "1.1.7 \u2192 1.1.12 (assistant d\u00e9filant, SHA-256 auto, " +
                        "dossiers partag\u00e9s, diagnostic, hooks cycle de vie) ont " +
                        "\u00e9t\u00e9 r\u00e9int\u00e9gr\u00e9es et v\u00e9rifi\u00e9es \u00e9tape par " +
                        "\u00e9tape.\n" +
                        "\u2022 Rapport de crash copi\u00e9 automatiquement dans le " +
                        "presse-papiers au relancement : colle-le tel quel pour le " +
                        "signaler.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "v1.1.12",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "\u2022 Traces de cycle de vie dans le diagnostic : onResume, " +
                        "onPause (TO_BACK), onStop, onRestart et focus gagne/perdu " +
                        "journalises [boot].\n" +
                        "\u2022 Visibilite packages : Shevery com.hamondev.shevery + " +
                        "intent https explicite (moins de BLOCKED AppsFilter pour " +
                        "l'ouverture des liens).",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "v1.1.11",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "\u2022 Trace des clics dans le buffer de diagnostic : chaque " +
                        "action cle (bouton Nouvelle instance, ouverture de la " +
                        "modale, clic Creer, appel JNI, bascule Console \u2192 " +
                        "Diagnostic) est journalisee [boot] pour localiser le " +
                        "plantage signale entre la v1.1.6 et la v1.1.8.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "v1.1.10",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "\u2022 Diagnostic de d\u00e9marrage : intercepteur de plantages " +
                        "(stack trace persist\u00e9e), buffer m\u00e9moire des \u00e9v\u00e9nements " +
                        "de lancement affich\u00e9 instantan\u00e9ment apr\u00e8s un crash, " +
                        "consultable en continu via Console \u2192 Diagnostic.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "v1.1.9",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "\u2022 Dossiers partag\u00e9s : s\u00e9lecteur de dossier syst\u00e8me " +
                        "(SAF) ou chemin saisi, case RO (lecture seule par d\u00e9faut), " +
                        "validation avant ajout (chemin absolu, doublons), liste " +
                        "supprimable avant cr\u00e9ation.\n" +
                        "\u2022 Montages journalis\u00e9s [mount] dans la Console (RO/RW, " +
                        "limites proot) ; RO appliqu\u00e9 par remount,ro,bind en mode root.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "v1.1.8",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "\u2022 SHA-256 automatique : cliquer sur les liens pr\u00e9d\u00e9finis " +
                        "(GSI Google / LineageOS) ou sur \u00ab R\u00e9cup\u00e9rer le SHA-256 \u00bb " +
                        "remplit l'empreinte officielle et v\u00e9rifie le t\u00e9l\u00e9chargement.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "v1.1.7",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "\u2022 Assistant \u00ab Nouvelle instance \u00bb d\u00e9filant : toutes les " +
                        "sections restent accessibles (nom, ROM/kernel, sources " +
                        "AOSP/LineageOS/Personnalis\u00e9, URL/SHA-256, modes root, " +
                        "backend du pont, Play Store).\n" +
                        "\u2022 Badge de version cliquable : notes de version + lien " +
                        "vers le d\u00e9p\u00f4t GitHub.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "v1.1.6",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "\u2022 Pont h\u00f4te \u2194 instance : Root / Shizuku / Shevery / " +
                        "Dhizuku / Standard avec repli automatique, logs [bridge].\n" +
                        "\u2022 Canal IPC local (socket), KernelSU / Magisk, Play Store " +
                        "optionnel + enregistrement GSF (style WSA-Next).\n" +
                        "\u2022 Th\u00e8me Noir AMOLED par d\u00e9faut, bascule Mode Clair.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "v1.1.5",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "\u2022 Renommage VortexDroid + ic\u00f4ne adaptative (cube isom\u00e9trique " +
                        "n\u00e9on violet/cyan + Bugdroid, monochrome Android 13).",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "v1.1.4",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "\u2022 Design Material You : White Mode + Dark AMOLED, UI en 3 " +
                        "onglets (Accueil / ROMs & Kernels / Console avec Copier).",
                    style = MaterialTheme.typography.bodySmall,
                )
                TextButton(onClick = {
                    runCatching {
                        context.startActivity(
                            Intent(
                                Intent.ACTION_VIEW,
                                Uri.parse(
                                    "https://github.com/Mat36010/Android-native-virtuel",
                                ),
                            ),
                        )
                    }
                }) { Text("Ouvrir le d\u00e9p\u00f4t GitHub") }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Fermer") }
        },
    )
}

/** Convertit un URI de sélecteur de dossier (SAF) en chemin local réel,
 * pour les volumes primaire/home du stockage émulé. Renvoie null sinon. */
private fun treeUriToPath(uri: Uri): String? {
    return runCatching {
        val docId = android.provider.DocumentsContract.getTreeDocumentId(uri)
            ?: return null
        val volume = docId.substringBefore(':')
        val rest = docId.substringAfter(':', "")
        val base = when (volume) {
            "primary", "home" -> "/storage/emulated/0"
            else -> return null
        }
        if (rest.isBlank()) base else "$base/$rest"
    }.getOrNull()
}
