package org.dualremote.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.dualremote.android.core.VolumePresets

@Composable
internal fun VolumePresetDialog(
    deviceName: String, current: VolumePresets, save: (VolumePresets) -> Unit, close: () -> Unit
) {
    var host by rememberSaveable { mutableStateOf(current.receiverHost) }
    var high by rememberSaveable { mutableStateOf(current.highDb.toString()) }
    var low by rememberSaveable { mutableStateOf(current.lowDb.toString()) }
    fun parseDb(input: String) = input.trim().replace('−', '-').replace(',', '.').toDoubleOrNull()
    val highDb = parseDb(high)
    val lowDb = parseDb(low)
    val presets = if (highDb != null && lowDb != null) VolumePresets(host.trim(), highDb, lowDb) else null
    val error = if (presets == null) "请输入高档和低档的分贝数值" else presets.validationError()

    AlertDialog(
        onDismissRequest = close,
        title = { Text("功放音量预设") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("为 $deviceName 设置。长按音量＋或－，将功放调到对应档位。")
                OutlinedTextField(host, { host = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("功放 IP 地址") }, supportingText = { Text("留空可解除绑定") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii))
                OutlinedTextField(high, { high = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("高档音量（dB）") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii))
                OutlinedTextField(low, { low = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("低档音量（dB）") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii))
                Text(error ?: "可设 −80 至 +16.5 dB，间隔 0.5 dB。",
                    color = if (error == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(enabled = error == null, onClick = { presets?.let(save) }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = close) { Text("取消") } }
    )
}
