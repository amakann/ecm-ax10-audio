package com.amakann.ecmax10audio.capture

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDeviceConnection
import android.util.Log

/**
 * Parses USB configuration descriptors for UAC1/UAC2 audio streaming alt-settings.
 */
object UacConfigParser {

    data class StreamingAlt(
        val interfaceId: Int,
        val alternateSetting: Int,
        val endpointAddress: Int,
        val maxPacketSize: Int,
        val channels: Int,
        val bytesPerSample: Int,
        val bitResolution: Int,
        val ieeeFloat: Boolean,
        val sampleRateHz: Int,
    )

    fun fetchConfigDescriptor(conn: UsbDeviceConnection): ByteArray? {
        val head = ByteArray(9)
        val n = conn.controlTransfer(
            0x80, // device-to-host, standard, device
            0x06, // GET_DESCRIPTOR
            (0x02 shl 8), // CONFIGURATION
            0,
            head,
            head.size,
            1000,
        )
        if (n < 9) {
            Log.w(TAG, "config head read failed: $n")
            return null
        }
        val total = (head[2].toInt() and 0xff) or ((head[3].toInt() and 0xff) shl 8)
        if (total < 9 || total > 16_384) return null
        val full = ByteArray(total)
        val n2 = conn.controlTransfer(0x80, 0x06, (0x02 shl 8), 0, full, total, 2000)
        return if (n2 >= total) full else null
    }

    fun parseStreamingAlts(config: ByteArray, preferRateHz: Int = 48_000): List<StreamingAlt> {
        val alts = mutableListOf<StreamingAlt>()
        var offset = 0
        var curIface = -1
        var curAlt = -1
        var curClass = -1
        var curSub = -1
        var nrChannels = 0
        var bmFormats = 0
        var subslot = 0
        var bitRes = 0
        var formatType = 0

        while (offset + 1 < config.size) {
            val len = config[offset].toInt() and 0xff
            if (len < 2 || offset + len > config.size) break
            val dtype = config[offset + 1].toInt() and 0xff

            when (dtype) {
                0x04 -> { // USB_DT_INTERFACE
                    // flush previous incomplete — endpoints come after format descs
                    curIface = config[offset + 2].toInt() and 0xff
                    curAlt = config[offset + 3].toInt() and 0xff
                    curClass = config[offset + 5].toInt() and 0xff
                    curSub = config[offset + 6].toInt() and 0xff
                    nrChannels = 0
                    bmFormats = 0
                    subslot = 0
                    bitRes = 0
                    formatType = 0
                }
                0x24 -> { // CS_INTERFACE
                    if (curClass != UsbConstants.USB_CLASS_AUDIO) {
                        // skip
                    } else {
                        val subtype = config[offset + 2].toInt() and 0xff
                        if (curSub == 0x02) { // AudioStreaming
                            when (subtype) {
                                0x01 -> { // AS_GENERAL
                                    // UAC2 AS_GENERAL layout (bLength >= 16):
                                    // 3:bTerminalLink 4:bmControls 5:bFormatType
                                    // 6..9:bmFormats 10:bNrChannels 11..14:bmChannelConfig 15:iChannelNames
                                    if (len >= 16) {
                                        formatType = config[offset + 5].toInt() and 0xff
                                        bmFormats = (config[offset + 6].toInt() and 0xff) or
                                            ((config[offset + 7].toInt() and 0xff) shl 8) or
                                            ((config[offset + 8].toInt() and 0xff) shl 16) or
                                            ((config[offset + 9].toInt() and 0xff) shl 24)
                                        nrChannels = config[offset + 10].toInt() and 0xff
                                    } else if (len >= 7) {
                                        // UAC1 AS_GENERAL: 3:term 4:delay 5..6:wFormatTag 7:bNrChannels...
                                        nrChannels = config[offset + 7].toInt() and 0xff
                                        val formatTag = (config[offset + 5].toInt() and 0xff) or
                                            ((config[offset + 6].toInt() and 0xff) shl 8)
                                        bmFormats = if (formatTag == 0x0001) 0x1 else if (formatTag == 0x0003) 0x4 else 0
                                        formatType = 1
                                    }
                                }
                                0x02 -> { // Format Type
                                    // UAC2 Type I: 3:bFormatType 4:bSubslotSize 5:bBitResolution
                                    if (len >= 6) {
                                        formatType = config[offset + 3].toInt() and 0xff
                                        subslot = config[offset + 4].toInt() and 0xff
                                        bitRes = config[offset + 5].toInt() and 0xff
                                    }
                                }
                            }
                        }
                    }
                }
                0x05 -> { // USB_DT_ENDPOINT
                    if (curClass == UsbConstants.USB_CLASS_AUDIO &&
                        curSub == 0x02 &&
                        curAlt > 0 &&
                        len >= 7
                    ) {
                        val addr = config[offset + 2].toInt() and 0xff
                        val attr = config[offset + 3].toInt() and 0xff
                        val mps = (config[offset + 4].toInt() and 0xff) or
                            ((config[offset + 5].toInt() and 0xff) shl 8)
                        val isIn = (addr and 0x80) != 0
                        val isIso = (attr and 0x03) == UsbConstants.USB_ENDPOINT_XFER_ISOC
                        if (isIn && isIso && nrChannels > 0 && subslot > 0) {
                            val base = mps and 0x7FF
                            val transactions = ((mps shr 11) and 0x3) + 1
                            val effective = base * transactions
                            val ieeeFloat = (bmFormats and 0x4) != 0 ||
                                (bitRes == 32 && subslot == 4 && (bmFormats and 0x1) == 0)
                            alts += StreamingAlt(
                                interfaceId = curIface,
                                alternateSetting = curAlt,
                                endpointAddress = addr,
                                maxPacketSize = effective,
                                channels = nrChannels,
                                bytesPerSample = subslot,
                                bitResolution = bitRes,
                                ieeeFloat = ieeeFloat || (subslot == 4 && bitRes == 32 && (bmFormats and 0x4) != 0),
                                sampleRateHz = preferRateHz,
                            )
                            Log.i(
                                TAG,
                                "AS iface=$curIface alt=$curAlt ep=${addr.toString(16)} " +
                                    "ch=$nrChannels subslot=$subslot bits=$bitRes float=$ieeeFloat " +
                                    "mps=$effective formats=0x${bmFormats.toString(16)}",
                            )
                        }
                    }
                }
            }
            offset += len
        }
        return alts
    }

    fun pickAmbisonic(alts: List<StreamingAlt>): StreamingAlt? {
        // Prefer 4ch, float32, then 24-bit, then 16-bit
        return alts
            .filter { it.channels >= 4 }
            .maxWithOrNull(
                compareBy<StreamingAlt> { it.channels }
                    .thenBy { if (it.ieeeFloat) 2 else if (it.bytesPerSample >= 3) 1 else 0 }
                    .thenBy { it.bitResolution }
                    .thenBy { it.maxPacketSize },
            )
            ?: alts.maxWithOrNull(
                compareBy<StreamingAlt> { it.channels }
                    .thenBy { it.bytesPerSample }
                    .thenBy { it.maxPacketSize },
            )
    }

    private const val TAG = "UacConfigParser"
}
