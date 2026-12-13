package org.dualremote.agent

import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.system.Os
import android.system.OsConstants
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.dualremote.bridge.BoxApp
import org.dualremote.bridge.Bridge
import org.dualremote.bridge.update.LanUpdater
import org.dualremote.bridge.update.UpdateState
import rikka.shizuku.Shizuku
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.security.cert.X509Certificate
import java.util.Base64

class AgentActivity : ComponentActivity() {
    private val updater by lazy { ViewModelProvider(this)[LanUpdater::class.java] }
    private lateinit var updateButton: Button
    private var updateDialog: AlertDialog? = null
    private val peers by lazy { getSharedPreferences("phones", MODE_PRIVATE) }
    private lateinit var status: TextView
    private var syncing = false
    private val launchLinks by lazy { AppLaunchLinks(applicationContext) }
    private val permissionResult = Shizuku.OnRequestPermissionResultListener { code, result ->
        if (code == 1) {
            status.text = if (result == PackageManager.PERMISSION_GRANTED) "已启用 Shizuku 启动"
                else "可在 Shizuku 中为遥控助手授权。"
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val dp = resources.displayMetrics.density
        fun padding(value: Int) = (dp * value).toInt()
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(padding(44), padding(24), padding(44), padding(24))
            setBackgroundColor(Color.rgb(18, 28, 26))
            addView(TextView(this@AgentActivity).apply {
                text = "双系统遥控助手"
                textSize = 30f
                setTextColor(Color.rgb(142, 240, 200))
            })
            status = TextView(this@AgentActivity).apply {
                textSize = 18f
                setTextColor(Color.WHITE)
                setPadding(0, padding(16), 0, 0)
                text = "在手机遥控器的「应用快捷方式」中选择「从盒子选择」。"
            }
            addView(status, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(Button(this@AgentActivity).apply {
                text = "启用 Shizuku 启动"
                setOnClickListener { requestShizuku() }
            }, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            updateButton = Button(this@AgentActivity).apply {
                text = "应用更新"
                setOnClickListener { showUpdates() }
            }
            addView(updateButton, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        })
        lifecycleScope.launch { updater.state.collect { renderUpdate(it) } }
        Shizuku.addRequestPermissionResultListener(permissionResult)
        handle(intent)
    }

    override fun onStart() {
        super.onStart()
        updater.start()
    }

    override fun onStop() {
        updater.stop()
        super.onStop()
    }

    private fun showUpdates() {
        val dialog = AlertDialog.Builder(this)
            .setTitle("应用更新")
            .setMessage("")
            .setPositiveButton("检查更新", null)
            .setNeutralButton("自动检查", null)
            .setNegativeButton("关闭", null)
            .create()
        dialog.setOnDismissListener { updateDialog = null }
        updateDialog = dialog
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (updater.state.value.ready) updater.install() else updater.check(manual = true)
        }
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { updater.toggleAutomatic() }
        renderUpdate(updater.state.value)
    }

    private fun renderUpdate(update: UpdateState) {
        updateButton.text = if (update.ready) "安装新版 ${update.version}" else "应用更新"
        updateDialog?.let { dialog ->
            dialog.setMessage("当前版本 ${updater.versionName}\n${update.message}")
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).apply {
                text = if (update.ready) "安装 ${update.version}" else "检查更新"
                isEnabled = !update.busy
            }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).text =
                if (update.automatic) "自动检查：开" else "自动检查：关"
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        val uri = intent?.data ?: return
        if (intent.action != Intent.ACTION_VIEW || uri.scheme != Bridge.SCHEME || uri.host != "catalog") return
        try {
            requestCatalog(uri)
        } catch (_: IllegalArgumentException) {
            status.text = "无法识别手机请求。"
        }
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(permissionResult)
        super.onDestroy()
    }

    private fun requestShizuku() {
        status.text = runCatching {
            when {
                !Shizuku.pingBinder() -> "请先在盒子上启动 Shizuku。"
                Shizuku.getVersion() < 13 -> "请更新盒子上的 Shizuku。"
                canLaunchWithShizuku() -> "已启用 Shizuku 启动"
                Shizuku.shouldShowRequestPermissionRationale() -> "可在 Shizuku 中为遥控助手授权。"
                else -> {
                    Shizuku.requestPermission(1)
                    "请在电视上确认 Shizuku 授权。"
                }
            }
        }.getOrDefault("暂时无法连接 Shizuku。")
    }

    private fun requestCatalog(uri: Uri) {
        if (syncing) return
        val ip = uri.getQueryParameter("host") ?: return
        val address = Os.inet_pton(OsConstants.AF_INET, ip) ?: return
        if (!address.isSiteLocalAddress) return
        val port = uri.getQueryParameter("port")?.toIntOrNull()?.takeIf { it in 1024..65535 } ?: return
        val fingerprint = uri.getQueryParameter("pin")?.takeIf(Bridge.fingerprintFormat::matches) ?: return
        val token = uri.getQueryParameter("token")?.takeIf(Bridge.tokenFormat::matches) ?: return
        val withLinks = uri.getQueryParameter("format") == Bridge.CATALOG_LINKS
        if (peers.contains(fingerprint)) {
            sendCatalog(address, port, fingerprint, token, withLinks)
        } else {
            syncing = true
            AlertDialog.Builder(this)
                .setTitle("允许手机读取应用列表？")
                .setMessage("请核对手机上的确认码与此处一致。\n确认码  " + fingerprint.take(8).uppercase())
                .setPositiveButton("允许") { _, _ -> sendCatalog(address, port, fingerprint, token, withLinks) }
                .setNegativeButton("取消") { _, _ -> syncing = false }
                .setOnCancelListener { syncing = false }
                .show()
        }
    }

    private fun sendCatalog(address: InetAddress, port: Int, fingerprint: String, token: String, withLinks: Boolean) {
        syncing = true
        status.text = "正在同步应用和图标…"
        Thread {
            val success = runCatching {
                openApprovedPhone(address, port, fingerprint).use { socket ->
                    val phone = socket.session.peerCertificates.first() as X509Certificate
                    val apps = applications(withLinks)
                    Bridge.writeApps(DataOutputStream(socket.outputStream.buffered()), token, apps, withLinks)
                    check(socket.inputStream.read() == 1)
                    peers.edit().putString(fingerprint, Base64.getEncoder().encodeToString(phone.encoded)).apply()
                }
            }.isSuccess
            runOnUiThread {
                syncing = false
                if (!isFinishing) {
                    if (success) finish() else status.text = "同步失败。请在手机上重新选择「从盒子选择」。"
                }
            }
        }.start()
    }

    @Suppress("DEPRECATION")
    private fun applications(withLinks: Boolean): List<BoxApp> =
        listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)
            .flatMap { category ->
                packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category), 0)
            }
            .filter { it.activityInfo.exported && it.activityInfo.enabled && it.activityInfo.packageName != packageName }
            .distinctBy { it.activityInfo.packageName }
            .take(Bridge.MAX_APPS)
            .map { info ->
                val name = info.loadLabel(packageManager).toString().trim().take(256)
                val pkg = info.activityInfo.packageName
                val link = if (withLinks) launchLinks.find(pkg) else ""
                BoxApp(pkg, name.ifEmpty { pkg }, icon(info), link)
            }
            .sortedBy { it.name.lowercase() }

    private fun icon(info: ResolveInfo): String = runCatching {
        val bitmap = Bitmap.createBitmap(72, 72, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val drawable = info.loadIcon(packageManager).mutate()
        val width = drawable.intrinsicWidth.coerceAtLeast(1)
        val height = drawable.intrinsicHeight.coerceAtLeast(1)
        val scale = 72.0 / maxOf(width, height)
        val w = (width * scale).toInt().coerceAtLeast(1)
        val h = (height * scale).toInt().coerceAtLeast(1)
        val x = (72 - w) / 2
        val y = (72 - h) / 2
        drawable.setBounds(x, y, x + w, y + h)
        drawable.draw(canvas)
        val bytes = ByteArrayOutputStream()
        val ok = bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes)
        bitmap.recycle()
        if (ok) Base64.getEncoder().encodeToString(bytes.toByteArray()) else ""
    }.getOrDefault("")
}
