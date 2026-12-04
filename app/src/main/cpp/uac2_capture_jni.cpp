#include <android/log.h>
#include <jni.h>
#include <libusb.h>

#include <atomic>
#include <cstring>
#include <mutex>
#include <thread>
#include <vector>

#define LOG_TAG "Uac2Native"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

constexpr int kNumTransfers = 16;
constexpr int kPacketsPerTransfer = 8;
constexpr int kRingFrames = 48000;

enum class SampleFormat : int {
    S16 = 0,
    S24 = 1,
    S32 = 2,
    F32 = 3,
};

struct CaptureState {
    libusb_context *ctx = nullptr;
    libusb_device_handle *handle = nullptr;
    std::atomic<bool> running{false};
    std::thread eventThread;

    int endpoint = 0;
    int maxPacket = 0;
    int channels = 4;
    int sampleRate = 48000;
    int bytesPerSample = 4;
    SampleFormat format = SampleFormat::F32;
    int iface = 0;

    std::mutex ringMu;
    std::vector<float> ring;
    size_t ringWrite = 0;
    size_t ringRead = 0;
    size_t ringCount = 0;

    libusb_transfer *transfers[kNumTransfers]{};
    std::vector<uint8_t> transferBufs[kNumTransfers];
};

CaptureState g;

void stopCaptureInternal();

void pushFrames(const float *interleaved, int frames) {
    if (frames <= 0) return;
    const int ch = g.channels;
    std::lock_guard<std::mutex> lock(g.ringMu);
    for (int f = 0; f < frames; ++f) {
        if (g.ringCount >= kRingFrames) {
            g.ringRead = (g.ringRead + 1) % kRingFrames;
            g.ringCount--;
        }
        for (int c = 0; c < ch; ++c) {
            g.ring[(g.ringWrite * ch) + c] = interleaved[f * ch + c];
        }
        g.ringWrite = (g.ringWrite + 1) % kRingFrames;
        g.ringCount++;
    }
}

int popFrames(float *outInterleaved, int maxFrames) {
    const int ch = g.channels;
    std::lock_guard<std::mutex> lock(g.ringMu);
    const int n = std::min(maxFrames, static_cast<int>(g.ringCount));
    for (int f = 0; f < n; ++f) {
        for (int c = 0; c < ch; ++c) {
            outInterleaved[f * ch + c] = g.ring[(g.ringRead * ch) + c];
        }
        g.ringRead = (g.ringRead + 1) % kRingFrames;
        g.ringCount--;
    }
    return n;
}

inline float decodeSample(const uint8_t *s) {
    switch (g.format) {
        case SampleFormat::F32: {
            float v;
            std::memcpy(&v, s, 4);
            return v;
        }
        case SampleFormat::S32: {
            int32_t i;
            std::memcpy(&i, s, 4);
            return i / 2147483648.f;
        }
        case SampleFormat::S24: {
            int32_t i = (s[2] << 16) | (s[1] << 8) | s[0];
            if (i & 0x800000) i |= ~0xFFFFFF;
            return i / 8388608.f;
        }
        case SampleFormat::S16:
        default: {
            int16_t i;
            std::memcpy(&i, s, 2);
            return i / 32768.f;
        }
    }
}

void decodePacket(const uint8_t *data, int len) {
    if (len <= 0 || g.channels <= 0) return;
    const int bps = g.bytesPerSample;
    const int frameBytes = bps * g.channels;
    if (frameBytes <= 0 || len < frameBytes) return;
    // Ignore trailing pad bytes that aren't a full frame
    const int frames = len / frameBytes;
    std::vector<float> tmp(static_cast<size_t>(frames) * g.channels);

    for (int f = 0; f < frames; ++f) {
        const uint8_t *p = data + f * frameBytes;
        for (int c = 0; c < g.channels; ++c) {
            tmp[static_cast<size_t>(f * g.channels + c)] = decodeSample(p + c * bps);
        }
    }
    pushFrames(tmp.data(), frames);
}

void LIBUSB_CALL isoCallback(libusb_transfer *xfr) {
    if (!g.running.load()) return;
    if (xfr->status == LIBUSB_TRANSFER_COMPLETED ||
        xfr->status == LIBUSB_TRANSFER_TIMED_OUT) {
        for (int i = 0; i < xfr->num_iso_packets; ++i) {
            auto &pkt = xfr->iso_packet_desc[i];
            if (pkt.status == LIBUSB_TRANSFER_COMPLETED && pkt.actual_length > 0) {
                const uint8_t *data = libusb_get_iso_packet_buffer_simple(xfr, i);
                if (data) decodePacket(data, pkt.actual_length);
            }
        }
    } else if (xfr->status != LIBUSB_TRANSFER_CANCELLED) {
        LOGE("iso transfer status=%d", xfr->status);
    }

    if (g.running.load()) {
        const int rc = libusb_submit_transfer(xfr);
        if (rc != 0) {
            LOGE("resubmit failed: %s", libusb_strerror(static_cast<libusb_error>(rc)));
        }
    }
}

void eventLoop() {
    while (g.running.load()) {
        timeval tv{0, 50000};
        libusb_handle_events_timeout_completed(g.ctx, &tv, nullptr);
    }
}

int startCapture(int fd, int iface, int alt, int endpoint, int maxPacket,
                 int channels, int sampleRate, int bytesPerSample, int sampleFormat) {
    stopCaptureInternal();

    g.iface = iface;
    g.endpoint = endpoint;
    g.maxPacket = maxPacket;
    g.channels = channels;
    g.sampleRate = sampleRate;
    g.bytesPerSample = bytesPerSample;
    g.format = static_cast<SampleFormat>(sampleFormat);
    g.ring.assign(static_cast<size_t>(kRingFrames) * channels, 0.f);
    g.ringWrite = g.ringRead = g.ringCount = 0;

    int rc = libusb_set_option(nullptr, LIBUSB_OPTION_NO_DEVICE_DISCOVERY);
    (void)rc;
    rc = libusb_init(&g.ctx);
    if (rc != 0) {
        LOGE("libusb_init: %s", libusb_strerror(static_cast<libusb_error>(rc)));
        return rc;
    }

    rc = libusb_wrap_sys_device(g.ctx, fd, &g.handle);
    if (rc != 0) {
        LOGE("wrap_sys_device: %s", libusb_strerror(static_cast<libusb_error>(rc)));
        libusb_exit(g.ctx);
        g.ctx = nullptr;
        return rc;
    }

    libusb_set_auto_detach_kernel_driver(g.handle, 1);
    rc = libusb_claim_interface(g.handle, iface);
    if (rc != 0) {
        LOGE("claim_interface: %s", libusb_strerror(static_cast<libusb_error>(rc)));
        libusb_close(g.handle);
        g.handle = nullptr;
        libusb_exit(g.ctx);
        g.ctx = nullptr;
        return rc;
    }

    // Best-effort UAC2 clock sample-rate set on common clock IDs 1..8
    {
        uint8_t rate[4] = {
            static_cast<uint8_t>(sampleRate & 0xff),
            static_cast<uint8_t>((sampleRate >> 8) & 0xff),
            static_cast<uint8_t>((sampleRate >> 16) & 0xff),
            static_cast<uint8_t>((sampleRate >> 24) & 0xff),
        };
        for (int clockId = 1; clockId <= 8; ++clockId) {
            // class-specific, interface, host-to-device; SET_CUR; CS_SAM_FREQ << 8
            const int wIndex = (clockId << 8) | 0; // AC interface often 0
            libusb_control_transfer(
                g.handle,
                0x21,
                0x01,
                0x0100,
                wIndex,
                rate,
                4,
                100);
        }
    }

    rc = libusb_set_interface_alt_setting(g.handle, iface, alt);
    if (rc != 0) {
        LOGE("set_interface_alt_setting(%d,%d): %s", iface, alt,
             libusb_strerror(static_cast<libusb_error>(rc)));
        libusb_release_interface(g.handle, iface);
        libusb_close(g.handle);
        g.handle = nullptr;
        libusb_exit(g.ctx);
        g.ctx = nullptr;
        return rc;
    }

    g.running = true;
    g.eventThread = std::thread(eventLoop);

    const int packetLen = maxPacket > 0 ? maxPacket : (channels * bytesPerSample * 6);
    const int bufLen = kPacketsPerTransfer * packetLen;
    for (int i = 0; i < kNumTransfers; ++i) {
        g.transferBufs[i].assign(bufLen, 0);
        g.transfers[i] = libusb_alloc_transfer(kPacketsPerTransfer);
        if (!g.transfers[i]) {
            LOGE("alloc_transfer failed");
            stopCaptureInternal();
            return LIBUSB_ERROR_NO_MEM;
        }
        libusb_fill_iso_transfer(
            g.transfers[i],
            g.handle,
            endpoint,
            g.transferBufs[i].data(),
            bufLen,
            kPacketsPerTransfer,
            isoCallback,
            nullptr,
            1000);
        libusb_set_iso_packet_lengths(g.transfers[i], packetLen);
        rc = libusb_submit_transfer(g.transfers[i]);
        if (rc != 0) {
            LOGE("submit_transfer[%d]: %s", i, libusb_strerror(static_cast<libusb_error>(rc)));
            stopCaptureInternal();
            return rc;
        }
    }

    LOGI("UAC2 start iface=%d alt=%d ep=0x%02x pkt=%d ch=%d bps=%d fmt=%d rate=%d",
         iface, alt, endpoint, packetLen, channels, bytesPerSample, sampleFormat, sampleRate);
    return 0;
}

void stopCaptureInternal() {
    g.running = false;
    if (g.eventThread.joinable()) {
        g.eventThread.join();
    }
    for (int i = 0; i < kNumTransfers; ++i) {
        if (g.transfers[i]) {
            libusb_cancel_transfer(g.transfers[i]);
        }
    }
    if (g.ctx) {
        timeval tv{0, 50000};
        libusb_handle_events_timeout_completed(g.ctx, &tv, nullptr);
    }
    for (int i = 0; i < kNumTransfers; ++i) {
        if (g.transfers[i]) {
            libusb_free_transfer(g.transfers[i]);
            g.transfers[i] = nullptr;
        }
        g.transferBufs[i].clear();
    }
    if (g.handle) {
        // Return streaming iface to alt 0 (zero bandwidth) before release
        libusb_set_interface_alt_setting(g.handle, g.iface, 0);
        libusb_release_interface(g.handle, g.iface);
        libusb_close(g.handle);
        g.handle = nullptr;
    }
    if (g.ctx) {
        libusb_exit(g.ctx);
        g.ctx = nullptr;
    }
}

} // namespace

extern "C" JNIEXPORT jint JNICALL
Java_com_amakann_ecmax10audio_capture_Uac2Native_nativeStart(
    JNIEnv *,
    jclass,
    jint fd,
    jint iface,
    jint alt,
    jint endpoint,
    jint maxPacket,
    jint channels,
    jint sampleRate,
    jint bytesPerSample,
    jint sampleFormat) {
    return startCapture(fd, iface, alt, endpoint, maxPacket, channels, sampleRate,
                        bytesPerSample, sampleFormat);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_amakann_ecmax10audio_capture_Uac2Native_nativeRead(
    JNIEnv *env,
    jclass,
    jfloatArray out,
    jint maxFrames) {
    const jsize len = env->GetArrayLength(out);
    if (g.channels <= 0) return 0;
    if (maxFrames * g.channels > len) {
        maxFrames = len / g.channels;
    }
    if (maxFrames <= 0) return 0;
    std::vector<float> tmp(static_cast<size_t>(maxFrames) * g.channels);
    const int frames = popFrames(tmp.data(), maxFrames);
    if (frames > 0) {
        env->SetFloatArrayRegion(out, 0, frames * g.channels, tmp.data());
    }
    return frames;
}

extern "C" JNIEXPORT void JNICALL
Java_com_amakann_ecmax10audio_capture_Uac2Native_nativeStop(
    JNIEnv *,
    jclass) {
    stopCaptureInternal();
}
