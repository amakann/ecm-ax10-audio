package com.amakann.ecmax10audio.capture

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.util.Log
import com.amakann.ecmax10audio.device.ChannelMode
import com.amakann.ecmax10audio.device.EcmAx10Profile
import com.amakann.ecmax10audio.device.NegotiatedFormat
import com.amakann.ecmax10audio.device.RecordingParams

/**
 * Exclusive UAC2 capture for 4ch AmbiX via libusb isochronous IN.
 *
 * Android's HAL USB path often only surfaces 2ch (binaural) in SPATIAL — this path
 * claims the streaming interface and reads the real multi-channel ISO endpoint.
 */
class UsbUac2Capture(
    private val usbManager: UsbManager,
    private val device: UsbDevice,
) : CaptureSource {

    override val name: String = "UsbUac2"

    private var connection: UsbDeviceConnection? = null
    private var selected: StreamAlt? = null
    private var channelCount: Int = 4
    private var opened = false

    data class UacAltSettingHint(
        val interfaceId: Int,
        val alternateSetting: Int,
        val endpointAddress: Int,
        val maxPacketSize: Int,
        val notes: String,
    )

    private data class StreamAlt(
        val intf: UsbInterface,
        val endpoint: UsbEndpoint,
        val channels: Int,
        val bytesPerSample: Int,
        val sampleRateHz: Int,
    )

    fun probeDescriptors(): List<UacAltSettingHint> {
        val hints = mutableListOf<UacAltSettingHint>()
        for (i in 0 until device.interfaceCount) {
            val intf = device.getInterface(i)
            if (intf.interfaceClass != UsbConstants.USB_CLASS_AUDIO) continue
            for (e in 0 until intf.endpointCount) {
                val ep = intf.getEndpoint(e)
                if (ep.direction != UsbConstants.USB_DIR_IN) continue
                val iso = ep.type == UsbConstants.USB_ENDPOINT_XFER_ISOC
                hints += UacAltSettingHint(
                    interfaceId = intf.id,
                    alternateSetting = intf.alternateSetting,
                    endpointAddress = ep.address,
                    maxPacketSize = ep.maxPacketSize,
                    notes = buildString {
                        append("subclass=${intf.interfaceSubclass} ")
                        append(if (iso) "ISOCHRONOUS" else "type=${ep.type}")
                        append(" interval=${ep.interval}")
                    },
                )
            }
        }
        Log.i(TAG, "UAC probe for ${device.deviceName}: ${hints.size} IN endpoint(s)")
        hints.forEach { Log.i(TAG, "  $it") }
        return hints
    }

    override fun open(params: RecordingParams): NegotiatedFormat {
        if (params.channelMode != ChannelMode.AMBISONIC) {
            throw CaptureException.Unsupported("UsbUac2Capture is for Ambisonic 4ch")
        }
        if (!usbManager.hasPermission(device)) {
            throw CaptureException.OpenFailed("USB permission not granted")
        }

        val stream = selectBestAmbisonicAlt()
            ?: throw CaptureException.OpenFailed(
                "No isochronous audio IN alt-setting found for Ambisonic",
            )
        selected = stream
        channelCount = stream.channels

        val conn = usbManager.openDevice(device)
            ?: throw CaptureException.OpenFailed("UsbManager.openDevice failed")
        connection = conn

        // Do not claim in Java — libusb claims after wrap_sys_device.
        val fd = conn.fileDescriptor
        if (fd < 0) {
            close()
            throw CaptureException.OpenFailed("Invalid USB file descriptor")
        }

        val rc = try {
            Uac2Native.nativeStart(
                fd = fd,
                iface = stream.intf.id,
                alt = stream.intf.alternateSetting,
                endpoint = stream.endpoint.address,
                maxPacket = stream.endpoint.maxPacketSize,
                channels = stream.channels,
                sampleRate = stream.sampleRateHz,
                bytesPerSample = stream.bytesPerSample,
            )
        } catch (e: UnsatisfiedLinkError) {
            close()
            throw CaptureException.OpenFailed("Native UAC2 library missing", e)
        }

        if (rc != 0) {
            close()
            throw CaptureException.OpenFailed(
                "UAC2 iso start failed (libusb $rc). Close Camera/SAV Tool and retry.",
            )
        }

        opened = true
        return NegotiatedFormat(
            sampleRateHz = stream.sampleRateHz,
            channelCount = stream.channels,
            encodingLabel = when (stream.bytesPerSample) {
                4 -> "UAC2 float32 AmbiX"
                3 -> "UAC2 PCM24 AmbiX"
                else -> "UAC2 PCM16 AmbiX"
            },
            pcmEncoding = stream.bytesPerSample,
        )
    }

    override fun read(floatInterleaved: FloatArray): Int {
        if (!opened) return 0
        val maxFrames = floatInterleaved.size / channelCount
        if (maxFrames <= 0) return 0
        return Uac2Native.nativeRead(floatInterleaved, maxFrames)
    }

    override fun close() {
        if (opened) {
            runCatching { Uac2Native.nativeStop() }
            opened = false
        }
        runCatching { connection?.close() }
        connection = null
        selected = null
    }

    /**
     * Pick the richest ISO IN audio-streaming alt setting.
     * Heuristic for AX10: largest maxPacket among subclass=2 ISO IN endpoints,
     * inferring 4ch float/24/16 from packet size at 48 kHz HS (6 samples/µframe).
     */
    private fun selectBestAmbisonicAlt(): StreamAlt? {
        var best: StreamAlt? = null
        var bestScore = -1

        for (i in 0 until device.interfaceCount) {
            val intf = device.getInterface(i)
            if (intf.interfaceClass != UsbConstants.USB_CLASS_AUDIO) continue
            // AudioStreaming = 0x02; skip AudioControl (0x01)
            if (intf.interfaceSubclass != 0x02 && intf.endpointCount == 0) continue

            for (e in 0 until intf.endpointCount) {
                val ep = intf.getEndpoint(e)
                if (ep.direction != UsbConstants.USB_DIR_IN) continue
                if (ep.type != UsbConstants.USB_ENDPOINT_XFER_ISOC) continue
                if (intf.alternateSetting == 0) continue // alt0 is usually zero-bandwidth

                val mps = ep.maxPacketSize and 0x7FF // strip HS multiplier bits if present
                val inferred = inferFormat(mps) ?: continue
                val (channels, bps) = inferred
                // Prefer 4ch, then higher bit depth, then larger packet
                val score = channels * 1_000_000 + bps * 10_000 + mps
                if (score > bestScore) {
                    bestScore = score
                    best = StreamAlt(
                        intf = intf,
                        endpoint = ep,
                        channels = channels,
                        bytesPerSample = bps,
                        sampleRateHz = EcmAx10Profile.NATIVE_SAMPLE_RATE_HZ,
                    )
                }
            }
        }
        Log.i(TAG, "Selected Ambisonic alt: $best (score=$bestScore)")
        return best
    }

    /**
     * At 48 kHz high-speed, 6 frames/microframe.
     * packet ≈ 6 * channels * bytesPerSample (sometimes × transactions).
     */
    private fun inferFormat(maxPacket: Int): Pair<Int, Int>? {
        val perMicro = 6
        val candidates = listOf(
            4 to 4, // float32
            4 to 3, // pcm24
            4 to 2, // pcm16
            2 to 4,
            2 to 3,
            2 to 2,
        )
        // Exact or near match allowing HS mult (1..3 transactions)
        for (mult in 1..3) {
            for ((ch, bps) in candidates) {
                val expect = perMicro * ch * bps * mult
                if (maxPacket == expect || kotlin.math.abs(maxPacket - expect) <= bps) {
                    return ch to bps
                }
            }
        }
        // Fallback: assume 4ch float if packet is large enough
        if (maxPacket >= perMicro * 4 * 3) return 4 to 4
        if (maxPacket >= perMicro * 4 * 2) return 4 to 2
        return null
    }

    companion object {
        private const val TAG = "UsbUac2Capture"

        fun isLikelyAx10(device: UsbDevice): Boolean =
            EcmAx10Profile.matches(device.vendorId, device.productId)
    }
}
