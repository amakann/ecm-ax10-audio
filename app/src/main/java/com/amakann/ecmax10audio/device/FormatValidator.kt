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
    ): ValidationResult {
        val reasons = mutableListOf<String>()

        if (!deviceConnected) {
            reasons += "Connect ECM-AX10 over USB-OTG to record."
        }

        val requestedRate = EcmAx10Profile.resolveSampleRateHz(params.sampleRate)
        if (requestedRate !in deviceRatesHz) {
            reasons += "Sample rate ${requestedRate} Hz is not reported by the connected device."
        }

        return ValidationResult(valid = reasons.isEmpty(), reasons = reasons)
    }

    fun allowedFormats(channelMode: ChannelMode): List<OutputFormat> =
        listOf(OutputFormat.WAV)

    fun allowedSampleRates(deviceRatesHz: List<Int>): List<SampleRateOption> {
        val options = mutableListOf(SampleRateOption.DEFAULT)
        if (48_000 in deviceRatesHz) {
            options += SampleRateOption.RATE_48000
        }
        return options
    }
}
