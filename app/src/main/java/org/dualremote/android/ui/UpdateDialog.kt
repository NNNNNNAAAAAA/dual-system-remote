package org.dualremote.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.dualremote.bridge.update.LanUpdater
import org.dualremote.bridge.update.UpdateState

@Composable
internal fun UpdateDialog(state: UpdateState, updater: LanUpdater, close: () -> Unit) {
    AlertDialog(
        onDismissRequest = close,
        title = { Text("应用更新") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("当前版本 ${updater.versionName}")
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("自动检查并下载", Modifier.weight(1f))
                    Switch(checked = state.automatic, onCheckedChange = { updater.toggleAutomatic() })
                }
                Text(state.message)
            }
        },
        confirmButton = {
            if (state.ready) {
                TextButton(onClick = updater::install, enabled = !state.busy) { Text("安装 ${state.version}") }
            } else {
                TextButton(onClick = { updater.check(manual = true) }, enabled = !state.busy) { Text("检查更新") }
            }
        },
        dismissButton = { TextButton(onClick = close) { Text("关闭") } }
    )
}
