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
        !isShizukuInstalled() -> ShizukuState.NOT_INSTALLED
        !runCatching { Shizuku.pingBinder() }.getOrDefault(false) -> ShizukuState.SERVER_STOPPED
        runCatching { Shizuku.checkSelfPermission() }
            .getOrDefault(PackageManager.PERMISSION_DENIED) != PackageManager.PERMISSION_GRANTED ->
            ShizukuState.WAITING_PERMISSION
        else -> ShizukuState.READY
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

    fun exec(cmd: Array<String>, timeoutMs: Long): Result<String> {
        val service = serviceRef.get()
            ?: return Result.failure(IllegalStateException("Service Shizuku non connecte"))
        return runCatching { service.exec(cmd, timeoutMs).orEmpty() }
    }

    fun stream(cmd: Array<String>): Result<ParcelFileDescriptor> {
        val service = serviceRef.get()
            ?: return Result.failure(IllegalStateException("Service Shizuku non connecte"))
        return runCatching {
            service.stream(cmd) ?: throw IllegalStateException("Flux indisponible")
        }
    }

    fun release() {
        runCatching { Shizuku.removeRequestPermissionResultListener(permissionListener) }
        if (bound.compareAndSet(true, false)) {
            runCatching { Shizuku.unbindUserService(userServiceArgs, connection, true) }
        }
        serviceRef.set(null)
    }

    private fun isShizukuInstalled(): Boolean = try {
        context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
        true
    } catch (_: Throwable) {
        false
    }

    private fun notify(state: ShizukuState) {
        listener?.invoke(state)
    }

    private companion object {
        const val SHIZUKU_PACKAGE = "moe.shizuku.manager"
        const val REQUEST_CODE = 1001
    }
}
