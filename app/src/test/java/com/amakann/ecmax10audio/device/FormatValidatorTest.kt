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
    fun formatsOnlyWav() {
        assertTrue(FormatValidator.allowedFormats(ChannelMode.AMBISONIC) == listOf(OutputFormat.WAV))
        assertTrue(FormatValidator.allowedFormats(ChannelMode.STEREO) == listOf(OutputFormat.WAV))
    }
}
