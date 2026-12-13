package org.dualremote.android.ir

import android.content.Context
import android.hardware.ConsumerIrManager
import org.dualremote.android.core.CommandFailure
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class Pronto(val carrier: Int, val pulses: IntArray) {
    companion object {
        fun parse(code: String): Pronto {
            fun invalid(): Nothing = throw CommandFailure("请输入完整的 Pronto Hex 0000 红外码")
            if (code.length > 24_000) invalid()
            val words = code.trim().split(Regex("\\s+"))
            val hex = Regex("[0-9a-fA-F]{4}")
            if (words.size < 6 || words.any { !it.matches(hex) }) invalid()
            val fields = words.map { it.toInt(16) }
            if (fields[0] != 0 || fields[1] == 0 || fields.size != 4 + 2 * (fields[2] + fields[3])) invalid()
            val period = fields[1] * 0.241246
            val carrier = (1_000_000.0 / period).roundToInt()
            val pulses = fields.drop(4).map { (it * period).roundToInt() }.toIntArray()
            if (pulses.any { it <= 0 } || pulses.sumOf(Int::toLong) > 2_000_000L) invalid()
            return Pronto(carrier, pulses)
        }
    }
}

internal fun selectCarrierFrequency(requested: Int, ranges: List<IntRange>): Int? {
    val closest = ranges.map { requested.coerceIn(it) }
        .minByOrNull { abs(it - requested) }
        ?: return requested
    // Pronto rounds the carrier period to whole units. For example, 38 kHz decodes as 38,029 Hz.
    return closest.takeIf { abs(it - requested) <= 200 }
}

internal class Infrared(context: Context) {
    private val manager = context.getSystemService(ConsumerIrManager::class.java)
    val available: Boolean get() = manager?.hasIrEmitter() == true

    fun transmit(code: String) {
        if (manager == null || !available) throw CommandFailure("手机未提供可用的红外发射器")
        val signal = Pronto.parse(code)
        val ranges = manager.carrierFrequencies.orEmpty().map { it.minFrequency..it.maxFrequency }
        val carrier = selectCarrierFrequency(signal.carrier, ranges) ?: run {
            val supported = ranges.joinToString("、") { range ->
                if (range.first == range.last) "${range.first}" else "${range.first}–${range.last}"
            }
            throw CommandFailure("红外码载波为 ${signal.carrier} Hz，手机支持 $supported Hz")
        }
        manager.transmit(carrier, signal.pulses)
    }
}
