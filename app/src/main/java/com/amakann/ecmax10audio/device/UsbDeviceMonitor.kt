package com.amakann.ecmax10audio.device

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ConnectedUsbAudioDevice(
    val device: UsbDevice,
    val displayName: String,
    val vendorId: Int,
    val productId: Int,
    val isEcmAx10: Boolean,
    val hasPermission: Boolean,
    val supportedSampleRatesHz: List<Int>,
    val maxChannelsHint: Int,
)

class UsbDeviceMonitor(private val context: Context) {

    private val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager

    private val _device = MutableStateFlow<ConnectedUsbAudioDevice?>(null)
    val device: StateFlow<ConnectedUsbAudioDevice?> = _device.asStateFlow()

    private val permissionAction = "${context.packageName}.USB_PERMISSION"
    private var registered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                UsbManager.ACTION_USB_DEVICE_ATTACHED,
                UsbManager.ACTION_USB_DEVICE_DETACHED,
                permissionAction,
                -> refresh()
            }
        }
    }

    fun start() {
        if (registered) {
            refresh()
            return
        }
        val filter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction(permissionAction)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // USB attach/detach are system broadcasts — must be EXPORTED to receive them.
            // Permission result is delivered via our app-scoped PendingIntent.
            context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            context.registerReceiver(receiver, filter)
        }
        registered = true
        refresh()
    }

    fun stop() {
        if (!registered) return
        runCatching { context.unregisterReceiver(receiver) }
        registered = false
    }

    fun refresh() {
        val candidate = usbManager.deviceList.values.firstOrNull { isAudioCandidate(it) }
        _device.value = candidate?.let { mapDevice(it) }
    }

    fun requestPermission(device: UsbDevice) {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        // Explicit package required so the grant result reaches our non-exported path safely.
        val intent = Intent(permissionAction).setPackage(context.packageName)
        val pi = PendingIntent.getBroadcast(context, 0, intent, flags)
        runCatching { usbManager.requestPermission(device, pi) }
    }

    fun hasPermission(device: UsbDevice): Boolean = usbManager.hasPermission(device)

    private fun mapDevice(device: UsbDevice): ConnectedUsbAudioDevice {
        val isAx10 = EcmAx10Profile.matches(device.vendorId, device.productId)
        return ConnectedUsbAudioDevice(
            device = device,
            displayName = device.productName?.takeIf { it.isNotBlank() }
                ?: if (isAx10) EcmAx10Profile.DISPLAY_NAME else "USB Audio ${device.deviceName}",
            vendorId = device.vendorId,
            productId = device.productId,
            isEcmAx10 = isAx10,
            hasPermission = usbManager.hasPermission(device),
            supportedSampleRatesHz = if (isAx10) {
                EcmAx10Profile.supportedSampleRatesHz
            } else {
                listOf(EcmAx10Profile.NATIVE_SAMPLE_RATE_HZ)
            },
            maxChannelsHint = if (isAx10) 4 else 2,
        )
    }

    private fun isAudioCandidate(device: UsbDevice): Boolean {
        if (EcmAx10Profile.matches(device.vendorId, device.productId)) return true
        for (i in 0 until device.interfaceCount) {
            val intf = device.getInterface(i)
            if (intf.interfaceClass == UsbConstants.USB_CLASS_AUDIO) return true
        }
        return false
    }
}
