cmake_minimum_required(VERSION 3.22.1)
project(ecmax10_uac2)

set(LIBUSB_ROOT ${CMAKE_SOURCE_DIR}/../../../../third_party/libusb)

# Static libusb → one JNI .so instead of shipping libusb1.0.so separately.
add_library(usb1.0 STATIC
    ${LIBUSB_ROOT}/libusb/core.c
    ${LIBUSB_ROOT}/libusb/descriptor.c
    ${LIBUSB_ROOT}/libusb/hotplug.c
    ${LIBUSB_ROOT}/libusb/io.c
    ${LIBUSB_ROOT}/libusb/sync.c
    ${LIBUSB_ROOT}/libusb/strerror.c
    ${LIBUSB_ROOT}/libusb/os/linux_usbfs.c
    ${LIBUSB_ROOT}/libusb/os/events_posix.c
    ${LIBUSB_ROOT}/libusb/os/threads_posix.c
    ${LIBUSB_ROOT}/libusb/os/linux_netlink.c
)

target_include_directories(usb1.0 PRIVATE
    ${LIBUSB_ROOT}/android
    ${LIBUSB_ROOT}/libusb
    ${LIBUSB_ROOT}/libusb/os
)

target_compile_options(usb1.0 PRIVATE
    -fvisibility=hidden
    -pthread
    -Os
    -ffunction-sections
    -fdata-sections
)
target_link_libraries(usb1.0 log)

add_library(uac2_capture SHARED
    uac2_capture_jni.cpp
)

target_include_directories(uac2_capture PRIVATE
    ${LIBUSB_ROOT}/android
    ${LIBUSB_ROOT}/libusb
)

target_compile_options(uac2_capture PRIVATE -Os -ffunction-sections -fdata-sections)
target_link_options(uac2_capture PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL)
target_link_libraries(uac2_capture usb1.0 log android)
