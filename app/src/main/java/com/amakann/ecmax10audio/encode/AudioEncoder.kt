package com.amakann.ecmax10audio.encode

import com.amakann.ecmax10audio.device.BitDepthOption
import com.amakann.ecmax10audio.device.ChannelMode
import com.amakann.ecmax10audio.device.OutputFormat
import java.io.File

interface AudioEncoder {
    fun writeFrames(floatInterleaved: FloatArray, frameCount: Int)
    fun finish(): File
    fun cancel()
}

object EncoderFactory {
    fun create(
        format: OutputFormat,
        file: File,
        sampleRateHz: Int,
        channelCount: Int,
        channelMode: ChannelMode,
        bitDepth: BitDepthOption,
    ): AudioEncoder {
        require(format == OutputFormat.WAV) { "Only WAV is supported" }
        return WavWriter(
            file = file,
            sampleRateHz = sampleRateHz,
            channelCount = channelCount,
            bitDepth = bitDepth,
            ambisonic = channelMode == ChannelMode.AMBISONIC,
        )
    }
}
