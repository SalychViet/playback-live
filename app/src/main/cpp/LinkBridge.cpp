// Мост к Ableton Link: темп, фаза такта, старт/стоп с другими Link-приложениями в сети.
#include <jni.h>
#include <ableton/Link.hpp>
#include <atomic>
#include <chrono>
#include <memory>

namespace {
std::unique_ptr<ableton::Link> gLink;
std::atomic<int> gPeers{0};
std::atomic<double> gTempo{120.0};

ableton::Link& link() {
    if (!gLink) {
        gLink = std::make_unique<ableton::Link>(120.0);
        gLink->setNumPeersCallback([](std::size_t n) { gPeers.store((int)n); });
        gLink->setTempoCallback([](double bpm) { gTempo.store(bpm); });
    }
    return *gLink;
}

std::chrono::microseconds nowPlus(jlong us) { return link().clock().micros() + std::chrono::microseconds(us); }
}  // namespace

#define JNI(name) Java_com_salych_playback_audio_LinkBridge_##name

extern "C" {

JNIEXPORT void JNICALL JNI(nativeSetEnabled)(JNIEnv*, jobject, jboolean on) {
    link().enable(on);
    if (!on) gPeers.store(0);
}

JNIEXPORT void JNICALL JNI(nativeSetStartStopSync)(JNIEnv*, jobject, jboolean on) {
    link().enableStartStopSync(on);
}

JNIEXPORT jint JNICALL JNI(nativePeers)(JNIEnv*, jobject) { return gPeers.load(); }

JNIEXPORT jdouble JNICALL JNI(nativeTempo)(JNIEnv*, jobject) {
    return link().captureAppSessionState().tempo();
}

// UI-поток.
JNIEXPORT void JNICALL JNI(nativeSetTempo)(JNIEnv*, jobject, jdouble bpm) {
    auto st = link().captureAppSessionState();
    st.setTempo(bpm, link().clock().micros());
    link().commitAppSessionState(st);
}

JNIEXPORT void JNICALL JNI(nativeSetPlaying)(JNIEnv*, jobject, jboolean playing) {
    auto st = link().captureAppSessionState();
    st.setIsPlaying(playing, link().clock().micros());
    link().commitAppSessionState(st);
}

// Аудиопоток: доля (beat) на момент now + latencyUs, такт = quantum долей.
JNIEXPORT jdouble JNICALL JNI(nativeBeatAt)(JNIEnv*, jobject, jlong latencyUs, jdouble quantum) {
    const auto st = link().captureAudioSessionState();
    return st.beatAtTime(nowPlus(latencyUs), quantum);
}

JNIEXPORT jdouble JNICALL JNI(nativeAudioTempo)(JNIEnv*, jobject) {
    return link().captureAudioSessionState().tempo();
}

JNIEXPORT jboolean JNICALL JNI(nativeIsPlaying)(JNIEnv*, jobject) {
    return link().captureAudioSessionState().isPlaying();
}
}
