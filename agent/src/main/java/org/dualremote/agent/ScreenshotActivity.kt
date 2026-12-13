package org.dualremote.agent

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import org.dualremote.bridge.Bridge
import org.dualremote.bridge.ScreenshotWire

class ScreenshotActivity : Activity() {
    private val peers by lazy { getSharedPreferences("phones", Context.MODE_PRIVATE) }
    private val handler = Handler(Looper.getMainLooper())
    private var prompt: AlertDialog? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val uri = intent.data
        val request = if (intent.action == Intent.ACTION_VIEW && uri?.scheme == Bridge.SCHEME &&
            uri.host == ScreenshotWire.ACTION) runCatching { TvScreenshotTransfer.authorize(this, uri) }.getOrNull() else null
        if (request == null) {
            finish()
            return
        }

        val key = "screenshot.allowed." + request.pin
        if (!canLaunchWithShizuku()) {
            respond(request, ScreenshotWire.SHIZUKU)
        } else if (peers.getBoolean(key, false)) {
            respond(request, ScreenshotWire.OK)
        } else {
            prompt = AlertDialog.Builder(this)
                .setTitle("允许这台手机截取电视画面？")
                .setMessage("请核对手机上的确认码。授权后，这台手机可以通过遥控器获取电视截图。\n\n确认码  " +
                    request.pin.take(8).uppercase())
                .setPositiveButton("允许") { _, _ ->
                    peers.edit().putBoolean(key, true).apply()
                    TvScreenshot.prewarm(applicationContext)
                    TvScreenshotTransfer.startListener(applicationContext)
                    respond(request, ScreenshotWire.OK)
                }
                .setNegativeButton("取消") { _, _ -> respond(request, ScreenshotWire.DENIED) }
                .setOnCancelListener { respond(request, ScreenshotWire.DENIED) }
                .show()
            handler.postDelayed({ prompt?.cancel() }, 35_000)
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        prompt?.dismiss()
        super.onDestroy()
    }

    private fun respond(request: ScreenshotRequest, status: Int) {
        finish()
        TvScreenshotTransfer.send(applicationContext, request, status, waitForWindow = true)
    }
}
