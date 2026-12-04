"""Dump Sony ECM-AX10 USB descriptors if accessible via pyusb/WinUSB."""
import sys

try:
    import usb.core
    import usb.util
except Exception as e:
    print("pyusb not available:", e)
    sys.exit(0)

dev = usb.core.find(idVendor=0x054c, idProduct=0x102f)
print("device:", dev)
if not dev:
    print("ECM-AX10 not found via libusb backend (Windows may hold it with WDM audio).")
    sys.exit(0)

print("bNumConfigurations", dev.bNumConfigurations)
for cfg in dev:
    print("config", cfg.bConfigurationValue)
    for intf in cfg:
        print(
            " intf",
            intf.bInterfaceNumber,
            "alt",
            intf.bAlternateSetting,
            "class",
            intf.bInterfaceClass,
            "sub",
            intf.bInterfaceSubClass,
            "proto",
            intf.bInterfaceProtocol,
            "eps",
            intf.bNumEndpoints,
        )
        for ep in intf:
            xfer = ep.bmAttributes & 0x3
            xfer_name = {0: "CTRL", 1: "ISO", 2: "BULK", 3: "INT"}.get(xfer, str(xfer))
            print(
                "  ep",
                hex(ep.bEndpointAddress),
                xfer_name,
                "mps",
                ep.wMaxPacketSize,
                "interval",
                ep.bInterval,
            )
