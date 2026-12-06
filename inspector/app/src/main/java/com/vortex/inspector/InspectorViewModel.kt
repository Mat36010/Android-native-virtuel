package com.vortex.inspector

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vortex.inspector.logs.LogRepository
import com.vortex.inspector.shizuku.ShizukuManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class InspectorViewModel(application: Application) : AndroidViewModel(application) {

    private val manager = ShizukuManager(application)
    val repository = LogRepository(manager, viewModelScope)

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

    fun copyText(indices: List<Int>): String = repository.entriesText(indices)

    override fun onCleared() {
        repository.stopCapture()
        manager.release()
        super.onCleared()
    }
}
