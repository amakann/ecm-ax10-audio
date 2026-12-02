package com.amakann.ecmax10audio.device

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FormatValidatorTest {

    @Test
    fun ambisonicWavIsValid() {
        val result = FormatValidator.validate(
            RecordingParams(
                channelMode = ChannelMode.AMBISONIC,
                format = OutputFormat.WAV,
            ),
        )
        assertTrue(result.valid)
    }

    @Test
    fun ambisonicM4aIsBlocked() {
        val result = FormatValidator.validate(
            RecordingParams(
                channelMode = ChannelMode.AMBISONIC,
                format = OutputFormat.M4A,
            ),
        )
        assertFalse(result.valid)
    }

    @Test
    fun ambisonicOpusIsBlockedInMvp() {
        val result = FormatValidator.validate(
            RecordingParams(
                channelMode = ChannelMode.AMBISONIC,
                format = OutputFormat.OPUS,
            ),
        )
        assertFalse(result.valid)
    }

    @Test
    fun stereoM4aAllowedWhenAacSupported() {
        val result = FormatValidator.validate(
            RecordingParams(
                channelMode = ChannelMode.STEREO,
                format = OutputFormat.M4A,
            ),
            aacSupported = true,
        )
        assertTrue(result.valid)
    }

    @Test
    fun unsupportedDeviceRateRejected() {
        val result = FormatValidator.validate(
            RecordingParams(sampleRate = SampleRateOption.RATE_48000),
            deviceRatesHz = emptyList(),
        )
        assertFalse(result.valid)
    }

    @Test
    fun sampleRatePickerOnlyListsDeviceRates() {
        val rates = FormatValidator.allowedSampleRates(listOf(48_000))
        assertTrue(rates.contains(SampleRateOption.DEFAULT))
        assertTrue(rates.contains(SampleRateOption.RATE_48000))
        assertTrue(rates.none { it.hz == 44_100 || it.hz == 96_000 })
    }

    @Test
    fun ambisonicFormatsOnlyWav() {
        assertTrue(FormatValidator.allowedFormats(ChannelMode.AMBISONIC) == listOf(OutputFormat.WAV))
    }
}
