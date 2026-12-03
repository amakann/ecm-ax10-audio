package com.amakann.ecmax10audio.device

enum class ChannelMode(val label: String, val channelCount: Int) {
    AMBISONIC("Ambisonic (AmbiX)", 4),
    BINAURAL("Binaural", 2),
    STEREO("Stereo", 2),
    MONO("Mono", 1),
}

enum class BitDepthOption(val label: String) {
    DEFAULT("Default (negotiated)"),
    BIT_16("16-bit"),
    BIT_24("24-bit"),
    BIT_32("32-bit float"),
}

enum class SampleRateOption(val label: String, val hz: Int?) {
    DEFAULT("Default", null),
    RATE_48000("48 kHz", 48_000),
    // 44.1 / 96 are intentionally absent for AX10 — no resampling.
}

enum class OutputFormat(val label: String, val extension: String, val isLossy: Boolean) {
    WAV("WAV", "wav", false),
    M4A("M4A / AAC", "m4a", true),
    OPUS("Opus", "ogg", true),
    // MP3 omitted: Android has no stock MP3 encoder.
}

data class RecordingParams(
    val channelMode: ChannelMode = ChannelMode.AMBISONIC,
    val bitDepth: BitDepthOption = BitDepthOption.DEFAULT,
    val sampleRate: SampleRateOption = SampleRateOption.DEFAULT,
    val format: OutputFormat = OutputFormat.WAV,
    /**
     * Post-capture digital attenuator in dB (0…−36). Same gain on all channels (AmbiX-safe).
     * Never positive — attenuate only.
     */
    val inputTrimDb: Float = 0f,
)

data class NegotiatedFormat(
    val sampleRateHz: Int,
    val channelCount: Int,
    val encodingLabel: String,
    val pcmEncoding: Int,
)
