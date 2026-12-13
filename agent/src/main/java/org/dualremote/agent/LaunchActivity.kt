package org.dualremote.agent

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.widget.Toast
import org.dualremote.bridge.Bridge
import rikka.shizuku.Shizuku
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Base64

internal fun canLaunchWithShizuku(): Boolean = runCatching {
    Shizuku.pingBinder() && Shizuku.getVersion() >= 13 &&
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
}.getOrDefault(false)

class LaunchActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private val serviceArgs by lazy {
        Shizuku.UserServiceArgs(ComponentName(this, ShortcutService::class.java))
            .processNameSuffix("shortcut_launcher").daemon(false).version(1)
    }
    private var pending: Intent? = null
    private var connection: ServiceConnection? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val uri = intent.data
        if (intent.action != Intent.ACTION_VIEW || uri?.scheme != Bridge.SCHEME || uri.host != "launch") {
            finish()
            return
        }
        val target = authorizedPackage(uri)
        if (target == null) {
            finish()
            return
        }
        pending = packageManager.getLeanbackLaunchIntentForPackage(target)
            ?: packageManager.getLaunchIntentForPackage(target)
        if (pending == null) complete(null, false)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        val target = pending ?: return
        pending = null
        val component = target.component
        if (component == null || !canLaunchWithShizuku()) {
            complete(target, false)
            return
        }
        val timeout = Runnable { if (!isFinishing) complete(target, false) }
        val client = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                if (isFinishing || isDestroyed) return
                handler.removeCallbacks(timeout)
                Thread {
                    val opened = runCatching {
                        IShortcutLauncher.Stub.asInterface(binder).launch(component.flattenToString())
                    }.getOrDefault(false)
                    runOnUiThread { if (!isFinishing && !isDestroyed) complete(target, opened) }
                }.start()
            }

            override fun onServiceDisconnected(name: ComponentName) = Unit
        }
        connection = client
        handler.postDelayed(timeout, 2000)
        if (runCatching { Shizuku.bindUserService(serviceArgs, client) }.isFailure) {
            handler.removeCallbacks(timeout)
            complete(target, false)
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        connection?.let { runCatching { Shizuku.unbindUserService(serviceArgs, it, false) } }
        super.onDestroy()
    }

    private fun complete(target: Intent?, alreadyOpened: Boolean) {
        if (!alreadyOpened) {
            val opened = target != null && runCatching { startActivity(target) }.isSuccess
            if (!opened) Toast.makeText(this, "无法打开此应用", Toast.LENGTH_SHORT).show()
        }
        finish()
    }

    private fun authorizedPackage(uri: Uri): String? {
        val pkg = uri.getQueryParameter("app")?.takeIf(Bridge.packageName::matches) ?: return null
        if (pkg == packageName) return null
        val pin = uri.getQueryParameter("pin")?.takeIf(Bridge.fingerprintFormat::matches) ?: return null
        val timestamp = uri.getQueryParameter("time")?.toLongOrNull() ?: return null
        val peers = getSharedPreferences("phones", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (timestamp !in (now - 90_000)..(now + 90_000) || timestamp <= peers.getLong("used." + pin, 0)) return null
        val approved = peers.getString(pin, null) ?: return null
        val encoded = uri.getQueryParameter("sig")?.takeIf { it.length <= 700 } ?: return null
        val valid = runCatching {
            val cert = CertificateFactory.getInstance("X.509").generateCertificate(
                Base64.getDecoder().decode(approved).inputStream()
            ) as X509Certificate
            Signature.getInstance("SHA256withRSA").run {
                initVerify(cert)
                update(Bridge.launchMessage(pin, pkg, timestamp))
                verify(Base64.getUrlDecoder().decode(encoded))
            }
        }.getOrDefault(false)
        if (!valid) return null
        peers.edit().putLong("used." + pin, timestamp).apply()
        return pkg
    }
}
