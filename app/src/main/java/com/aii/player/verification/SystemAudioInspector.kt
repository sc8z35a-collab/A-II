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
    val routingSourceLabel: String,
    val systemOutputSampleRateHz: Int,
    val systemFramesPerBuffer: Int,
    val usbBitPerfectSupported: Boolean?,
    val usbBitPerfectActive: Boolean?
)

data class UsbBitPerfectResult(
    val usbConnected: Boolean,
    val supported: Boolean,
    val applied: Boolean,
    val requestedSampleRateHz: Int,
    val requestedEncoding: Int
)

/**
 * Inspects Android AudioManager for the active playback route (using API 33+
 * getAudioDevicesForAttributes when available), OS mixer sample rate, and
 * Android 14+ (API 34+) USB DAC bit-perfect HAL support & live mixer state.
 */
object SystemAudioInspector {

    fun inspect(context: Context): SystemAudioOutputInfo = runCatching {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return@runCatching SystemAudioOutputInfo("取得不可", "不明", "不明", 0, 0, null, null)

        val sampleRate = runCatching {
            audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull() ?: 0
        }.getOrDefault(0)
        val framesPerBuffer = runCatching {
            audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull() ?: 0
        }.getOrDefault(0)

        val mediaAttrs = buildPlatformMediaAttributes()
        val (activeDevice, routingSourceLabel) = resolveActiveMediaOutput(audioManager, mediaAttrs)

        val deviceTypeLabel = activeDevice?.let { describeDeviceType(it.type) } ?: "内蔵スピーカー"
        val deviceName = activeDevice?.productName?.toString()?.takeIf { it.isNotBlank() }
            ?: deviceTypeLabel

        val outputs = runCatching {
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        }.getOrDefault(emptyArray())
        val usbDevice = activeDevice?.takeIf { isUsbAudioDevice(it.type) }
            ?: outputs.firstOrNull { isUsbAudioDevice(it.type) }

        val usbBitPerfectSupported = checkUsbBitPerfectSupport(audioManager, usbDevice)
        val usbBitPerfectActive = checkUsbBitPerfectActive(audioManager, mediaAttrs, usbDevice)

        SystemAudioOutputInfo(
            deviceName = deviceName,
            deviceTypeLabel = deviceTypeLabel,
            routingSourceLabel = routingSourceLabel,
            systemOutputSampleRateHz = sampleRate,
            systemFramesPerBuffer = framesPerBuffer,
            usbBitPerfectSupported = usbBitPerfectSupported,
            usbBitPerfectActive = usbBitPerfectActive
        )
    }.getOrElse {
        SystemAudioOutputInfo("内蔵スピーカー", "内蔵スピーカー", "フォールバック", 0, 0, null, null)
    }

    private fun resolveActiveMediaOutput(
        audioManager: AudioManager,
        mediaAttrs: AudioAttributes
    ): Pair<AudioDeviceInfo?, String> {
        // Android 13+ (API 33+): ask the OS directly which device(s) USAGE_MEDIA routes to
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val routed = runCatching {
                audioManager.getAudioDevicesForAttributes(mediaAttrs)
            }.getOrNull()
            if (!routed.isNullOrEmpty()) {
                return routed.first() to "OS実ルーティング"
            }
        }

        // API 29-32 fallback: pick from connected output devices by standard media priority
        val outputs = runCatching {
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        }.getOrDefault(emptyArray())
        return selectFallbackMediaOutput(outputs) to "接続デバイス推定"
    }

    private fun selectFallbackMediaOutput(devices: Array<AudioDeviceInfo>): AudioDeviceInfo? {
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

    private fun isUsbAudioDevice(type: Int): Boolean =
        type == AudioDeviceInfo.TYPE_USB_DEVICE ||
            type == AudioDeviceInfo.TYPE_USB_HEADSET ||
            type == AudioDeviceInfo.TYPE_USB_ACCESSORY

    private fun buildPlatformMediaAttributes(): AudioAttributes {
        val builder = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S_V2) {
            builder.setSpatializationBehavior(AudioAttributes.SPATIALIZATION_BEHAVIOR_NEVER)
        }
        return builder.build()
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

    private fun checkUsbBitPerfectActive(
        audioManager: AudioManager,
        mediaAttrs: AudioAttributes,
        usbDevice: AudioDeviceInfo?
    ): Boolean? {
        if (usbDevice == null) return null
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return false
        return runCatching {
            val preferred = audioManager.getPreferredMixerAttributes(mediaAttrs, usbDevice)
            preferred?.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT
        }.getOrDefault(false)
    }

    /**
     * On Android 14+ (API 34+), requests MIXER_BEHAVIOR_BIT_PERFECT on any attached USB DAC
     * matching the active track's sample rate & PCM encoding so AudioFlinger bypasses resampling.
     * Returns an explicit [UsbBitPerfectResult] rather than silently discarding failure.
     */
    fun tryConfigureUsbBitPerfect(
        context: Context,
        sampleRateHz: Int,
        encoding: Int,
        channelMask: Int
    ): UsbBitPerfectResult {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE || sampleRateHz <= 0) {
            return UsbBitPerfectResult(
                usbConnected = false,
                supported = false,
                applied = false,
                requestedSampleRateHz = sampleRateHz,
                requestedEncoding = encoding
            )
        }
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return UsbBitPerfectResult(false, false, false, sampleRateHz, encoding)

        return runCatching {
            val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            val usbDevice = outputs.firstOrNull { isUsbAudioDevice(it.type) }
                ?: return@runCatching UsbBitPerfectResult(
                    usbConnected = false,
                    supported = false,
                    applied = false,
                    requestedSampleRateHz = sampleRateHz,
                    requestedEncoding = encoding
                )

            val supported = audioManager.getSupportedMixerAttributes(usbDevice)
            val bitPerfectAttrs = supported.filter {
                it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT
            }
            if (bitPerfectAttrs.isEmpty()) {
                return@runCatching UsbBitPerfectResult(
                    usbConnected = true,
                    supported = false,
                    applied = false,
                    requestedSampleRateHz = sampleRateHz,
                    requestedEncoding = encoding
                )
            }

            val bestMatch = bitPerfectAttrs.firstOrNull { attr ->
                val fmt = attr.format
                fmt.sampleRate == sampleRateHz &&
                    fmt.encoding == encoding &&
                    (channelMask == 0 || fmt.channelMask == channelMask)
            } ?: bitPerfectAttrs.firstOrNull { attr ->
                attr.format.sampleRate == sampleRateHz && attr.format.encoding == encoding
            } ?: bitPerfectAttrs
                .filter { attr ->
                    attr.format.sampleRate == sampleRateHz &&
                        (channelMask == 0 || attr.format.channelMask == channelMask)
                }
                .maxByOrNull { encodingPrecisionRank(it.format.encoding) }
                ?: bitPerfectAttrs
                    .filter { attr -> attr.format.sampleRate == sampleRateHz }
                    .maxByOrNull { encodingPrecisionRank(it.format.encoding) }
                ?: return@runCatching UsbBitPerfectResult(
                    usbConnected = true,
                    supported = true,
                    applied = false,
                    requestedSampleRateHz = sampleRateHz,
                    requestedEncoding = encoding
                )

            val mediaAttrs = buildPlatformMediaAttributes()
            val applied = audioManager.setPreferredMixerAttributes(mediaAttrs, usbDevice, bestMatch)
            UsbBitPerfectResult(
                usbConnected = true,
                supported = true,
                applied = applied,
                requestedSampleRateHz = bestMatch.format.sampleRate,
                requestedEncoding = bestMatch.format.encoding
            )
        }.getOrElse {
            UsbBitPerfectResult(false, false, false, sampleRateHz, encoding)
        }
    }

    private fun encodingPrecisionRank(encoding: Int): Int = when (encoding) {
        android.media.AudioFormat.ENCODING_PCM_32BIT -> 4
        android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED -> 3
        android.media.AudioFormat.ENCODING_PCM_FLOAT -> 2
        android.media.AudioFormat.ENCODING_PCM_16BIT -> 1
        else -> 0
    }

    private fun describeDeviceType(type: Int): String = when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "内蔵スピーカー"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth (A2DP)"
        AudioDeviceInfo.TYPE_BLE_HEADSET -> "Bluetooth LE Audio (ヘッドセット)"
        AudioDeviceInfo.TYPE_BLE_SPEAKER -> "Bluetooth LE Audio (スピーカー)"
        AudioDeviceInfo.TYPE_USB_HEADSET -> "USB-C オーディオ (ヘッドセット/DAC)"
        AudioDeviceInfo.TYPE_USB_DEVICE -> "USB-C 外部DAC"
        AudioDeviceInfo.TYPE_USB_ACCESSORY -> "USB オーディオアクセサリ"
        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "有線イヤホン"
        else -> "その他出力 ($type)"
    }
}
