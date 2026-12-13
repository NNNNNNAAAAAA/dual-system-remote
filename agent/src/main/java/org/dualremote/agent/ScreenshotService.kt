package org.dualremote.agent

import android.content.Context
import android.os.Binder
import android.graphics.Bitmap
import android.os.Build
import android.os.IBinder
import android.view.Display
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.util.Log
import org.dualremote.bridge.ScreenshotWire
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

class ScreenshotService(context: Context) : IScreenshotCapture.Stub() {
    private val clientUid = context.applicationInfo.uid

    override fun capture(output: ParcelFileDescriptor, preferJpeg: Boolean): Boolean =
        ParcelFileDescriptor.AutoCloseOutputStream(output).use { target ->
            if (Binder.getCallingUid() != clientUid) return false
            val identity = Binder.clearCallingIdentity()
            try {
                val start = SystemClock.elapsedRealtime()
                val bitmap = if (Build.VERSION.SDK_INT >= 34) WindowScreenshot.get() else null
                Log.d("DualRemoteShot", "Native frame " + (bitmap != null) + " in " + (SystemClock.elapsedRealtime() - start) + " ms")
                if (bitmap == null) {
                    captureWithCommand(target)
                } else {
                    try {
                        val format = if (preferJpeg) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG
                        bitmap.compress(format, 88, target)
                    } finally {
                        bitmap.recycle()
                    }
                }
            } finally {
                Binder.restoreCallingIdentity(identity)
            }
        }

    private fun captureWithCommand(target: java.io.OutputStream): Boolean = runCatching {
        val process = ProcessBuilder("/system/bin/timeout", "8", "/system/bin/screencap", "-p")
            .redirectError(File("/dev/null")).start()
        try {
            ScreenshotWire.copyCapture(process.inputStream, target) &&
                process.waitFor(1, TimeUnit.SECONDS) && process.exitValue() == 0
        } finally {
            process.inputStream.close()
            if (process.isAlive) process.destroyForcibly()
        }
    }.onFailure { Log.d("DualRemoteShot", "Capture stream failed: " + it.javaClass.simpleName) }
        .getOrDefault(false)

    override fun destroy() {
        val caller = Binder.getCallingUid()
        if (caller == clientUid || caller == Process.myUid() || caller == 0) exitProcess(0)
    }
}


// WindowManager enforces the shell's screen-read permission and uses default capture flags.
private object WindowScreenshot {
    private class Api {
        private val screen = Class.forName("android.window.ScreenCapture")
        private val args = Class.forName("android.window.ScreenCapture\$CaptureArgs")
        private val listener = Class.forName("android.window.ScreenCapture\$ScreenCaptureListener")
        private val buffer = Class.forName("android.window.ScreenCapture\$ScreenshotHardwareBuffer")
        private val createListener = screen.getMethod("createSyncCaptureListener")
        private val readBuffer = createListener.returnType.getMethod("getBuffer")
        private val asBitmap = buffer.getMethod("asBitmap")
        private val release = buffer.getMethod("getHardwareBuffer")
        private val window = Class.forName("android.view.IWindowManager")
        private val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java)
            .invoke(null, "window")
        private val manager = Class.forName("android.view.IWindowManager\$Stub").getMethod("asInterface", IBinder::class.java)
            .invoke(null, binder)
        private val capture = window.getMethod("captureDisplay", Int::class.javaPrimitiveType, args, listener)

        fun get(): Bitmap? {
            val callback = createListener.invoke(null) ?: return null
            capture.invoke(manager, Display.DEFAULT_DISPLAY, null, callback)
            val result = readBuffer.invoke(callback) ?: return null
            val pixels = release.invoke(result) as? AutoCloseable
            return try {
                asBitmap.invoke(result) as? Bitmap
            } finally {
                pixels?.close()
            }
        }
    }

    private val api by lazy {
        runCatching { Api() }.onFailure { Log.d("DualRemoteShot", "Window capture unavailable: " + it.javaClass.simpleName) }
            .getOrNull()
    }

    fun get(): Bitmap? = runCatching { api?.get() }
        .onFailure { Log.d("DualRemoteShot", "Window capture failed: " + (it.cause ?: it).javaClass.simpleName) }
        .getOrNull()
}
