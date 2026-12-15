package org.dualremote.android.ui

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView

internal enum class RemoteHaptic(val durationMs: Long, val amplitude: Int) {
    STEP(18, 170),
    PRESS(30, 230),
    CONFIRM(36, 255),
    HOLD(45, 255),
    POWER(48, 255),
    FAILURE(22, 240)
}

@Composable
internal fun rememberRemoteHaptics(): RemoteHaptics {
    val view = LocalView.current
    return remember(view) { RemoteHaptics(view) }
}

internal class RemoteHaptics(private val view: View) {
    private val context: Context = view.context
    private val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    } else {
        context.getSystemService(Vibrator::class.java)
    }

    private val touchAudio = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    @Suppress("DEPRECATION")
    fun play(feedback: RemoteHaptic) {
        val motor = vibrator ?: return
        if (!motor.hasVibrator() || !view.isHapticFeedbackEnabled) return
        if (Settings.System.getInt(context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) == 0) return

        val amplitude = if (motor.hasAmplitudeControl()) feedback.amplitude else VibrationEffect.DEFAULT_AMPLITUDE
        val effect = when (feedback) {
            RemoteHaptic.POWER -> VibrationEffect.createWaveform(
                longArrayOf(feedback.durationMs, 58, 25),
                intArrayOf(amplitude, 0, if (motor.hasAmplitudeControl()) 195 else amplitude), -1
            )
            RemoteHaptic.FAILURE -> VibrationEffect.createWaveform(
                longArrayOf(feedback.durationMs, 42, feedback.durationMs, 42, feedback.durationMs),
                intArrayOf(amplitude, 0, amplitude, 0, amplitude), -1
            )
            else -> VibrationEffect.createOneShot(feedback.durationMs, amplitude)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            motor.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH))
        } else {
            motor.vibrate(effect, touchAudio)
        }
    }
}
