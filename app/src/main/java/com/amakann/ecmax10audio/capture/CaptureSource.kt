package com.amakann.ecmax10audio.capture

import com.amakann.ecmax10audio.device.ChannelMode
import com.amakann.ecmax10audio.device.NegotiatedFormat
import com.amakann.ecmax10audio.device.RecordingParams

interface CaptureSource {
    val name: String
    fun open(params: RecordingParams): NegotiatedFormat
    fun read(floatInterleaved: FloatArray): Int
    fun close()
}

sealed class CaptureException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class Unsupported(message: String) : CaptureException(message)
    class DeviceBusy(message: String) : CaptureException(message)
    class OpenFailed(message: String, cause: Throwable? = null) : CaptureException(message, cause)
}

object CaptureRouteSelector {
    /**
     * Ambisonic → exclusive UAC2 path (stub until isochronous lands).
     * 2ch modes → AudioRecord HAL path first.
     */
    fun preferredSourceName(mode: ChannelMode): String = when (mode) {
        ChannelMode.AMBISONIC -> "UsbUac2"
        else -> "AudioRecord"
    }
}
