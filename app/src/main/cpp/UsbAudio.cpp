// Прямой вывод в USB Audio Class карту через usbfs (минуя звуковую систему Android).
// Kotlin открывает устройство (UsbDeviceConnection), выбирает режим интерфейса и частоту,
// а здесь мы шлём изохронные пакеты на OUT-эндпоинт и берём звук из кольцевого буфера.
#include <jni.h>
#include <android/log.h>
#include <linux/usbdevice_fs.h>
#include <sys/ioctl.h>
#include <pthread.h>
#include <poll.h>
#include <sched.h>
#include <unistd.h>
#include <errno.h>
#include <atomic>
#include <cmath>
#include <cstdlib>
#include <cstring>
#include <thread>
#include <vector>

#define LOG_TAG "PlaybackUsb"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

constexpr int kUrbs = 8;            // URB в очереди
constexpr int kPacketsPerUrb = 4;   // пакетов (мс на full-speed) в одном URB

struct Stream {
    int fd = -1;
    int endpoint = 0;
    int channels = 2;
    int subslot = 3;       // байт на отсчёт в USB (2, 3 или 4)
    int rate = 48000;
    int maxPacket = 0;
    int intervalUs = 1000; // период одного пакета (1 мс full-speed, 125 мкс*2^(n-1) high-speed)

    // кольцевой буфер float, interleaved
    std::vector<float> ring;
    size_t ringFrames = 0;
    std::atomic<size_t> wpos{0};
    std::atomic<size_t> rpos{0};

    std::atomic<bool> running{false};
    std::atomic<bool> failed{false};
    std::thread thread;
    std::atomic<int> underruns{0};
    std::atomic<int> errors{0};
    std::atomic<int64_t> framesOut{0};

    double frac = 0.0;     // накопитель дробных кадров для 44.1 кГц
    std::vector<usbdevfs_urb*> urbs;
};

Stream* gS = nullptr;

size_t available(const Stream& s) { return s.wpos.load(std::memory_order_acquire) - s.rpos.load(std::memory_order_relaxed); }

int framesForNextPacket(Stream& s) {
    double per = s.rate * (s.intervalUs / 1e6);
    s.frac += per;
    int n = (int)s.frac;
    s.frac -= n;
    int maxFrames = s.maxPacket / (s.channels * s.subslot);
    return n > maxFrames ? maxFrames : n;
}

void put(uint8_t* p, float v, int subslot) {
    if (v > 1.f) v = 1.f;
    if (v < -1.f) v = -1.f;
    int32_t x = (int32_t)lrintf(v * 8388607.f);  // 24 бит
    switch (subslot) {
        case 2: { int16_t y = (int16_t)(x >> 8); memcpy(p, &y, 2); break; }
        case 3: p[0] = x & 0xff; p[1] = (x >> 8) & 0xff; p[2] = (x >> 16) & 0xff; break;
        default: { int32_t y = x << 8; memcpy(p, &y, 4); break; }
    }
}

/** Заполнить URB звуком из кольца (тишина при нехватке). */
void fill(Stream& s, usbdevfs_urb* u) {
    auto* buf = (uint8_t*)u->buffer;
    const int fb = s.channels * s.subslot;
    int off = 0;
    for (int i = 0; i < kPacketsPerUrb; i++) {
        int n = framesForNextPacket(s);
        u->iso_frame_desc[i].length = n * fb;
        u->iso_frame_desc[i].actual_length = 0;
        u->iso_frame_desc[i].status = 0;
        size_t av = available(s);
        size_t r = s.rpos.load(std::memory_order_relaxed);
        for (int f = 0; f < n; f++) {
            uint8_t* p = buf + off + f * fb;
            if ((size_t)f < av) {
                const float* src = &s.ring[((r + f) % s.ringFrames) * s.channels];
                for (int c = 0; c < s.channels; c++) put(p + c * s.subslot, src[c], s.subslot);
            } else {
                memset(p, 0, fb);
            }
        }
        size_t used = (size_t)n < av ? (size_t)n : av;
        if (used < (size_t)n) s.underruns++;
        s.rpos.store(r + used, std::memory_order_release);
        s.framesOut += n;
        off += n * fb;
    }
    u->buffer_length = off;
    u->number_of_packets = kPacketsPerUrb;
}

usbdevfs_urb* allocUrb(Stream& s) {
    size_t sz = sizeof(usbdevfs_urb) + kPacketsPerUrb * sizeof(usbdevfs_iso_packet_desc);
    auto* u = (usbdevfs_urb*)calloc(1, sz);
    u->type = USBDEVFS_URB_TYPE_ISO;
    u->endpoint = s.endpoint;
    u->flags = USBDEVFS_URB_ISO_ASAP;
    u->buffer = calloc(1, s.maxPacket * kPacketsPerUrb);
    u->number_of_packets = kPacketsPerUrb;
    return u;
}

void run(Stream* s) {
    sched_param sp{};
    sp.sched_priority = 2;
    pthread_setschedparam(pthread_self(), SCHED_FIFO, &sp);  // может не разрешиться — не страшно
    int inflight = 0;
    for (int i = 0; i < kUrbs; i++) {
        auto* u = allocUrb(*s);
        s->urbs.push_back(u);
        fill(*s, u);
        if (ioctl(s->fd, USBDEVFS_SUBMITURB, u) < 0) { LOGE("submit %d", errno); s->errors++; }
        else inflight++;
    }
    // Ни одного пакета в очереди — карта не принимает звук: выходим, а не ждём вечно.
    if (inflight == 0) s->failed = true;
    int idle = 0;
    while (s->running.load() && inflight > 0) {
        // Ждём завершения пакета не дольше 100 мс, чтобы остановка никогда не зависала.
        pollfd pf{s->fd, POLLOUT | POLLWRNORM, 0};
        int pr = poll(&pf, 1, 100);
        if (pr < 0 && errno != EINTR) { LOGE("poll %d", errno); s->failed = true; break; }
        if (pf.revents & (POLLERR | POLLHUP)) { LOGE("poll hup"); s->failed = true; break; }
        usbdevfs_urb* done = nullptr;
        if (ioctl(s->fd, USBDEVFS_REAPURBNDELAY, &done) < 0) {
            if (errno == EAGAIN || errno == EINTR) {
                if (++idle > 20) { LOGE("нет ответа карты 2 с"); s->failed = true; break; }
                continue;
            }
            LOGE("reap %d", errno);
            s->errors++;
            s->failed = true;
            break;
        }
        idle = 0;
        inflight--;
        if (!s->running.load()) break;
        fill(*s, done);
        if (ioctl(s->fd, USBDEVFS_SUBMITURB, done) < 0) {
            LOGE("resubmit %d", errno);
            s->errors++;
        } else inflight++;
    }
    if (inflight == 0 && s->running.load()) s->failed = true;
    s->running = false;   // в т.ч. при отключении карты: запись в буфер перестанет ждать
    if (s->failed.load()) LOGE("поток USB остановлен из-за ошибки карты");
    for (auto* u : s->urbs) ioctl(s->fd, USBDEVFS_DISCARDURB, u);
    // забрать отменённые
    for (int k = 0; k < 20 && inflight > 0; k++) {
        usbdevfs_urb* d = nullptr;
        if (ioctl(s->fd, USBDEVFS_REAPURBNDELAY, &d) == 0) { inflight--; continue; }
        if (errno != EAGAIN) break;
        usleep(5000);
    }
    for (auto* u : s->urbs) { free(u->buffer); free(u); }
    s->urbs.clear();
}

}  // namespace

#define JNI(name) Java_com_salych_playback_audio_UsbAudio_##name

extern "C" {

JNIEXPORT jboolean JNICALL JNI(nativeStart)(JNIEnv*, jobject, jint fd, jint endpoint, jint channels, jint subslot,
                                            jint rate, jint maxPacket, jint intervalUs, jint ringFrames) {
    if (gS) return JNI_FALSE;
    auto* s = new Stream();
    s->fd = fd; s->endpoint = endpoint; s->channels = channels; s->subslot = subslot;
    s->rate = rate; s->maxPacket = maxPacket; s->intervalUs = intervalUs;
    s->ringFrames = (size_t)ringFrames;
    s->ring.assign((size_t)ringFrames * channels, 0.f);
    s->running = true;
    gS = s;
    s->thread = std::thread(run, s);
    LOGI("start ep=0x%x ch=%d subslot=%d rate=%d maxPacket=%d interval=%dus", endpoint, channels, subslot, rate, maxPacket, intervalUs);
    return JNI_TRUE;
}

JNIEXPORT void JNICALL JNI(nativeStop)(JNIEnv*, jobject) {
    Stream* s = gS;
    if (!s) return;
    gS = nullptr;
    s->running = false;
    // REAPURB проснётся, когда завершится очередной URB (≤ несколько мс)
    if (s->thread.joinable()) s->thread.join();
    delete s;
}

/** Блокирующая запись frames кадров (interleaved float). Возвращает записанное число кадров или -1. */
JNIEXPORT jint JNICALL JNI(nativeWrite)(JNIEnv* env, jobject, jfloatArray data, jint frames) {
    Stream* s = gS;
    if (!s) return -1;
    jfloat* p = env->GetFloatArrayElements(data, nullptr);
    int done = 0;
    int waited = 0;
    while (done < frames && s->running.load()) {
        size_t free = s->ringFrames - available(*s);
        if (free == 0) {
            // Буфер не освобождается полсекунды — карта не забирает звук.
            if (++waited > 500) { s->failed = true; s->running = false; break; }
            usleep(1000);
            continue;
        }
        waited = 0;
        size_t n = (size_t)(frames - done) < free ? (size_t)(frames - done) : free;
        size_t w = s->wpos.load(std::memory_order_relaxed);
        for (size_t i = 0; i < n; i++)
            memcpy(&s->ring[((w + i) % s->ringFrames) * s->channels], p + (done + i) * s->channels, sizeof(float) * s->channels);
        s->wpos.store(w + n, std::memory_order_release);
        done += (int)n;
    }
    env->ReleaseFloatArrayElements(data, p, JNI_ABORT);
    return s->running.load() ? done : -1;
}

JNIEXPORT jintArray JNICALL JNI(nativeStats)(JNIEnv* env, jobject) {
    jintArray a = env->NewIntArray(4);
    Stream* s = gS;
    jint v[4] = {0, 0, 0, 0};
    if (s) {
        v[0] = s->underruns.load(); v[1] = s->errors.load();
        v[2] = (s->running.load() && !s->failed.load()) ? 1 : 0;
        v[3] = (jint)(s->framesOut.load() / 48);
    }
    env->SetIntArrayRegion(a, 0, 4, v);
    return a;
}
}
