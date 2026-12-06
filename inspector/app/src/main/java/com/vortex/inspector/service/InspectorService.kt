package com.vortex.inspector.service

import android.os.ParcelFileDescriptor
import android.util.Log
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class InspectorService : IInspectorService.Stub() {

    private val pool = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "inspector-worker").apply { isDaemon = true }
    }

    override fun ping(): Boolean = true

    override fun exec(cmd: Array<out String>, timeoutMs: Long): String {
        return try {
            val process = ProcessBuilder(*cmd).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().use { reader -> reader.readText() }
            if (!process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
                process.destroyForcibly()
                "$output\n[inspector] timeout apres ${timeoutMs} ms"
            } else {
                output
            }
        } catch (t: Throwable) {
            "[inspector] erreur: ${t.message ?: t.javaClass.simpleName}"
        }
    }

    override fun stream(cmd: Array<out String>): ParcelFileDescriptor {
        val pipe = ParcelFileDescriptor.createPipe()
        val readEnd = pipe[0]
        val writeEnd = pipe[1]
        pool.execute {
            var process: Process? = null
            try {
                process = ProcessBuilder(*cmd).start()
                FileOutputStream(writeEnd.fileDescriptor).use { out ->
                    process.inputStream.copyTo(out, BUFFER_SIZE)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "flux termine: ${t.message ?: t.javaClass.simpleName}")
            } finally {
                process?.destroy()
                runCatching { writeEnd.close() }
            }
        }
        return readEnd
    }

    override fun destroy() {
        pool.shutdownNow()
        System.exit(0)
    }

    private companion object {
        const val TAG = "InspectorService"
        const val BUFFER_SIZE = 8192
    }
}
