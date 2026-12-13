package org.dualremote.agent

import android.content.ComponentName
import android.content.Context
import android.os.Binder
import android.os.Process
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

class ShortcutService(context: Context) : IShortcutLauncher.Stub() {
    private val clientUid = context.applicationInfo.uid

    override fun launch(component: String): Boolean {
        if (Binder.getCallingUid() != clientUid) return false
        val target = ComponentName.unflattenFromString(component) ?: return false
        return runCatching {
            val command = ProcessBuilder("/system/bin/am", "start", "--user", "current",
                "-a", "android.intent.action.MAIN", "-n", target.flattenToString())
                .redirectErrorStream(true).start()
            if (!command.waitFor(4, TimeUnit.SECONDS)) {
                command.destroy()
                return false
            }
            command.inputStream.bufferedReader().use { output ->
                command.exitValue() == 0 && output.lineSequence().none { it.startsWith("Error") }
            }
        }.getOrDefault(false)
    }

    override fun destroy() {
        val caller = Binder.getCallingUid()
        if (caller == clientUid || caller == Process.myUid() || caller == 0) exitProcess(0)
    }
}
