package com.vortex.inspector.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.ParcelFileDescriptor
import com.vortex.inspector.service.IInspectorService
import com.vortex.inspector.service.InspectorService
import rikka.shizuku.Shizuku
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

enum class ShizukuState {
    NOT_INSTALLED,
    SERVER_STOPPED,
    WAITING_PERMISSION,
    READY,
    DEAD
}

class ShizukuManager(private val context: Context) {

    var listener: ((ShizukuState) -> Unit)? = null

    private val serviceRef = AtomicReference<IInspectorService?>(null)
    private val bound = AtomicBoolean(false)
    private var monitorJob: Job? = null
    private var lastNotified: ShizukuState? = null

    private val userServiceArgs =
        Shizuku.UserServiceArgs(ComponentName(context, InspectorService::class.java))
            .processNameSuffix("service")
            .debuggable(false)
            .version(1)

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            serviceRef.set(
                if (binder != null && binder.pingBinder()) {
                    IInspectorService.Stub.asInterface(binder)
                } else {
                    null
                }
            )
            notify(refreshState())
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            serviceRef.set(null)
            notify(ShizukuState.DEAD)
        }
    }

    private val permissionListener =
        Shizuku.OnRequestPermissionResultListener { _, grantResult ->
            notify(refreshState())
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                ensureService()
            }
        }

    fun initialize() {
        Shizuku.addRequestPermissionResultListener(permissionListener)
        Shizuku.addBinderReceivedListenerSticky {
            notify(refreshState())
            if (runCatching { Shizuku.checkSelfPermission() }
                    .getOrDefault(PackageManager.PERMISSION_DENIED) == PackageManager.PERMISSION_GRANTED) {
                ensureService()
            }
        }
        Shizuku.addBinderDeadListener {
            serviceRef.set(null)
            notify(ShizukuState.DEAD)
        }
        notify(refreshState())
    }

    fun refreshState(): ShizukuState = when {
        !isProviderInstalled() -> ShizukuState.NOT_INSTALLED
        !runCatching { Shizuku.pingBinder() }.getOrDefault(false) -> ShizukuState.SERVER_STOPPED
        runCatching { Shizuku.checkSelfPermission() }
            .getOrDefault(PackageManager.PERMISSION_DENIED) != PackageManager.PERMISSION_GRANTED ->
            ShizukuState.WAITING_PERMISSION
        else -> ShizukuState.READY
    }

    fun isProviderInstalled(): Boolean = providerPackage() != null

    fun providerPackage(): String? = when {
        isPackageInstalled(PROVIDERS[0]) -> PROVIDERS[0]
        else -> PROVIDERS.drop(1).firstOrNull { isPackageInstalled(it) }
    }

    fun providerLabel(): String = when (providerPackage()) {
        null, PROVIDERS[0] -> "Shizuku"
        else -> "Shevery"
    }

    private fun isPackageInstalled(pkg: String): Boolean = try {
        context.packageManager.getPackageInfo(pkg, 0)
        true
    } catch (_: Throwable) {
        false
    }

    fun requestPermission() {
        if (runCatching { Shizuku.pingBinder() }.getOrDefault(false)) {
            Shizuku.requestPermission(REQUEST_CODE)
        } else {
            notify(refreshState())
        }
    }

    fun ensureService() {
        if (serviceRef.get() != null) return
        if (bound.compareAndSet(false, true)) {
            runCatching { Shizuku.bindUserService(userServiceArgs, connection) }
                .onFailure {
                    bound.set(false)
                    serviceRef.set(null)
                    notify(ShizukuState.DEAD)
                }
        }
    }

    fun startMonitor(scope: CoroutineScope) {
        if (monitorJob?.isActive == true) return
        monitorJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                delay(MONITOR_INTERVAL_MS)
                runCatching { checkConnection() }
            }
        }
    }

    fun stopMonitor() {
        monitorJob?.cancel()
        monitorJob = null
    }

    fun checkConnection() {
        val state = refreshState()
        when (state) {
            ShizukuState.READY -> {
                val service = serviceRef.get()
                when {
                    service == null -> ensureService()
                    !isServiceAlive(service) -> {
                        dropService()
                        notify(ShizukuState.DEAD)
                        ensureService()
                    }
                }
            }
            else -> notify(state)
        }
    }

    private fun isServiceAlive(service: IInspectorService): Boolean =
        runCatching { service.ping() }.getOrDefault(false)

    private fun dropService() {
        serviceRef.set(null)
        if (bound.compareAndSet(true, false)) {
            runCatching { Shizuku.unbindUserService(userServiceArgs, connection, true) }
        }
    }

    private fun obtainService(): IInspectorService? {
        val current = serviceRef.get()
        if (current != null && isServiceAlive(current)) return current
        if (current != null) {
            dropService()
            notify(ShizukuState.DEAD)
        }
        ensureService()
        return serviceRef.get()
    }

    fun ensureConnected(): Boolean {
        if (refreshState() != ShizukuState.READY) return false
        if (serviceRef.get() == null) ensureService()
        return serviceRef.get() != null
    }

    fun exec(cmd: Array<String>, timeoutMs: Long): Result<String> {
        val service = obtainService()
            ?: return Result.failure(IllegalStateException("Service Shizuku non connecte"))
        return runCatching { service.exec(cmd, timeoutMs).orEmpty() }
            .onFailure { dropService() }
    }

    fun stream(cmd: Array<String>): Result<ParcelFileDescriptor> {
        val service = obtainService()
            ?: return Result.failure(IllegalStateException("Service Shizuku non connecte"))
        return runCatching {
            service.stream(cmd) ?: throw IllegalStateException("Flux indisponible")
        }.onFailure { dropService() }
    }

    fun release() {
        stopMonitor()
        runCatching { Shizuku.removeRequestPermissionResultListener(permissionListener) }
        dropService()
    }

    private fun notify(state: ShizukuState) {
        if (state == lastNotified) return
        lastNotified = state
        listener?.invoke(state)
    }

    private companion object {
        const val REQUEST_CODE = 1001
        const val MONITOR_INTERVAL_MS = 3000L

        val PROVIDERS = arrayOf(
            "moe.shizuku.manager",
            "com.hamondev.shevery",
            "com.shevery.app"
        )
    }
}
