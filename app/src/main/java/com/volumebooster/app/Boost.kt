package com.volumebooster.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import kotlin.math.log10
import kotlin.math.roundToInt

const val MIN_PERCENT = 100
const val MAX_PERCENT = 1000

/** 100% = 0 mB (unchanged), 200% = +6 dB, 1000% = +20 dB. */
fun percentToMillibels(percent: Int): Int =
    (2000 * log10(percent.coerceIn(MIN_PERCENT, MAX_PERCENT) / 100.0)).roundToInt()

enum class Output(val label: String) {
    SPEAKER("Phone speaker"),
    HEADPHONES("Wired / USB headphones"),
    BLUETOOTH("Bluetooth");

    companion object {
        private fun ofType(type: Int): Output? = when (type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_HEARING_AID,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER -> BLUETOOTH
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_LINE_ANALOG,
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_HEADSET -> HEADPHONES
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> SPEAKER
            else -> null
        }

        /** Where media audio is going right now. */
        fun current(am: AudioManager): Output {
            if (Build.VERSION.SDK_INT >= 33) {
                val media = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
                am.getAudioDevicesForAttributes(media)
                    .firstNotNullOfOrNull { ofType(it.type) }
                    ?.let { return it }
            }
            val connected = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).mapNotNull { ofType(it.type) }
            return listOf(BLUETOOTH, HEADPHONES).firstOrNull { it in connected } ?: SPEAKER
        }
    }
}

/** Saved settings: one boost level per output, plus the on/off switch. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("boost", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = sp.getBoolean("enabled", false)
        set(v) = sp.edit().putBoolean("enabled", v).apply()

    fun percent(o: Output): Int = sp.getInt(o.name, MIN_PERCENT).coerceIn(MIN_PERCENT, MAX_PERCENT)
    fun setPercent(o: Output, v: Int) = sp.edit().putInt(o.name, v).apply()
}
