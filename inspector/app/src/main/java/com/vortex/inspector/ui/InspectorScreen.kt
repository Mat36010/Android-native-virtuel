package com.vortex.inspector.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vortex.inspector.InspectorViewModel
import com.vortex.inspector.logs.LogEntry
import com.vortex.inspector.logs.LogLevel
import com.vortex.inspector.logs.LogUiState
import com.vortex.inspector.shizuku.ShizukuState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InspectorScreen(state: LogUiState, viewModel: InspectorViewModel) {
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val selected = remember { mutableStateListOf<Int>() }

    var showPackages by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) viewModel.exportTo(uri)
    }

    LaunchedEffect(state.statusMessage) {
        if (state.statusMessage.isNotBlank()) {
            snackbar.showSnackbar(state.statusMessage)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Vortex Inspector") },
                actions = {
                    IconButton(onClick = { viewModel.repository.togglePause() }) {
                        Icon(
                            imageVector = if (state.paused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                            contentDescription = if (state.paused) "Reprendre" else "Pause"
                        )
                    }
                    IconButton(onClick = {
                        viewModel.repository.clearBuffer()
                        selected.clear()
                    }) {
                        Icon(Icons.Filled.DeleteSweep, contentDescription = "Effacer le tampon")
                    }
                    IconButton(onClick = {
                        val text = viewModel.copyText(selected.toList())
                        if (text.isNotBlank()) {
                            clipboard.setText(AnnotatedString(text))
                            scope.launch { snackbar.showSnackbar("Logs copies (${text.lines().size} lignes)") }
                        }
                    }) {
                        Icon(Icons.Filled.ContentCopy, contentDescription = "Copier")
                    }
                    IconButton(onClick = {
                        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                        val pkg = state.targetPackage.ifBlank { "logs" }
                        exportLauncher.launch("vortex-inspector-$pkg-$stamp.log")
                    }) {
                        Icon(Icons.Filled.FileDownload, contentDescription = "Exporter")
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .imePadding()
        ) {
            StatusCard(
                state = state,
                viewModel = viewModel,
                onPickPackage = { showPackages = true }
            )
            FilterBar(state = state, viewModel = viewModel)
            if (selected.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "${selected.size} ligne(s) selectionnee(s)",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { selected.clear() }) {
                        Text("Effacer la selection")
                    }
                }
            }
            LogList(
                state = state,
                selected = selected,
                onToggle = { index ->
                    if (!selected.remove(index)) selected.add(index)
                }
            )
        }
    }

    if (showPackages) {
        PackagePickerDialog(
            viewModel = viewModel,
            onDismiss = { showPackages = false },
            onSelected = { pkg ->
                viewModel.repository.setTarget(pkg)
                selected.clear()
                showPackages = false
            }
        )
    }
}

@Composable
private fun StatusCard(
    state: LogUiState,
    viewModel: InspectorViewModel,
    onPickPackage: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.padding(14.dp)) {
            val context = LocalContext.current
            Row(verticalAlignment = Alignment.CenterVertically) {
                val (dotColor, label) = when (state.shizukuState) {
                    ShizukuState.READY -> Color(0xFF81C995) to "${state.provider} : connecte"
                    ShizukuState.WAITING_PERMISSION -> Color(0xFFFDD663) to "${state.provider} : permission requise"
                    ShizukuState.SERVER_STOPPED -> Color(0xFFF28B82) to "${state.provider} : installe, serveur arrete"
                    ShizukuState.DEAD -> Color(0xFFF28B82) to "${state.provider} : service interrompu"
                    ShizukuState.NOT_INSTALLED -> Color(0xFF9AA0A6) to "${state.provider} : non installe"
                }
                androidx.compose.foundation.layout.Box(
                    modifier = Modifier
                        .size(10.dp)
                        .background(dotColor, CircleShape)
                )
                Spacer(Modifier.width(8.dp))
                Text(label, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.weight(1f))
                when (state.shizukuState) {
                    ShizukuState.NOT_INSTALLED -> TextButton(onClick = {
                        val pkg = state.providerPackage
                        if (pkg != null) {
                            runCatching {
                                context.startActivity(
                                    context.packageManager.getLaunchIntentForPackage(pkg)
                                )
                            }
                        } else {
                            runCatching {
                                context.startActivity(
                                    android.content.Intent(
                                        android.content.Intent.ACTION_VIEW,
                                        android.net.Uri.parse("https://github.com/HmnDev-Tech/shevery")
                                    )
                                )
                            }
                        }
                    }) { Text(if (state.providerPackage != null) "Ouvrir" else "Installer") }
                    ShizukuState.SERVER_STOPPED -> TextButton(onClick = {
                        state.providerPackage?.let { pkg ->
                            runCatching {
                                context.startActivity(
                                    context.packageManager.getLaunchIntentForPackage(pkg)
                                )
                            }
                        }
                    }) { Text("Ouvrir") }
                    ShizukuState.WAITING_PERMISSION -> TextButton(onClick = {
                        viewModel.requestPermission()
                    }) { Text("Autoriser") }
                    ShizukuState.READY -> {}
                    else -> TextButton(onClick = { viewModel.connect() }) { Text("Reconnecter") }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = state.targetPackage,
                    onValueChange = { viewModel.repository.setTarget(it) },
                    label = { Text("Package cible") },
                    placeholder = { Text("com.vibe.container") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = onPickPackage) { Text("Lister") }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val pidText = if (state.targetPids.isEmpty()) "PID : inconnu" else
                    "PID : " + state.targetPids.sorted().joinToString(", ")
                Column(Modifier.weight(1f)) {
                    Text(pidText, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                    Text(
                        "${state.lineCount} lignes en memoire",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                if (state.capturing) {
                    Button(onClick = { viewModel.repository.stopCapture() }) { Text("Arreter") }
                } else {
                    Button(onClick = { viewModel.repository.startCapture() }) { Text("Capturer") }
                }
            }
        }
    }
}

@Composable
private fun FilterBar(state: LogUiState, viewModel: InspectorViewModel) {
    Column(Modifier.padding(horizontal = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = state.keyword,
                onValueChange = { viewModel.repository.setKeyword(it) },
                label = { Text("Rechercher...") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Auto-scroll", style = MaterialTheme.typography.labelSmall)
                Checkbox(
                    checked = state.autoScroll,
                    onCheckedChange = { viewModel.repository.setAutoScroll(it) }
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            LogLevel.entries.forEach { level ->
                FilterChip(
                    selected = level in state.levels,
                    onClick = { viewModel.repository.toggleLevel(level) },
                    label = { Text(level.label) }
                )
            }
        }
    }
}

@Composable
private fun LogList(
    state: LogUiState,
    selected: MutableList<Int>,
    onToggle: (Int) -> Unit
) {
    val listState = rememberLazyListState()
    LaunchedEffect(state.filtered.size, state.autoScroll) {
        if (state.autoScroll && state.filtered.isNotEmpty()) {
            listState.scrollToItem(state.filtered.size - 1)
        }
    }
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 8.dp)
    ) {
        items(state.filtered.size) { index ->
            val entry = state.filtered[index]
            LogRow(
                entry = entry,
                selected = index in selected,
                onClick = { onToggle(index) }
            )
        }
        item {
            Spacer(Modifier.heightIn(min = 16.dp))
        }
    }
}

@Composable
private fun LogRow(entry: LogEntry, selected: Boolean, onClick: () -> Unit) {
    val isError = entry.level == LogLevel.ERROR || entry.level == LogLevel.FATAL
    val background = when {
        selected -> MaterialTheme.colorScheme.primaryContainer
        isError -> Color(0x22F28B82)
        else -> Color.Transparent
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(background, RoundedCornerShape(4.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 2.dp)
    ) {
        Text(
            text = "${entry.timestamp} ${entry.pid}/${entry.tid} ${entry.level.label} ${entry.tag}",
            fontFamily = FontFamily.Monospace,
            fontSize = 10.sp,
            color = logColor(entry.level),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = entry.message,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            color = logColor(entry.level).copy(alpha = 0.95f),
            fontWeight = if (isError) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}

@Composable
private fun PackagePickerDialog(
    viewModel: InspectorViewModel,
    onDismiss: () -> Unit,
    onSelected: (String) -> Unit
) {
    var packages by remember { mutableStateOf<List<String>?>(null) }
    var query by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        packages = viewModel.listPackages()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Packages installes") },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Filtrer...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                LazyColumn(modifier = Modifier.heightIn(max = 400.dp)) {
                    val list = packages
                    when {
                        list == null -> item { Text("Chargement...") }
                        list.isEmpty() -> item { Text("Aucun package (Shizuku connecte ?)") }
                        else -> {
                            val filteredList = list.filter { it.contains(query, ignoreCase = true) }
                            items(filteredList.size) { index ->
                                val pkg = filteredList[index]
                                Text(
                                    text = pkg,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onSelected(pkg) }
                                        .padding(vertical = 8.dp, horizontal = 4.dp),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Fermer") }
        }
    )
}

private fun logColor(level: LogLevel): Color = when (level) {
    LogLevel.VERBOSE -> Color(0xFF9AA0A6)
    LogLevel.DEBUG -> Color(0xFF8AB4F8)
    LogLevel.INFO -> Color(0xFF81C995)
    LogLevel.WARN -> Color(0xFFFDD663)
    LogLevel.ERROR -> Color(0xFFF28B82)
    LogLevel.FATAL -> Color(0xFFFF6E6E)
}
