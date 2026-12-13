package org.dualremote.agent

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.io.File

// Session and binding callbacks are managed on the main thread.
internal object TvScreenshot {
    private val capturing = Mutex()
    private var current: Session? = null

    fun prewarm(context: Context) {
        runCatching { session(context.applicationContext) }
    }

    suspend fun capture(context: Context, preferJpeg: Boolean): File? {
        if (!capturing.tryLock()) return null
        val started = SystemClock.elapsedRealtime()
        try {
            val session = session(context)
            val remote = withTimeoutOrNull(20_000) { session.ready.await() }
            if (remote == null) {
                release(session)
                Log.d("DualRemoteShot", "Capture service startup timed out")
                return null
            }
            val waited = SystemClock.elapsedRealtime() - started
            val image = try {
                withContext(Dispatchers.IO) {
                    val file = File.createTempFile("tv-screen-", ".image", context.cacheDir)
                    var success = false
                    try {
                        success = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_WRITE_ONLY).use {
                            remote.capture(it, preferJpeg)
                        }
                        file.takeIf { success }
                    } finally {
                        if (!success) file.delete()
                    }
                }
            } catch (e: RemoteException) {
                release(session)
                throw e
            }
            Log.d("DualRemoteShot", "Bind wait " + waited + " ms, capture " +
                (SystemClock.elapsedRealtime() - started - waited) + " ms")
            return image
        } finally {
            capturing.unlock()
        }
    }

    private fun session(context: Context): Session {
        current?.let { existing ->
            if (existing.binder?.isBinderAlive != false) return existing
            release(existing)
        }

        val created = Session(context)
        current = created
        try {
            Shizuku.bindUserService(created.args, created)
        } catch (e: Exception) {
            release(created)
            throw e
        }
        return created
    }

    private fun release(session: Session) {
        if (current !== session) return
        current = null
        session.ready.cancel()
        runCatching { Shizuku.unbindUserService(session.args, session, true) }
    }

    private class Session(context: Context) : ServiceConnection {
        val args: Shizuku.UserServiceArgs = Shizuku.UserServiceArgs(ComponentName(context, ScreenshotService::class.java))
            .processNameSuffix("screenshot").daemon(true).version(6)
        val ready = CompletableDeferred<IScreenshotCapture>()
        var binder: IBinder? = null
            private set

        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            if (current !== this) return
            this.binder = binder
            ready.complete(IScreenshotCapture.Stub.asInterface(binder))
        }

        override fun onServiceDisconnected(name: ComponentName) {
            release(this)
        }
    }
}
