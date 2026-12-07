package com.vortex.inspector.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FormatListBulleted
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vortex.inspector.DiagnosticUiState
import com.vortex.inspector.InspectorViewModel
import com.vortex.inspector.diag.DiagnosticFinding
import com.vortex.inspector.diag.Severity
import com.vortex.inspector.logs.LogEntry
import com.vortex.inspector.logs.LogLevel
import com.vortex.inspector.logs.LogUiState
import com.vortex.inspector.shizuku.ShizukuState
import com.vortex.inspector.ui.theme.VortexColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

private const val APP_VERSION = "v1.2.0"

@Composable
fun InspectorScreen(state: LogUiState, viewModel: InspectorViewModel) {
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val diagnostic by viewModel.diagnostic.collectAsState()

    var tab by remember { mutableStateOf(0) }
    var showPackages by remember { mutableStateOf(false) }
    var detailEntry by remember { mutableStateOf<LogEntry?>(null) }

    val exportLogsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) viewModel.exportTo(uri)
    }
    val exportReportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) viewModel.exportReportTo(uri)
    }

    LaunchedEffect(state.statusMessage) {
        if (state.statusMessage.isNotBlank()) {
            snackbar.showSnackbar(state.statusMessage)
        }
    }

    Scaffold(
        containerColor = VortexColors.BgMain,
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .imePadding()
        ) {
            Header(
                state = state,
                onConnect = {
                    when (state.shizukuState) {
                        ShizukuState.WAITING_PERMISSION -> viewModel.requestPermission()
                        else -> viewModel.connect()
                    }
                }
            )
            TabBar(
                selected = tab,
                onSelect = { tab = it },
                anomalyCount = diagnostic.report?.anomalyCount ?: 0
            )
            when (tab) {
                0 -> InspectorTab(
                    state = state,
                    viewModel = viewModel,
                    onPickPackage = { showPackages = true },
                    onExportLogs = {
                        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                        val pkg = state.targetPackage.ifBlank { "logs" }
                        exportLogsLauncher.launch("vortex-inspector-$pkg-$stamp.log")
                    },
                    onShowDetail = { entry -> detailEntry = entry }
                )
                else -> DiagnosticTab(
                    state = state,
                    diagnostic = diagnostic,
                    viewModel = viewModel,
                    onExportReport = {
                        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                        val pkg = state.targetPackage.ifBlank { "logs" }
                        exportReportLauncher.launch("vortex-inspector-diagnostic-$pkg-$stamp.txt")
                    }
                )
            }
        }
    }

    if (showPackages) {
        PackagePickerDialog(
            viewModel = viewModel,
            onDismiss = { showPackages = false },
            onSelected = { pkg ->
                viewModel.repository.setTarget(pkg)
                showPackages = false
            }
        )
    }

    detailEntry?.let { entry ->
        LogDetailDialog(
            entry = entry,
            onCopy = { text, message ->
                clipboard.setText(AnnotatedString(text))
                scope.launch { snackbar.showSnackbar(message) }
            },
            onDismiss = { detailEntry = null }
        )
    }
}

@Composable
private fun Header(state: LogUiState, onConnect: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(VortexColors.BgMain)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .background(
                    Brush.linearGradient(
                        listOf(
                            VortexColors.AccentBlue.copy(alpha = 0.25f),
                            VortexColors.AccentPurple.copy(alpha = 0.25f)
                        )
                    ),
                    RoundedCornerShape(16.dp)
                )
                .border(1.dp, VortexColors.AccentBlue.copy(alpha = 0.35f), RoundedCornerShape(16.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Filled.Radar,
                contentDescription = null,
                tint = VortexColors.AccentBlue,
                modifier = Modifier.size(20.dp)
            )
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "Vortex Inspector",
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Box(
                    modifier = Modifier
                        .background(VortexColors.AccentPurple.copy(alpha = 0.15f), RoundedCornerShape(50))
                        .border(1.dp, VortexColors.AccentPurple.copy(alpha = 0.3f), RoundedCornerShape(50))
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        APP_VERSION,
                        color = VortexColors.AccentPurple,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
            Text(
                "Diagnostic système • ${state.provider}",
                color = VortexColors.TextSecondary,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        ProviderStatusButton(state = state, onClick = onConnect)
    }
}

@Composable
private fun ProviderStatusButton(state: LogUiState, onClick: () -> Unit) {
    val (dotColor, label) = when (state.shizukuState) {
        ShizukuState.READY -> VortexColors.StatusGreen to "${state.provider} : connecté"
        ShizukuState.WAITING_PERMISSION -> VortexColors.StatusAmber to "${state.provider} : permission requise"
        ShizukuState.SERVER_STOPPED -> VortexColors.StatusRed to "${state.provider} : serveur arrêté"
        ShizukuState.DEAD -> VortexColors.StatusRed to "${state.provider} : interrompu"
        ShizukuState.NOT_INSTALLED -> VortexColors.TextMuted to "${state.provider} : non installé"
    }
    val transition = rememberInfiniteTransition(label = "pulse")
    val alpha by transition.animateFloat(
        initialValue = 1f,
        targetValue = 0.45f,
        animationSpec = infiniteRepeatable(tween(1000), RepeatMode.Reverse),
        label = "pulseAlpha"
    )
    Row(
        modifier = Modifier
            .background(VortexColors.CardBg, RoundedCornerShape(14.dp))
            .border(1.dp, VortexColors.BorderSubtle, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .background(dotColor.copy(alpha = alpha), CircleShape)
        )
        Text(
            label,
            color = VortexColors.TextPrimary,
            fontWeight = FontWeight.Medium,
            fontSize = 11.sp
        )
    }
}

@Composable
private fun TabBar(selected: Int, onSelect: (Int) -> Unit, anomalyCount: Int) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .background(VortexColors.CardBg, RoundedCornerShape(18.dp))
            .border(1.dp, VortexColors.BorderSubtle, RoundedCornerShape(18.dp))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        TabItem(
            label = "Inspecteur",
            selected = selected == 0,
            modifier = Modifier.weight(1f),
            onClick = { onSelect(0) }
        )
        TabItem(
            label = if (anomalyCount > 0) "Diagnostic ($anomalyCount)" else "Diagnostic",
            selected = selected == 1,
            modifier = Modifier.weight(1f),
            onClick = { onSelect(1) }
        )
    }
}

@Composable
private fun TabItem(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .background(
                if (selected) VortexColors.AccentBlue.copy(alpha = 0.2f) else Color.Transparent,
                RoundedCornerShape(14.dp)
            )
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (selected) VortexColors.AccentBlue else VortexColors.TextSecondary,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            fontSize = 12.sp
        )
    }
}

@Composable
private fun InspectorTab(
    state: LogUiState,
    viewModel: InspectorViewModel,
    onPickPackage: () -> Unit,
    onExportLogs: () -> Unit,
    onShowDetail: (LogEntry) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        CaptureCard(
            state = state,
            viewModel = viewModel,
            onPickPackage = onPickPackage,
            onExportLogs = onExportLogs
        )
        FilterCard(state = state, viewModel = viewModel)
        LogStreamCard(state = state, onShowDetail = onShowDetail)
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun CaptureCard(
    state: LogUiState,
    viewModel: InspectorViewModel,
    onPickPackage: () -> Unit,
    onExportLogs: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(VortexColors.CardBg, RoundedCornerShape(24.dp))
            .border(1.dp, VortexColors.BorderSubtle, RoundedCornerShape(24.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    Icons.Filled.GpsFixed,
                    contentDescription = null,
                    tint = VortexColors.AccentBlue,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    "PACKAGE CIBLE",
                    color = VortexColors.TextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace
                )
            }
            val pidText = when {
                state.targetPids.isNotEmpty() ->
                    "PID : " + state.targetPids.sorted().joinToString(", ")
                state.capturing -> "PID : détection..."
                else -> "PID : inconnu"
            }
            Box(
                modifier = Modifier
                    .background(VortexColors.BgMain, RoundedCornerShape(10.dp))
                    .border(1.dp, VortexColors.BorderSubtle, RoundedCornerShape(10.dp))
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text(
                    pidText,
                    color = VortexColors.TextPrimary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp
                )
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = state.targetPackage,
                onValueChange = { viewModel.repository.setTarget(it) },
                placeholder = {
                    Text("ex: com.vortex.droid", color = VortexColors.TextMuted, fontSize = 12.sp)
                },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                textStyle = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = FontFamily.Monospace,
                    color = Color.White,
                    fontSize = 12.sp
                ),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = VortexColors.AccentPurple,
                    unfocusedBorderColor = VortexColors.BorderSubtle,
                    focusedContainerColor = VortexColors.BgMain,
                    unfocusedContainerColor = VortexColors.BgMain,
                    cursorColor = VortexColors.AccentPurple
                ),
                modifier = Modifier.weight(1f)
            )
            OutlinedButton(
                onClick = onPickPackage,
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = VortexColors.BgMain,
                    contentColor = VortexColors.AccentPurple
                ),
                border = BorderStroke(1.dp, VortexColors.BorderSubtle)
            ) {
                Icon(
                    Icons.Filled.FormatListBulleted,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text("Lister", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${state.lineCount} lignes en mémoire",
                color = VortexColors.TextSecondary,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                modifier = Modifier.weight(1f)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                IconActionButton(
                    icon = if (state.paused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                    description = if (state.paused) "Reprendre" else "Pause",
                    tint = VortexColors.TextPrimary
                ) { viewModel.repository.togglePause() }
                IconActionButton(
                    icon = Icons.Filled.ContentCopy,
                    description = "Copier",
                    tint = VortexColors.TextPrimary
                ) {
                    val text = viewModel.copyText(emptyList())
                    if (text.isNotBlank()) {
                        clipboard.setText(AnnotatedString(text))
                    }
                }
                IconActionButton(
                    icon = Icons.Filled.Download,
                    description = "Exporter",
                    tint = VortexColors.AccentBlue,
                    onClick = onExportLogs
                )
                IconActionButton(
                    icon = Icons.Filled.Close,
                    description = "Vider",
                    tint = VortexColors.TextMuted
                ) { viewModel.repository.clearBuffer() }
            }
        }

        Button(
            onClick = {
                if (state.capturing) viewModel.repository.stopCapture() else viewModel.repository.startCapture()
            },
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = VortexColors.AccentPurple,
                contentColor = VortexColors.BgMain
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(
                if (state.capturing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription = null,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                if (state.capturing) "Arrêter la capture" else "Capturer en direct",
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp
            )
        }
    }
}

@Composable
private fun IconActionButton(
    icon: ImageVector,
    description: String,
    tint: Color,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(34.dp)
            .background(VortexColors.BgMain, RoundedCornerShape(12.dp))
            .border(1.dp, VortexColors.BorderSubtle, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = description, tint = tint, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun FilterCard(state: LogUiState, viewModel: InspectorViewModel) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(VortexColors.CardBg, RoundedCornerShape(24.dp))
            .border(1.dp, VortexColors.BorderSubtle, RoundedCornerShape(24.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = state.keyword,
                onValueChange = { viewModel.repository.setKeyword(it) },
                placeholder = {
                    Text(
                        "Rechercher un tag, PID ou message...",
                        color = VortexColors.TextMuted,
                        fontSize = 12.sp
                    )
                },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                textStyle = MaterialTheme.typography.bodySmall.copy(color = Color.White, fontSize = 12.sp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = VortexColors.AccentBlue,
                    unfocusedBorderColor = VortexColors.BorderSubtle,
                    focusedContainerColor = VortexColors.BgMain,
                    unfocusedContainerColor = VortexColors.BgMain,
                    cursorColor = VortexColors.AccentBlue
                ),
                modifier = Modifier.weight(1f)
            )
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    "Auto-scroll",
                    color = VortexColors.TextPrimary,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium
                )
                Switch(
                    checked = state.autoScroll,
                    onCheckedChange = { viewModel.repository.setAutoScroll(it) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = VortexColors.AccentPurple,
                        checkedTrackColor = VortexColors.AccentPurple.copy(alpha = 0.3f),
                        uncheckedThumbColor = VortexColors.TextMuted,
                        uncheckedTrackColor = VortexColors.BgMain
                    )
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            LogLevel.entries.forEach { level ->
                val selected = state.levels.isEmpty() || level in state.levels
                LevelButton(
                    level = level,
                    selected = selected,
                    modifier = Modifier.weight(1f),
                    onClick = { viewModel.repository.toggleLevel(level) }
                )
            }
        }
    }
}

@Composable
private fun LevelButton(level: LogLevel, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val tint = logColor(level)
    Box(
        modifier = modifier
            .background(
                if (selected) tint.copy(alpha = 0.18f) else VortexColors.BgMain,
                RoundedCornerShape(12.dp)
            )
            .border(
                1.dp,
                if (selected) tint else VortexColors.BorderSubtle,
                RoundedCornerShape(12.dp)
            )
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            level.label,
            color = if (selected) tint else VortexColors.TextMuted,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp
        )
    }
}

@Composable
private fun LogStreamCard(state: LogUiState, onShowDetail: (LogEntry) -> Unit) {
    val listState = rememberLazyListState()
    LaunchedEffect(state.filtered.size, state.autoScroll) {
        if (state.autoScroll && state.filtered.isNotEmpty()) {
            listState.scrollToItem(state.filtered.size - 1)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "FLUX LOGCAT • TOUCHER UNE LIGNE POUR INSPECTER",
                color = VortexColors.TextSecondary,
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp,
                modifier = Modifier.weight(1f)
            )
            Text(
                "${state.filtered.size} affichées",
                color = VortexColors.AccentBlue,
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 320.dp)
                .background(VortexColors.StreamBg, RoundedCornerShape(24.dp))
                .border(1.dp, VortexColors.BorderSubtle, RoundedCornerShape(24.dp))
                .padding(10.dp)
        ) {
            if (state.filtered.isEmpty()) {
                Text(
                    if (state.capturing) "En attente de logs..." else "Aucun log — lance la capture.",
                    color = VortexColors.TextMuted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    modifier = Modifier.align(Alignment.Center)
                )
            } else {
                LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(state.filtered.size) { index ->
                        val entry = state.filtered[index]
                        LogRow(entry = entry, onClick = { onShowDetail(entry) })
                    }
                    item { Spacer(Modifier.height(8.dp)) }
                }
            }
        }
    }
}

@Composable
private fun LogRow(entry: LogEntry, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                if (entry.level == LogLevel.ERROR || entry.level == LogLevel.FATAL) {
                    VortexColors.StatusRed.copy(alpha = 0.08f)
                } else {
                    Color.Transparent
                },
                RoundedCornerShape(8.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 3.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                entry.timestamp,
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp,
                color = VortexColors.TextMuted
            )
            Text(
                "${entry.pid}/${entry.tid}",
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp,
                color = VortexColors.TextSecondary
            )
            Text(
                entry.level.label,
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = logColor(entry.level)
            )
            Text(
                entry.tag,
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp,
                color = logColor(entry.level),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            entry.message,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            color = logColor(entry.level).copy(alpha = 0.95f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun LogDetailDialog(
    entry: LogEntry,
    onCopy: (String, String) -> Unit,
    onDismiss: () -> Unit
) {
    val fullText =
        "${entry.timestamp} ${entry.pid}/${entry.tid} ${entry.level.label} ${entry.tag}: ${entry.message}"
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = VortexColors.CardBg,
        titleContentColor = Color.White,
        textContentColor = VortexColors.TextPrimary,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    entry.level.label,
                    color = logColor(entry.level),
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    entry.tag,
                    color = Color.White,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 14.sp
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "PID ${entry.pid} • TID ${entry.tid} • ${entry.timestamp}",
                    color = VortexColors.TextSecondary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp
                )
                Text(
                    entry.message,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onCopy(fullText, "Ligne copiée") }) { Text("Copier") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Fermer") }
        }
    )
}

@Composable
private fun DiagnosticTab(
    state: LogUiState,
    diagnostic: DiagnosticUiState,
    viewModel: InspectorViewModel,
    onExportReport: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(VortexColors.CardBg, RoundedCornerShape(24.dp))
                .border(1.dp, VortexColors.BorderSubtle, RoundedCornerShape(24.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "Diagnostic intelligent",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    Text(
                        "Analyse heuristique des logs capturés pour " +
                            state.targetPackage.ifBlank { "(aucun package)" },
                        color = VortexColors.TextSecondary,
                        fontSize = 11.sp
                    )
                }
                val report = diagnostic.report
                if (report != null) {
                    val color = if (report.anomalyCount > 0) VortexColors.StatusRed else VortexColors.StatusGreen
                    Box(
                        modifier = Modifier
                            .background(color.copy(alpha = 0.15f), RoundedCornerShape(10.dp))
                            .border(1.dp, color.copy(alpha = 0.3f), RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            if (report.anomalyCount > 0) "${report.anomalyCount} anomalie(s)" else "RAS",
                            color = color,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            if (diagnostic.scanning) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            diagnostic.stepLabel,
                            color = VortexColors.AccentBlue,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            "${(diagnostic.progress * 100).toInt()}%",
                            color = VortexColors.AccentBlue,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .background(VortexColors.BgMain, RoundedCornerShape(50))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(diagnostic.progress.coerceIn(0.02f, 1f))
                                .height(6.dp)
                                .background(
                                    Brush.horizontalGradient(
                                        listOf(VortexColors.AccentBlue, VortexColors.AccentPurple)
                                    ),
                                    RoundedCornerShape(50)
                                )
                        )
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { viewModel.runDiagnostic() },
                    enabled = !diagnostic.scanning && state.entries.isNotEmpty(),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = VortexColors.AccentBlue,
                        contentColor = VortexColors.BgMain
                    ),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        Icons.Filled.AutoAwesome,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (diagnostic.scanning) "Analyse..." else "Lancer un diagnostic complet",
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }
                OutlinedButton(
                    onClick = onExportReport,
                    enabled = diagnostic.report != null,
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = VortexColors.BgMain,
                        contentColor = VortexColors.TextPrimary
                    ),
                    border = BorderStroke(1.dp, VortexColors.BorderSubtle)
                ) {
                    Icon(
                        Icons.Filled.Description,
                        contentDescription = null,
                        tint = VortexColors.AccentPurple,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Rapport", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        val report = diagnostic.report
        if (report == null && !diagnostic.scanning) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(VortexColors.CardBg, RoundedCornerShape(24.dp))
                    .border(1.dp, VortexColors.BorderSubtle, RoundedCornerShape(24.dp))
                    .padding(20.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "Capture des logs d'abord, puis lance un diagnostic pour détecter crashs, " +
                        "kills process, untrusted touch et échecs Binder.",
                    color = VortexColors.TextSecondary,
                    fontSize = 12.sp
                )
            }
        }

        report?.findings?.forEach { finding ->
            FindingCard(finding = finding)
        }

        if (report != null && report.findings.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(VortexColors.CardBg, RoundedCornerShape(24.dp))
                    .border(1.dp, VortexColors.StatusGreen.copy(alpha = 0.4f), RoundedCornerShape(24.dp))
                    .padding(20.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "Aucune anomalie détectée dans les ${report.analyzedLines} lignes analysées.",
                    color = VortexColors.StatusGreen,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun FindingCard(finding: DiagnosticFinding) {
    val accent = when (finding.severity) {
        Severity.CRITICAL -> VortexColors.StatusRed
        Severity.WARNING -> VortexColors.StatusAmber
        Severity.INFO -> VortexColors.AccentBlue
    }
    val icon = when (finding.id) {
        "process_kill", "crash" -> Icons.Filled.LocalFireDepartment
        "untrusted_touch" -> Icons.Filled.PanTool
        else -> Icons.Filled.Warning
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(VortexColors.CardBg, RoundedCornerShape(24.dp))
            .border(1.dp, accent.copy(alpha = 0.4f), RoundedCornerShape(24.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .background(accent.copy(alpha = 0.15f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
            }
            Column {
                Text(
                    "${finding.severity.label.uppercase()} • ${severityTag(finding.id)}",
                    color = accent,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    finding.title,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp
                )
            }
        }
        Text(
            finding.description,
            color = VortexColors.TextPrimary,
            fontSize = 12.sp
        )
        if (finding.evidence.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(VortexColors.StreamBg, RoundedCornerShape(16.dp))
                    .border(1.dp, VortexColors.BorderSubtle, RoundedCornerShape(16.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                finding.evidence.forEach { line ->
                    Text(
                        line,
                        color = VortexColors.TextPrimary,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(VortexColors.BgMain, RoundedCornerShape(16.dp))
                .border(1.dp, VortexColors.BorderSubtle, RoundedCornerShape(16.dp))
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                "PATCH RECOMMANDÉ",
                color = VortexColors.StatusGreen,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace
            )
            Text(
                finding.recommendation,
                color = VortexColors.TextPrimary,
                fontSize = 12.sp
            )
        }
    }
}

private fun severityTag(findingId: String): String = when (findingId) {
    "process_kill" -> "OOM / Kill"
    "untrusted_touch" -> "InputDispatcher"
    "crash" -> "Crash"
    "binder_failure" -> "Binder"
    else -> "Anomalie"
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
        containerColor = VortexColors.CardBg,
        titleContentColor = Color.White,
        textContentColor = VortexColors.TextPrimary,
        title = { Text("Packages installés") },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Filtrer...", color = VortexColors.TextMuted) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    textStyle = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                        color = Color.White
                    ),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = VortexColors.AccentPurple,
                        unfocusedBorderColor = VortexColors.BorderSubtle,
                        focusedContainerColor = VortexColors.BgMain,
                        unfocusedContainerColor = VortexColors.BgMain,
                        cursorColor = VortexColors.AccentPurple
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                LazyColumn(modifier = Modifier.heightIn(max = 400.dp)) {
                    val list = packages
                    when {
                        list == null -> item { Text("Chargement...", color = VortexColors.TextSecondary) }
                        list.isEmpty() -> item {
                            Text(
                                "Aucun package (${viewModel.repository.state.value.provider} connecté ?)",
                                color = VortexColors.TextSecondary
                            )
                        }
                        else -> {
                            val filteredList = list.filter { it.contains(query, ignoreCase = true) }
                            items(filteredList.size) { index ->
                                val pkg = filteredList[index]
                                Text(
                                    text = pkg,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    color = VortexColors.TextPrimary,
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
            TextButton(onClick = onDismiss) { Text("Fermer", color = VortexColors.AccentBlue) }
        }
    )
}

private fun logColor(level: LogLevel): Color = when (level) {
    LogLevel.VERBOSE -> VortexColors.TextMuted
    LogLevel.DEBUG -> VortexColors.AccentBlue
    LogLevel.INFO -> VortexColors.StatusGreen
    LogLevel.WARN -> VortexColors.StatusAmber
    LogLevel.ERROR -> VortexColors.StatusRed
    LogLevel.FATAL -> Color(0xFFFF6E6E)
}
