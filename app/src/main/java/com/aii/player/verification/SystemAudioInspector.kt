package com.aii.player.verification

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.os.Build

data class SystemAudioOutputInfo(
    val deviceName: String,
    val deviceTypeLabel: String,
    val systemOutputSampleRateHz: Int,
    val systemFramesPerBuffer: Int,
    val usbBitPerfectSupported: Boolean?
)

/**
 * Inspects Android AudioManager for the active playback route (Internal Speaker,
 * Bluetooth A2DP/BLE, USB-C DAC), OS mixer sample rate, and Android 14+ USB bit-perfect HAL support.
 */
object SystemAudioInspector {

    fun inspect(context: Context): SystemAudioOutputInfo = runCatching {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return@runCatching SystemAudioOutputInfo("取得不可", "不明", 0, 0, null)

        val sampleRate = runCatching {
            audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull() ?: 0
        }.getOrDefault(0)
        val framesPerBuffer = runCatching {
            audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull() ?: 0
        }.getOrDefault(0)

        val outputs = runCatching {
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        }.getOrDefault(emptyArray())
        val activeDevice = selectPrimaryMediaOutput(outputs)

        val deviceTypeLabel = activeDevice?.let { describeDeviceType(it.type) } ?: "内蔵スピーカー"
        val deviceName = activeDevice?.productName?.toString()?.takeIf { it.isNotBlank() }
            ?: deviceTypeLabel

        val usbDevice = outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_USB_ACCESSORY
        }
        val usbBitPerfect = checkUsbBitPerfectSupport(audioManager, usbDevice)

        SystemAudioOutputInfo(
            deviceName = deviceName,
            deviceTypeLabel = deviceTypeLabel,
            systemOutputSampleRateHz = sampleRate,
            systemFramesPerBuffer = framesPerBuffer,
            usbBitPerfectSupported = usbBitPerfect
        )
    }.getOrElse {
        SystemAudioOutputInfo("内蔵スピーカー", "内蔵スピーカー", 0, 0, null)
    }

    private fun selectPrimaryMediaOutput(devices: Array<AudioDeviceInfo>): AudioDeviceInfo? {
        // Priority matches Android's standard media routing: USB > Wired > Bluetooth > Built-in Speaker
        val priorityTypes = intArrayOf(
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        )
        for (type in priorityTypes) {
            val match = devices.firstOrNull { it.type == type }
            if (match != null) return match
        }
        return devices.firstOrNull()
    }

    private fun checkUsbBitPerfectSupport(
        audioManager: AudioManager,
        usbDevice: AudioDeviceInfo?
    ): Boolean? {
        if (usbDevice == null) return null
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return false
        return runCatching {
            val attrs = audioManager.getSupportedMixerAttributes(usbDevice)
            attrs.any { it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT }
        }.getOrDefault(false)
    }

    private fun describeDeviceType(type: Int): String = when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "内蔵スピーカー"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth (A2DP)"
        AudioDeviceInfo.TYPE_BLE_HEADSET -> "Bluetooth LE Audio (ヘッドセット)"
        AudioDeviceInfo.TYPE_BLE_SPEAKER -> "Bluetooth LE Audio (スピーカー)"
        AudioDeviceInfo.TYPE_USB_HEADSET -> "USB-C オーディオ (ヘッドセット/DAC)"
        AudioDeviceInfo.TYPE_USB_DEVICE -> "USB-C 外部DAC"
        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "有線イヤホン"
        else -> "その他出力 ($type)"
    }
}
