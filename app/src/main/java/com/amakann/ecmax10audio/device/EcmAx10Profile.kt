package com.amakann.ecmax10audio.device

/**
 * Sony ECM-AX10 USB identity and capability profile.
 *
 * Confirmed on Windows host: VID 0x054C / PID 0x102F (UAC2 composite).
 */
object EcmAx10Profile {
    const val VENDOR_ID = 0x054C
    const val PRODUCT_ID = 0x102F
    const val DISPLAY_NAME = "ECM-AX10"

    /** Native rate; AX10 does not offer 44.1 or 96. */
    const val NATIVE_SAMPLE_RATE_HZ = 48_000

    val supportedSampleRatesHz: List<Int> = listOf(NATIVE_SAMPLE_RATE_HZ)

    val supportedBitDepths: List<BitDepthOption> = BitDepthOption.entries

    fun matches(vendorId: Int, productId: Int): Boolean =
        vendorId == VENDOR_ID && productId == PRODUCT_ID

    fun resolveSampleRateHz(option: SampleRateOption): Int =
        option.hz ?: NATIVE_SAMPLE_RATE_HZ
}
