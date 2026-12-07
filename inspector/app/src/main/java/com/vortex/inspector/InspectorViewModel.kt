package com.vortex.inspector

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vortex.inspector.diag.DiagnosticReport
import com.vortex.inspector.logs.LogRepository
import com.vortex.inspector.shizuku.ShizukuManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class DiagnosticUiState(
    val scanning: Boolean = false,
    val progress: Float = 0f,
    val stepLabel: String = "",
    val report: DiagnosticReport? = null
)

class InspectorViewModel(application: Application) : AndroidViewModel(application) {

    private val manager = ShizukuManager(application)
    val repository = LogRepository(manager, viewModelScope)

    private val _diagnostic = MutableStateFlow(DiagnosticUiState())
    val diagnostic: StateFlow<DiagnosticUiState> = _diagnostic.asStateFlow()

    init {
        manager.listener = { newState -> repository.onShizukuState(newState) }
        manager.initialize()
        manager.startMonitor(viewModelScope)
    }

    fun checkConnectionNow() {
        manager.checkConnection()
    }

    fun requestPermission() {
        manager.requestPermission()
    }

    fun connect() {
        manager.ensureService()
    }

    suspend fun listPackages(): List<String> = withContext(Dispatchers.IO) {
        repository.listThirdPartyPackages()
    }

    fun runDiagnostic() {
        if (_diagnostic.value.scanning) return
        val snapshot = repository.state.value
        _diagnostic.value = DiagnosticUiState(scanning = true, progress = 0f)
        viewModelScope.launch(Dispatchers.Default) {
            val entries = repository.snapshotEntries()
            val report = runNativeDiagnostic(entries, snapshot.targetPackage)
                ?: com.vortex.inspector.diag.DiagnosticAnalyzer.analyze(
                    entries = entries,
                    targetPackage = snapshot.targetPackage
                ) { progress, step ->
                    _diagnostic.value = _diagnostic.value.copy(progress = progress, stepLabel = step)
                }
            _diagnostic.value = DiagnosticUiState(
                scanning = false,
                progress = 1f,
                stepLabel = "",
                report = report
            )
        }
    }

    private fun runNativeDiagnostic(
        entries: List<com.vortex.inspector.logs.LogEntry>,
        targetPackage: String
    ): DiagnosticReport? {
        val findings = com.vortex.inspector.logs.NativeCore.analyze(entries, targetPackage)
            ?: return null
        return DiagnosticReport(
            targetPackage = targetPackage,
            analyzedLines = entries.size,
            generatedAt = System.currentTimeMillis(),
            findings = findings.map { finding ->
                com.vortex.inspector.diag.DiagnosticFinding(
                    id = finding.id,
                    severity = com.vortex.inspector.diag.Severity.values()[
                        finding.severity.coerceIn(0, com.vortex.inspector.diag.Severity.values().size - 1)
                    ],
                    title = finding.title,
                    description = finding.description,
                    recommendation = finding.recommendation,
                    evidence = finding.evidence
                )
            }
        )
    }

    fun clearDiagnostic() {
        if (!_diagnostic.value.scanning) {
            _diagnostic.value = DiagnosticUiState()
        }
    }

    fun exportTo(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val content = repository.exportText(emptyList())
                getApplication<Application>().contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(content.toByteArray(Charsets.UTF_8))
                }
            }
        }
    }

    fun exportReportTo(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val report = _diagnostic.value.report ?: return@launch
                getApplication<Application>().contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(report.toText().toByteArray(Charsets.UTF_8))
                }
            }
        }
    }

    fun copyText(indices: List<Int>): String = repository.entriesText(indices)

    override fun onCleared() {
        repository.stopCapture()
        manager.release()
        super.onCleared()
    }
}
