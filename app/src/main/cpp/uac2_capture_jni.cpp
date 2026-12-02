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
constexpr int kRingFrames = 48000; // ~1s at 48k

struct CaptureState {
    libusb_context *ctx = nullptr;
    libusb_device_handle *handle = nullptr;
    std::atomic<bool> running{false};
    std::thread eventThread;

    int endpoint = 0;
    int maxPacket = 0;
    int channels = 4;
    int sampleRate = 48000;
    int bytesPerSample = 4; // 4=float32, 3=24le, 2=16le
    int iface = 0;

    std::mutex ringMu;
    std::vector<float> ring; // interleaved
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
            // drop oldest frame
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

void decodePacket(const uint8_t *data, int len) {
    if (len <= 0 || g.channels <= 0) return;
    const int bps = g.bytesPerSample;
    const int frameBytes = bps * g.channels;
    if (frameBytes <= 0 || len < frameBytes) return;
    const int frames = len / frameBytes;
    std::vector<float> tmp(frames * g.channels);

    for (int f = 0; f < frames; ++f) {
        const uint8_t *p = data + f * frameBytes;
        for (int c = 0; c < g.channels; ++c) {
            const uint8_t *s = p + c * bps;
            float v = 0.f;
            if (bps == 4) {
                uint32_t u;
                std::memcpy(&u, s, 4);
                std::memcpy(&v, &u, 4); // IEEE float LE
            } else if (bps == 3) {
                int32_t i = (s[2] << 16) | (s[1] << 8) | s[0];
                if (i & 0x800000) i |= ~0xFFFFFF;
                v = i / 8388608.f;
            } else { // 16
                int16_t i;
                std::memcpy(&i, s, 2);
                v = i / 32768.f;
            }
            tmp[f * g.channels + c] = v;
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
        timeval tv{0, 100000}; // 100ms
        libusb_handle_events_timeout_completed(g.ctx, &tv, nullptr);
    }
}

int startCapture(int fd, int iface, int alt, int endpoint, int maxPacket,
                 int channels, int sampleRate, int bytesPerSample) {
    stopCaptureInternal();

    g.iface = iface;
    g.endpoint = endpoint;
    g.maxPacket = maxPacket;
    g.channels = channels;
    g.sampleRate = sampleRate;
    g.bytesPerSample = bytesPerSample;
    g.ring.assign(static_cast<size_t>(kRingFrames) * channels, 0.f);
    g.ringWrite = g.ringRead = g.ringCount = 0;

    int rc = libusb_set_option(nullptr, LIBUSB_OPTION_NO_DEVICE_DISCOVERY);
    if (rc != LIBUSB_SUCCESS && rc != LIBUSB_ERROR_NOT_SUPPORTED) {
        LOGE("set_option NO_DEVICE_DISCOVERY: %s", libusb_strerror(static_cast<libusb_error>(rc)));
    }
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

    const int bufLen = kPacketsPerTransfer * maxPacket;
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
        libusb_set_iso_packet_lengths(g.transfers[i], maxPacket);
        rc = libusb_submit_transfer(g.transfers[i]);
        if (rc != 0) {
            LOGE("submit_transfer[%d]: %s", i, libusb_strerror(static_cast<libusb_error>(rc)));
            stopCaptureInternal();
            return rc;
        }
    }

    LOGI("UAC2 capture started iface=%d alt=%d ep=0x%02x mps=%d ch=%d bps=%d rate=%d",
         iface, alt, endpoint, maxPacket, channels, bytesPerSample, sampleRate);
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
    jint bytesPerSample) {
    return startCapture(fd, iface, alt, endpoint, maxPacket, channels, sampleRate, bytesPerSample);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_amakann_ecmax10audio_capture_Uac2Native_nativeRead(
    JNIEnv *env,
    jclass,
    jfloatArray out,
    jint maxFrames) {
    const jsize len = env->GetArrayLength(out);
    if (maxFrames * g.channels > len) {
        maxFrames = len / g.channels;
    }
    if (maxFrames <= 0) return 0;
    std::vector<float> tmp(maxFrames * g.channels);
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
