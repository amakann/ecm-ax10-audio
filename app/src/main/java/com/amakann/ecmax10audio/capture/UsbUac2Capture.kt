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
 */
class UsbUac2Capture(
    private val usbManager: UsbManager,
    private val device: UsbDevice,
) : CaptureSource {

    override val name: String = "UsbUac2"

    private var connection: UsbDeviceConnection? = null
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
        val sampleFormat: Int,
        val sampleRateHz: Int,
        val label: String,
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

        val conn = usbManager.openDevice(device)
            ?: throw CaptureException.OpenFailed("UsbManager.openDevice failed")
        connection = conn

        val stream = selectBestAmbisonicAlt(conn)
            ?: run {
                close()
                throw CaptureException.OpenFailed(
                    "No 4ch isochronous Ambisonic alt-setting found",
                )
            }
        channelCount = stream.channels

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
                maxPacket = stream.endpoint.maxPacketSize.coerceAtLeast(stream.bytesPerSample * stream.channels),
                channels = stream.channels,
                sampleRate = stream.sampleRateHz,
                bytesPerSample = stream.bytesPerSample,
                sampleFormat = stream.sampleFormat,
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
            encodingLabel = stream.label,
            pcmEncoding = stream.sampleFormat,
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
    }

    private fun selectBestAmbisonicAlt(conn: UsbDeviceConnection): StreamAlt? {
        val config = UacConfigParser.fetchConfigDescriptor(conn)
        val parsed = config?.let { UacConfigParser.parseStreamingAlts(it) }.orEmpty()
        val picked = UacConfigParser.pickAmbisonic(parsed)
        if (picked != null) {
            val intf = findInterface(picked.interfaceId, picked.alternateSetting)
            val ep = intf?.let { findEndpoint(it, picked.endpointAddress) }
            if (intf != null && ep != null) {
                val fmt = when {
                    picked.ieeeFloat -> Uac2Native.FORMAT_F32
                    picked.bytesPerSample >= 4 -> Uac2Native.FORMAT_S32
                    picked.bytesPerSample == 3 -> Uac2Native.FORMAT_S24
                    else -> Uac2Native.FORMAT_S16
                }
                val label = when (fmt) {
                    Uac2Native.FORMAT_F32 -> "UAC2 float32 AmbiX"
                    Uac2Native.FORMAT_S32 -> "UAC2 PCM32 AmbiX"
                    Uac2Native.FORMAT_S24 -> "UAC2 PCM24 AmbiX"
                    else -> "UAC2 PCM16 AmbiX"
                }
                Log.i(TAG, "Using descriptor-picked alt: $picked → $label")
                return StreamAlt(
                    intf = intf,
                    endpoint = ep,
                    channels = picked.channels,
                    bytesPerSample = picked.bytesPerSample,
                    sampleFormat = fmt,
                    sampleRateHz = picked.sampleRateHz,
                    label = label,
                )
            }
        }

        // Fallback heuristic if descriptor parse failed
        return selectByHeuristic()
    }

    private fun findInterface(id: Int, alt: Int): UsbInterface? {
        for (i in 0 until device.interfaceCount) {
            val intf = device.getInterface(i)
            if (intf.id == id && intf.alternateSetting == alt) return intf
        }
        // Some stacks only expose one alt per id — match id only
        for (i in 0 until device.interfaceCount) {
            val intf = device.getInterface(i)
            if (intf.id == id) return intf
        }
        return null
    }

    private fun findEndpoint(intf: UsbInterface, address: Int): UsbEndpoint? {
        for (e in 0 until intf.endpointCount) {
            val ep = intf.getEndpoint(e)
            if (ep.address == address) return ep
        }
        return (0 until intf.endpointCount)
            .map { intf.getEndpoint(it) }
            .firstOrNull {
                it.direction == UsbConstants.USB_DIR_IN &&
                    it.type == UsbConstants.USB_ENDPOINT_XFER_ISOC
            }
    }

    private fun selectByHeuristic(): StreamAlt? {
        var best: StreamAlt? = null
        var bestScore = -1
        for (i in 0 until device.interfaceCount) {
            val intf = device.getInterface(i)
            if (intf.interfaceClass != UsbConstants.USB_CLASS_AUDIO) continue
            if (intf.alternateSetting == 0) continue
            for (e in 0 until intf.endpointCount) {
                val ep = intf.getEndpoint(e)
                if (ep.direction != UsbConstants.USB_DIR_IN) continue
                if (ep.type != UsbConstants.USB_ENDPOINT_XFER_ISOC) continue
                val mps = ep.maxPacketSize
                // Prefer packet sizes that match 4ch @ 48k HS (6 samples/µframe)
                val candidates = listOf(
                    Triple(4, 4, Uac2Native.FORMAT_F32),
                    Triple(4, 4, Uac2Native.FORMAT_S32),
                    Triple(4, 3, Uac2Native.FORMAT_S24),
                    Triple(4, 2, Uac2Native.FORMAT_S16),
                )
                for ((ch, bps, fmt) in candidates) {
                    val expect = 6 * ch * bps
                    if (mps == expect || mps == expect * 2 || mps == expect * 3 ||
                        kotlin.math.abs(mps - expect) <= bps
                    ) {
                        val score = ch * 1_000_000 + bps * 10_000 + mps
                        if (score > bestScore) {
                            bestScore = score
                            best = StreamAlt(
                                intf = intf,
                                endpoint = ep,
                                channels = ch,
                                bytesPerSample = bps,
                                sampleFormat = fmt,
                                sampleRateHz = EcmAx10Profile.NATIVE_SAMPLE_RATE_HZ,
                                label = "UAC2 heuristic ch=$ch bps=$bps",
                            )
                        }
                    }
                }
            }
        }
        Log.i(TAG, "Heuristic Ambisonic alt: $best score=$bestScore")
        return best
    }

    companion object {
        private const val TAG = "UsbUac2Capture"
    }
}
