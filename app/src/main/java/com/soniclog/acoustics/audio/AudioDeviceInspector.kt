package com.soniclog.acoustics.audio

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.os.Build

data class InspectedAudioDevice(
    val id: Int,
    val productName: String,
    val typeName: String,
    val isInput: Boolean,
    val isUsbAudio: Boolean,
    val sampleRatesHz: List<Int>,
    val channelCounts: List<Int>,
    val encodings: List<String>
)

data class AudioHardwareInspection(
    val supportsUnprocessed: Boolean,
    val nativeOutputSampleRateHz: Int,
    val nativeOutputFramesPerBuffer: Int,
    val hasUsbInputMic: Boolean,
    val inputDevices: List<InspectedAudioDevice>,
    val outputDevices: List<InspectedAudioDevice>
)

/**
 * Public Android AudioDeviceInfo & USB-C UAC Audio Path Inspector.
 * Strictly honest engineering: uses only public SDK APIs (AudioManager.getDevices + properties)
 * and NEVER spoofs or claims non-root Bluetooth LDAC/aptX/LC3 codec readout (which requires @hide APIs).
 */
object AudioDeviceInspector {

    fun inspect(context: Context): AudioHardwareInspection {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val unprocessed = am?.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED)
            .equals("true", ignoreCase = true)
        val outSr = am?.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull() ?: 48000
        val outFrames = am?.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull() ?: 256

        val inputs = am?.getDevices(AudioManager.GET_DEVICES_INPUTS)
            ?.map { mapDevice(it, isInput = true) }
            .orEmpty()
        val outputs = am?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            ?.map { mapDevice(it, isInput = false) }
            .orEmpty()

        return AudioHardwareInspection(
            supportsUnprocessed = unprocessed,
            nativeOutputSampleRateHz = outSr,
            nativeOutputFramesPerBuffer = outFrames,
            hasUsbInputMic = inputs.any { it.isUsbAudio },
            inputDevices = inputs,
            outputDevices = outputs
        )
    }

    private fun mapDevice(info: AudioDeviceInfo, isInput: Boolean): InspectedAudioDevice {
        val type = info.type
        val isUsb = type == AudioDeviceInfo.TYPE_USB_DEVICE ||
            type == AudioDeviceInfo.TYPE_USB_HEADSET ||
            type == AudioDeviceInfo.TYPE_USB_ACCESSORY
        val encodings = info.encodings.map { encodingLabel(it) }.distinct()
        return InspectedAudioDevice(
            id = info.id,
            productName = info.productName?.toString()?.ifBlank { typeLabel(type) } ?: typeLabel(type),
            typeName = typeLabel(type),
            isInput = isInput,
            isUsbAudio = isUsb,
            sampleRatesHz = info.sampleRates.sorted(),
            channelCounts = info.channelCounts.sorted(),
            encodings = encodings
        )
    }

    private fun typeLabel(type: Int): String = when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_MIC -> "Built-in MEMS Mic"
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Built-in Speaker"
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "Earpiece"
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired Headset (3.5mm)"
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Wired Headphones"
        AudioDeviceInfo.TYPE_USB_DEVICE -> "USB-C UAC Audio Device"
        AudioDeviceInfo.TYPE_USB_HEADSET -> "USB-C UAC Headset/Mic"
        AudioDeviceInfo.TYPE_USB_ACCESSORY -> "USB Accessory"
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth SCO (HFP)"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth A2DP (Codec @hide)"
        AudioDeviceInfo.TYPE_TELEPHONY -> "Telephony"
        AudioDeviceInfo.TYPE_LINE_ANALOG -> "Line Analog"
        AudioDeviceInfo.TYPE_LINE_DIGITAL -> "Line Digital"
        AudioDeviceInfo.TYPE_HDMI -> "HDMI"
        else -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                (type == AudioDeviceInfo.TYPE_BLE_HEADSET || type == AudioDeviceInfo.TYPE_BLE_SPEAKER)
            ) {
                "Bluetooth LE Audio (Codec @hide)"
            } else {
                "Audio Device (#$type)"
            }
        }
    }

    private fun encodingLabel(enc: Int): String = when (enc) {
        AudioFormat.ENCODING_PCM_16BIT -> "PCM 16-bit"
        AudioFormat.ENCODING_PCM_8BIT -> "PCM 8-bit"
        AudioFormat.ENCODING_PCM_FLOAT -> "PCM 32-bit Float"
        AudioFormat.ENCODING_PCM_24BIT_PACKED -> "PCM 24-bit"
        AudioFormat.ENCODING_PCM_32BIT -> "PCM 32-bit Int"
        AudioFormat.ENCODING_IEC61937 -> "IEC61937"
        AudioFormat.ENCODING_MP3 -> "MP3"
        AudioFormat.ENCODING_AAC_LC -> "AAC-LC"
        else -> "Enc #$enc"
    }
}
