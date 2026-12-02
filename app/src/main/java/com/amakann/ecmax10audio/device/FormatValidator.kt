package com.amakann.ecmax10audio.device

data class ValidationResult(
    val valid: Boolean,
    val reasons: List<String> = emptyList(),
) {
    val message: String?
        get() = reasons.firstOrNull()
}

object FormatValidator {

    fun validate(
        params: RecordingParams,
        deviceConnected: Boolean = true,
        deviceRatesHz: List<Int> = EcmAx10Profile.supportedSampleRatesHz,
        aacSupported: Boolean = true,
        opusSupported: Boolean = true,
    ): ValidationResult {
        val reasons = mutableListOf<String>()

        if (!deviceConnected) {
            reasons += "Connect ECM-AX10 over USB-OTG to record."
        }

        val requestedRate = EcmAx10Profile.resolveSampleRateHz(params.sampleRate)
        if (requestedRate !in deviceRatesHz) {
            reasons += "Sample rate ${requestedRate} Hz is not reported by the connected device."
        }

        when (params.format) {
            OutputFormat.M4A -> {
                if (!aacSupported) reasons += "M4A/AAC encoding is not available on this device."
                if (params.channelMode == ChannelMode.AMBISONIC) {
                    reasons += "Ambisonic cannot be stored in M4A/AAC (stereo/mono only)."
                }
            }
            OutputFormat.OPUS -> {
                if (!opusSupported) reasons += "Opus encoding is not available on this device."
                if (params.channelMode == ChannelMode.AMBISONIC) {
                    reasons += "Ambisonic Opus (RFC 8486) is not in MVP — use WAV."
                }
            }
            OutputFormat.WAV -> Unit
        }

        if (params.channelMode == ChannelMode.AMBISONIC && params.format.isLossy) {
            if (reasons.none { it.contains("Ambisonic") }) {
                reasons += "Ambisonic capture requires lossless WAV for MVP."
            }
        }

        return ValidationResult(valid = reasons.isEmpty(), reasons = reasons)
    }

    fun allowedFormats(channelMode: ChannelMode): List<OutputFormat> =
        when (channelMode) {
            ChannelMode.AMBISONIC -> listOf(OutputFormat.WAV)
            else -> listOf(OutputFormat.WAV, OutputFormat.M4A, OutputFormat.OPUS)
        }

    fun allowedSampleRates(deviceRatesHz: List<Int>): List<SampleRateOption> {
        val options = mutableListOf(SampleRateOption.DEFAULT)
        if (48_000 in deviceRatesHz) {
            options += SampleRateOption.RATE_48000
        }
        return options
    }
}
