package com.amakann.ecmax10audio.capture

/**
 * JNI bridge to libusb isochronous UAC2 capture.
 */
object Uac2Native {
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
    ): Int

    /** @return frames read into [out] (interleaved float). */
    @JvmStatic
    external fun nativeRead(out: FloatArray, maxFrames: Int): Int

    @JvmStatic
    external fun nativeStop()
}
