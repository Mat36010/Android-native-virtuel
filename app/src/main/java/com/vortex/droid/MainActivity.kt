package com.vortex.droid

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
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrightnessAuto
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
import androidx.compose.material3.RadioButton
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
import com.vortex.droid.ui.AppTheme
import com.vortex.droid.ui.LazyVerticalScrollbar
import com.vortex.droid.ui.StatusOk
import com.vortex.droid.ui.StatusOff
import com.vortex.droid.ui.ThemeMode
import com.vortex.droid.ui.VerticalScrollbar
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val AppCardShape = RoundedCornerShape(24.dp)

private const val THEME_PREFS = "vortexdroid"
private const val THEME_KEY = "theme_mode"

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
    val context = LocalContext.current
    var themeMode by remember {
        mutableStateOf(
            runCatching {
                ThemeMode.fromKey(
                    context.getSharedPreferences(THEME_PREFS, Context.MODE_PRIVATE)
                        .getString(THEME_KEY, null),
                )
            }.getOrDefault(ThemeMode.Dark),
        )
    }
    val darkMode = when (themeMode) {
        ThemeMode.Dark -> true
        ThemeMode.Light -> false
        ThemeMode.System -> isSystemInDarkTheme()
    }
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
            themeMode = themeMode,
            onPickTheme = { mode ->
                themeMode = mode
                runCatching {
                    context.getSharedPreferences(THEME_PREFS, Context.MODE_PRIVATE)
                        .edit().putString(THEME_KEY, mode.key).apply()
                }
            },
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
            val crashScroll = rememberScrollState()
            Box {
                Column(
                    modifier = Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(crashScroll),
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
                VerticalScrollbar(crashScroll, Modifier.matchParentSize())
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
fun HomeScreen(themeMode: ThemeMode, onPickTheme: (ThemeMode) -> Unit) {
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
                withContext(Dispatchers.IO) { NativeBridge.rootAutoPrepare(id) }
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
                themeMode = themeMode,
                onPickTheme = onPickTheme,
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
                        val createdJson = withContext(Dispatchers.IO) {
                            NativeBridge.createInstanceFromConfig(configJson)
                        }
                        BootLog.record("cr\u00e9ation instance: OK")
                        val newId = runCatching {
                            org.json.JSONObject(createdJson)
                                .getJSONObject("config")
                                .getString("id")
                        }.getOrNull()
                        val wantsKernel = runCatching {
                            org.json.JSONObject(configJson).optString("root_mode") == "kernel"
                        }.getOrDefault(false)
                        if (newId != null && wantsKernel) {
                            val statusJson = withContext(Dispatchers.IO) {
                                NativeBridge.rootAutoPrepare(newId)
                            }
                            BootLog.record("root auto: $statusJson")
                            message = "Root auto : " +
                                org.json.JSONObject(statusJson).optString("step")
                        }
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

}

@Composable
fun AppHeader(
    version: String,
    rootAvailable: Boolean,
    themeMode: ThemeMode,
    onPickTheme: (ThemeMode) -> Unit,
) {
    var showThemeDialog by remember { mutableStateOf(false) }
    var showVersionDialog by remember { mutableStateOf(false) }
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
            IconButton(onClick = { showThemeDialog = true }) {
                Icon(
                    when (themeMode) {
                        ThemeMode.Dark -> Icons.Filled.DarkMode
                        ThemeMode.Light -> Icons.Filled.LightMode
                        ThemeMode.System -> Icons.Filled.BrightnessAuto
                    },
                    contentDescription = "Th\u00e8me : ${themeMode.label}",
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
                    .clickable { showVersionDialog = true }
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

    if (showVersionDialog) {
        val context = LocalContext.current
        AlertDialog(
            onDismissRequest = { showVersionDialog = false },
            title = { Text("VortexDroid $version") },
            text = {
                Text(
                    "Historique récent :\n" +
                        "\u2022 1.2.5 — correction du téléchargement de ROM " +
                        "(permissions INTERNET + ACCESS_NETWORK_STATE, redirections " +
                        "HTTP, états Idle/Downloading/Success/Error).\n" +
                        "\u2022 1.2.4 — versions prédéfinies AOSP/LineageOS avec " +
                        "SHA-256 rempli automatiquement, barres de défilement, " +
                        "thème à 3 choix (Sombre/Clair/Système).\n" +
                        "\u2022 1.2.3 — renommage du paquet com.vortex.droid " +
                        "(symboles JNI mis à jour).\n" +
                        "\u2022 1.2.2 — extraction rootfs automatique " +
                        "(tar.gz, protection path traversal).\n\n" +
                        "Appuyez sur \u00ab Ouvrir le dépôt GitHub \u00bb pour les " +
                        "notes complètes, le code source et les APK.",
                    style = MaterialTheme.typography.bodySmall,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    runCatching {
                        context.startActivity(
                            Intent(
                                Intent.ACTION_VIEW,
                                Uri.parse("https://github.com/Mat36010/Android-native-virtuel"),
                            ),
                        )
                    }
                    showVersionDialog = false
                }) { Text("Ouvrir le dépôt GitHub") }
            },
            dismissButton = {
                TextButton(onClick = { showVersionDialog = false }) { Text("Fermer") }
            },
        )
    }

    if (showThemeDialog) {
        AlertDialog(
            onDismissRequest = { showThemeDialog = false },
            title = { Text("Th\u00e8me") },
            text = {
                Column {
                    ThemeMode.entries.forEach { mode ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            RadioButton(
                                selected = themeMode == mode,
                                onClick = {
                                    onPickTheme(mode)
                                    showThemeDialog = false
                                },
                            )
                            Text(
                                mode.label,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(start = 8.dp),
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showThemeDialog = false }) { Text("Fermer") }
            },
        )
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
    val homeScroll = rememberScrollState()
    Box(modifier = Modifier.fillMaxSize()) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(homeScroll)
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
    VerticalScrollbar(homeScroll, Modifier.matchParentSize())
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
    val romsScroll = rememberScrollState()
    Box(modifier = Modifier.fillMaxSize()) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(romsScroll)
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
    VerticalScrollbar(romsScroll, Modifier.matchParentSize())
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
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val filesDir = remember { context.filesDir }
    var source by remember { mutableStateOf("aosp") }
    var customSource by remember { mutableStateOf("catalog") }
    var url by remember { mutableStateOf("") }
    var expectedSha by remember { mutableStateOf("") }
    var state by remember { mutableStateOf<DownloadState>(DownloadState.Idle) }
    val busy = state is DownloadState.Downloading
    var showPicker by remember { mutableStateOf(false) }

    val sourceLabel = when {
        customSource == "custom" -> "URL personnalisée"
        source == "aosp" -> "Google AOSP (catalogue)"
        else -> "LineageOS (catalogue)"
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null) {
            state = DownloadState.Idle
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
                    state = DownloadState.Success(file, "")
                } catch (t: Throwable) {
                    state = DownloadState.Error(
                        "Échec import : ${t.message ?: t.javaClass.simpleName}",
                    )
                }
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.bodySmall)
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
                    "Version d'Android (GSI arm64 officielle) :",
                    style = MaterialTheme.typography.bodySmall,
                )
                RomCatalog.AOSP_RELEASES.forEach { release ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            release.label,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        TextButton(onClick = {
                            url = release.url
                            expectedSha = release.sha256
                        }) { Text("Utiliser") }
                    }
                }
                TextButton(onClick = {
                    runCatching {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(RomCatalog.AOSP_PAGE)),
                        )
                    }
                }) { Text("Ouvrir developer.android.com \u2014 GSI releases") }
            }
            customSource == "catalog" && source == "lineage" -> {
                Text(
                    "Version de LineageOS (remplacez <appareil> et <date> dans l'URL) :",
                    style = MaterialTheme.typography.bodySmall,
                )
                RomCatalog.LINEAGE_RELEASES.forEach { release ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            release.label,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        TextButton(onClick = {
                            url = release.url
                            expectedSha = ""
                        }) { Text("Utiliser") }
                    }
                }
                TextButton(onClick = {
                    runCatching {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(RomCatalog.LINEAGE_PAGE)),
                        )
                    }
                }) { Text("Ouvrir download.lineageos.org") }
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
            label = { Text("SHA-256 attendu (optionnel)") },
            singleLine = true,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(
                enabled = url.isNotBlank() && !busy,
                onClick = {
                    state = DownloadState.Idle
                    scope.launch {
                        try {
                            val result = withContext(Dispatchers.IO) {
                                Downloader.downloadAndVerify(
                                    url = url.trim(),
                                    filesDir = filesDir,
                                    kind = kind,
                                    expectedSha256 = expectedSha,
                                ) { done, total ->
                                    if (total > 0) {
                                        state = DownloadState.Downloading(
                                            done.toFloat() / total,
                                            done,
                                            total,
                                        )
                                    }
                                }
                            }
                            onSelected(result.file.absolutePath, sourceLabel)
                            state = DownloadState.Success(result.file, result.sha256)
                        } catch (t: Throwable) {
                            state = DownloadState.Error(
                                "Échec : ${t.message ?: t.javaClass.simpleName}",
                            )
                        }
                    }
                },
            ) { Text(if (busy) "Téléchargement…" else "Télécharger") }
        }
        when (val s = state) {
            is DownloadState.Downloading -> {
                LinearProgressIndicator(
                    progress = { s.progress },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "T\u00e9l\u00e9chargement\u2026 ${(s.progress * 100).toInt()} %",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            is DownloadState.Success -> {
                val label = if (s.sha256.isBlank()) {
                    "Fichier pr\u00eat : ${s.file.name}"
                } else {
                    "OK : ${s.file.name} \u2014 SHA-256 ${s.sha256.take(12)}\u2026"
                }
                Text(
                    label,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            is DownloadState.Error -> {
                Text(
                    s.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            DownloadState.Idle -> {}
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
    var kernelSha256 by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val shared = remember { mutableStateListOf<SharedFolder>() }
    var hostPath by remember { mutableStateOf("") }
    var readOnly by remember { mutableStateOf(true) }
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
    LaunchedEffect(Unit) {
        BootLog.record("modale Nouvelle instance compos\u00e9e")
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nouvelle instance") },
        text = {
            val modalScroll = rememberScrollState()
            Box {
                Column(
                    modifier = Modifier
                        .heightIn(max = 560.dp)
                        .verticalScroll(modalScroll),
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
                            kernelSha256 = null
                            scope.launch {
                                kernelSha256 = withContext(Dispatchers.IO) {
                                    runCatching { Downloader.sha256(File(path)) }.getOrNull()
                                }
                            }
                        },
                        onCleared = {
                            kernelPath = null
                            kernelSource = null
                            kernelSha256 = null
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
                    TextButton(onClick = { dirPicker.launch(null) }) { Text("Choisir un dossier\u2026") }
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
                }
                VerticalScrollbar(modalScroll, Modifier.matchParentSize())
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && imagePath.isNotBlank(),
                onClick = {
                    BootLog.record("clic: Cr\u00e9er (image=${imagePath.isNotBlank()})")
                    onCreate(
                        instanceConfigJson(
                            name = name.trim(),
                            imagePath = imagePath,
                            rootMode = rootMode,
                            hwProfile = profile,
                            folders = shared.toList(),
                            kernelPath = kernelPath,
                            kernelSource = kernelSource,
                            kernelSha256 = kernelSha256,
                            rootImpl = rootImpl,
                            bridgeBackend = bridgeBackend,
                            playStore = playStore,
                            deviceFingerprint = fingerprint.trim().takeIf { it.isNotBlank() },
                        ),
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
    var state by remember { mutableStateOf<DownloadState>(DownloadState.Idle) }
    val busy = state is DownloadState.Downloading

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

            if (kind == DownloadKind.Rom) {
                Text(
                    "Versions officielles pr\u00e9d\u00e9finies :",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                (RomCatalog.AOSP_RELEASES + RomCatalog.LINEAGE_RELEASES).forEach { release ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(release.label, style = MaterialTheme.typography.bodySmall)
                            if (release.sha256.isNotBlank()) {
                                Text(
                                    "SHA-256 : ${release.sha256.take(16)}\u2026",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        TextButton(
                            enabled = !busy,
                            onClick = {
                                if (release.sha256.isBlank()) {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Intent.ACTION_VIEW, Uri.parse(release.page)),
                                        )
                                    }
                                } else {
                                    state = DownloadState.Idle
                                    scope.launch {
                                        try {
                                            val result = withContext(Dispatchers.IO) {
                                                Downloader.downloadAndVerify(
                                                    url = release.url,
                                                    filesDir = filesDir,
                                                    kind = kind,
                                                    expectedSha256 = release.sha256,
                                                ) { done, total ->
                                                    if (total > 0) {
                                                        state = DownloadState.Downloading(
                                                            done.toFloat() / total,
                                                            done,
                                                            total,
                                                        )
                                                    }
                                                }
                                            }
                                            downloaded = Downloader.listDownloaded(filesDir, kind)
                                            state = DownloadState.Success(result.file, result.sha256)
                                        } catch (t: Throwable) {
                                            state = DownloadState.Error(
                                            "\u00c9chec : ${t.message ?: t.javaClass.simpleName}",
                                            )
                                        }
                                    }
                                }
                            },
                        ) {
                            Text(
                                if (release.sha256.isBlank()) {
                                    "Ouvrir la page"
                                } else {
                                    "T\u00e9l\u00e9charger"
                                },
                            )
                        }
                    }
                }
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
                            enabled = !busy,
                            onClick = {
                                state = DownloadState.Idle
                                scope.launch {
                                    try {
                                        val result = withContext(Dispatchers.IO) {
                                            Downloader.downloadAndVerify(
                                                url = source.url,
                                                filesDir = filesDir,
                                                kind = kind,
                                            ) { done, total ->
                                                if (total > 0) {
                                                    state = DownloadState.Downloading(
                                                        done.toFloat() / total,
                                                        done,
                                                        total,
                                                    )
                                                }
                                            }
                                        }
                                        downloaded = Downloader.listDownloaded(filesDir, kind)
                                        state = DownloadState.Success(result.file, result.sha256)
                                    } catch (t: Throwable) {
                                        state = DownloadState.Error(
                                            "Échec : ${t.message ?: t.javaClass.simpleName}",
                                        )
                                    }
                                }
                            },
                        ) { Text(if (busy) "\u2026" else "Télécharger") }
                        TextButton(onClick = {
                            sources = sources.filterIndexed { i, _ -> i != index }
                            persist()
                        }) { Text("\u2715") }
                    }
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

            when (val s = state) {
                is DownloadState.Downloading -> {
                    LinearProgressIndicator(
                        progress = { s.progress },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                is DownloadState.Success -> {
                    Text(
                        "OK : ${s.file.name} \u2014 SHA-256 ${s.sha256.take(12)}\u2026",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                is DownloadState.Error -> {
                    Text(
                        s.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                DownloadState.Idle -> {}
            }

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
                    val diagScroll = rememberLazyListState()
                    Box {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        state = diagScroll,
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
                    LazyVerticalScrollbar(diagScroll, Modifier.matchParentSize())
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
                val consoleScroll = rememberLazyListState()
                Box {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    state = consoleScroll,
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
                    LazyVerticalScrollbar(consoleScroll, Modifier.matchParentSize())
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
