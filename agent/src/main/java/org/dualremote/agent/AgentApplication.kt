package org.dualremote.agent

import android.app.Application
import android.content.Context
import rikka.shizuku.Shizuku

class AgentApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        Shizuku.addBinderReceivedListenerSticky {
            val peers = getSharedPreferences("phones", Context.MODE_PRIVATE)
            if (canLaunchWithShizuku() &&
                peers.all.any { (key, value) -> key.startsWith("screenshot.allowed.") && value == true }
            ) {
                TvScreenshot.prewarm(this)
                TvScreenshotTransfer.startListener(this)
            }
        }
    }
}
