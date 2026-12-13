package org.dualremote.android.core

data class VolumePresets(
    val receiverHost: String = "",
    val highDb: Double = -29.5,
    val lowDb: Double = -50.0
) {
    fun validationError(): String? {
        if (receiverHost.isNotEmpty()) {
            val parts = receiverHost.split('.')
            if (parts.size != 4 || parts.any { !it.matches(octet) || it.toInt() !in 0..255 }) {
                return "请输入有效的功放 IPv4 地址"
            }
        }
        if (listOf(highDb, lowDb).any { it !in -80.0..16.5 || it * 2 % 1 != 0.0 }) {
            return "音量需在 −80 至 +16.5 dB 之间，以 0.5 dB 为单位"
        }
        if (lowDb > highDb) return "低档音量不能高于高档音量"
        return null
    }

    companion object {
        private val octet = Regex("0|[1-9][0-9]{0,2}")

    }
}
