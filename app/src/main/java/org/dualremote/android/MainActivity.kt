package org.dualremote.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModelProvider
import org.dualremote.android.connection.RemoteModel
import org.dualremote.android.ui.RemoteApp
import org.dualremote.bridge.update.LanUpdater

class MainActivity : ComponentActivity() {
    private val remote by lazy { ViewModelProvider(this)[RemoteModel::class.java] }

    private val updater by lazy { ViewModelProvider(this)[LanUpdater::class.java] }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { RemoteApp(remote, updater) }
    }

    override fun onStart() {
        super.onStart()
        remote.setForeground(true)
        updater.start()
    }

    override fun onStop() {
        remote.setForeground(false)
        updater.stop()
        super.onStop()
    }
}
