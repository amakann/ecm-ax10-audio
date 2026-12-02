package com.amakann.ecmax10audio.capture

/**
 * JNI bridge to libusb isochronous UAC2 capture.
 *
 * sampleFormat: 0=S16, 1=S24, 2=S32, 3=F32
 */
object Uac2Native {
    const val FORMAT_S16 = 0
    const val FORMAT_S24 = 1
    const val FORMAT_S32 = 2
    const val FORMAT_F32 = 3

    init {
        System.loadLibrary("uac2_capture")
    }

    @JvmStatic
    external fun nativeStart(
        fd: Int,
        iface: Int,
        alt: Int,
        endpoint: Int,
        maxPacket: Int,
        channels: Int,
        sampleRate: Int,
        bytesPerSample: Int,
        sampleFormat: Int,
    ): Int

    /** @return frames read into [out] (interleaved float). */
    @JvmStatic
    external fun nativeRead(out: FloatArray, maxFrames: Int): Int

    @JvmStatic
    external fun nativeStop()
}
