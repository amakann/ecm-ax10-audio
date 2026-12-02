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
 * Exclusive UAC2 capture path for 4ch AmbiX from ECM-AX10.
 *
 * MVP status:
 * - Enumerates audio interfaces / endpoints and claims the interface when permitted.
 * - Parses basic UAC descriptors enough to log alt-setting hints.
 * - Full isochronous IN streaming (libusb/JNI) is stubbed — [open] throws
 *   [CaptureException.Unsupported] until the native iso stack lands.
 *
 * Architecture is intentionally ready: ring-buffer consumer API matches [AudioRecordCapture].
 */
class UsbUac2Capture(
    private val usbManager: UsbManager,
    private val device: UsbDevice,
) : CaptureSource {

    override val name: String = "UsbUac2"

    private var connection: UsbDeviceConnection? = null
    private var claimedInterface: UsbInterface? = null
    private var isoEndpoint: UsbEndpoint? = null

    data class UacAltSettingHint(
        val interfaceId: Int,
        val alternateSetting: Int,
        val endpointAddress: Int,
        val maxPacketSize: Int,
        val notes: String,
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
        hints.forEach { Log.i(TAG, "  iface=${it.interfaceId} alt=${it.alternateSetting} $it") }
        return hints
    }

    /**
     * Claims the streaming interface to detach kernel USB audio (exclusive access).
     * Does not yet start isochronous transfers.
     */
    fun claimExclusive(): Boolean {
        if (!usbManager.hasPermission(device)) {
            throw CaptureException.OpenFailed("USB permission not granted for ${device.deviceName}")
        }
        val streaming = findStreamingInterface()
            ?: throw CaptureException.OpenFailed("No USB audio streaming interface found")
        val conn = usbManager.openDevice(device)
            ?: throw CaptureException.OpenFailed("UsbManager.openDevice returned null")
        val claimed = conn.claimInterface(streaming, true)
        if (!claimed) {
            conn.close()
            throw CaptureException.DeviceBusy(
                "Could not claim USB audio interface — is Camera / SAV Tool holding it?",
            )
        }
        connection = conn
        claimedInterface = streaming
        isoEndpoint = (0 until streaming.endpointCount)
            .map { streaming.getEndpoint(it) }
            .firstOrNull {
                it.direction == UsbConstants.USB_DIR_IN &&
                    it.type == UsbConstants.USB_ENDPOINT_XFER_ISOC
            }
        Log.i(
            TAG,
            "Claimed iface=${streaming.id} isoEp=${isoEndpoint?.address} " +
                "(isochronous transfer stack not yet implemented)",
        )
        return true
    }

    override fun open(params: RecordingParams): NegotiatedFormat {
        if (params.channelMode != ChannelMode.AMBISONIC) {
            throw CaptureException.Unsupported(
                "UsbUac2Capture is for Ambisonic 4ch; use AudioRecord for 2ch modes.",
            )
        }
        probeDescriptors()
        claimExclusive()
        // Architecture is ready, but without JNI isochronous IN we cannot stream PCM yet.
        releaseClaim()
        throw CaptureException.Unsupported(
            "Ambisonic UAC2 isochronous capture is not implemented yet. " +
                "Interface claim/probe works; use Stereo/Binaural + WAV for recording on this build, " +
                "or wait for the native iso transfer module.",
        )
    }

    override fun read(floatInterleaved: FloatArray): Int {
        // Placeholder for future iso → float conversion into the shared ring buffer.
        return 0
    }

    override fun close() {
        releaseClaim()
    }

    private fun releaseClaim() {
        val conn = connection
        val intf = claimedInterface
        if (conn != null && intf != null) {
            runCatching { conn.releaseInterface(intf) }
        }
        runCatching { conn?.close() }
        connection = null
        claimedInterface = null
        isoEndpoint = null
    }

    private fun findStreamingInterface(): UsbInterface? {
        // Prefer audio streaming subclass (0x02); fall back to any audio class with ISO IN.
        var fallback: UsbInterface? = null
        for (i in 0 until device.interfaceCount) {
            val intf = device.getInterface(i)
            if (intf.interfaceClass != UsbConstants.USB_CLASS_AUDIO) continue
            val hasIsoIn = (0 until intf.endpointCount).any { idx ->
                val ep = intf.getEndpoint(idx)
                ep.direction == UsbConstants.USB_DIR_IN &&
                    ep.type == UsbConstants.USB_ENDPOINT_XFER_ISOC
            }
            if (!hasIsoIn) continue
            if (intf.interfaceSubclass == 0x02) return intf
            if (fallback == null) fallback = intf
        }
        return fallback
    }

    companion object {
        private const val TAG = "UsbUac2Capture"

        fun isLikelyAx10(device: UsbDevice): Boolean =
            EcmAx10Profile.matches(device.vendorId, device.productId)
    }
}
