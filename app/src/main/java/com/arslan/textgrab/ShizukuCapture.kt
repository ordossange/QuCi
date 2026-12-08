package com.arslan.textgrab

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.ParcelFileDescriptor
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku
import java.util.concurrent.TimeUnit

// Screen capture via Shizuku: runs `screencap -p` as shell (uid 2000), so it
// survives ColorOS resetting the accessibility service on every app update.
object ShizukuCapture {

    // Binder available AND permission already granted.
    fun isReady(): Boolean = runCatching {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == 0
    }.getOrDefault(false)

    fun isBinderAlive(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    fun requestPermission(requestCode: Int) {
        runCatching { Shizuku.requestPermission(requestCode) }
    }

    // Blocking; call from a background thread. Returns null on any failure so
    // callers can fall back to the accessibility capture path.
    fun capture(): Bitmap? {
        if (!isBinderAlive()) return null
        return runCatching {
            val service = IShizukuService.Stub.asInterface(Shizuku.getBinder())
            val process = service.newProcess(arrayOf("screencap", "-p"), null, null)
            try {
                val fd = process.inputStream
                val bitmap = ParcelFileDescriptor.AutoCloseInputStream(fd).use {
                    BitmapFactory.decodeStream(it)
                }
                process.waitFor()
                if (bitmap == null) null else bitmap
            } finally {
                runCatching { process.destroy() }
            }
        }.getOrNull()
    }
}
