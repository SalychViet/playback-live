// Варпинг: смена темпа без смены тона и смена тона без смены темпа.
// Файл клипа (16-bit PCM, interleaved) пересчитывается заранее в новый файл —
// во время игры нагрузки нет. Библиотека Signalsmith Stretch (MIT).
#include <jni.h>
#include <android/log.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <fcntl.h>
#include <unistd.h>
#include <cmath>
#include <cstdio>
#include <cstdint>
#include <vector>

#include "signalsmith-stretch.h"

#define LOG_TAG "PlaybackWarp"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

struct Out {
    FILE* f;
    int channels;
    long long skip;      // сколько первых кадров выбросить (задержка алгоритма)
    long long written = 0;
    long long limit;     // сколько кадров нужно всего
    std::vector<int16_t> tmp;

    void put(std::vector<std::vector<float>>& buf, int n) {
        int from = 0;
        if (skip > 0) {
            int s = (int)std::min<long long>(skip, n);
            skip -= s;
            from = s;
        }
        int count = n - from;
        if (written + count > limit) count = (int)(limit - written);
        if (count <= 0) return;
        tmp.resize((size_t)count * channels);
        for (int i = 0; i < count; i++)
            for (int c = 0; c < channels; c++) {
                float v = buf[c][from + i] * 32767.f;
                if (v > 32767.f) v = 32767.f;
                if (v < -32768.f) v = -32768.f;
                tmp[(size_t)i * channels + c] = (int16_t)lrintf(v);
            }
        fwrite(tmp.data(), sizeof(int16_t), tmp.size(), f);
        written += count;
    }
};

}  // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_salych_playback_audio_Warp_nativeRender(JNIEnv* env, jobject, jstring jin, jstring jout, jint channels, jint rate,
                                                 jdouble timeRatio, jdouble semitones, jobject progress) {
    const char* inPath = env->GetStringUTFChars(jin, nullptr);
    const char* outPath = env->GetStringUTFChars(jout, nullptr);
    long long result = -1;
    int fd = open(inPath, O_RDONLY);
    struct stat fst {};
    const int16_t* src = nullptr;
    size_t bytes = 0;
    FILE* f = nullptr;
    jclass pc = progress ? env->GetObjectClass(progress) : nullptr;
    jmethodID onProgress = pc ? env->GetMethodID(pc, "onProgress", "(F)Z") : nullptr;
    do {
        if (fd < 0 || fstat(fd, &fst) != 0 || fst.st_size <= 0) { LOGE("open %s", inPath); break; }
        bytes = (size_t)fst.st_size;
        void* m = mmap(nullptr, bytes, PROT_READ, MAP_PRIVATE, fd, 0);
        if (m == MAP_FAILED) { LOGE("mmap"); break; }
        src = (const int16_t*)m;
        f = fopen(outPath, "wb");
        if (!f) { LOGE("fopen %s", outPath); break; }

        const int ch = channels < 1 ? 1 : channels;
        const long long N = (long long)(bytes / 2 / ch);
        signalsmith::stretch::SignalsmithStretch<float> st;
        st.presetDefault(ch, (float)rate);
        st.setTransposeSemitones((float)semitones);

        const int B = 1024;
        const int maxOut = (int)std::ceil(B * timeRatio) + 8;
        std::vector<std::vector<float>> in(ch, std::vector<float>(std::max(B, st.inputLatency()) + 1));
        std::vector<std::vector<float>> out(ch, std::vector<float>(std::max(maxOut, st.outputLatency() + 8)));
        auto load = [&](long long from, int n) {
            for (int i = 0; i < n; i++) {
                long long p = from + i;
                for (int c = 0; c < ch; c++)
                    in[c][i] = p < N ? src[p * ch + c] * (1.f / 32768.f) : 0.f;
            }
        };

        Out o{f, ch, st.outputLatency(), 0, (long long)std::llround(N * timeRatio), {}};
        // Начало: отдаём первые inputLatency кадров через seek, чтобы время обработки совпало с началом файла.
        int inLat = st.inputLatency();
        load(0, inLat);
        st.seek(in, inLat, 1.0 / timeRatio);
        long long pos = inLat;
        long long consumed = 0;   // входных кадров после seek
        long long produced = 0;   // выходных кадров
        bool cancelled = false;
        int blocks = 0;
        const long long total = N + inLat;   // плюс тишина в конце, чтобы дойти до конца файла
        while (pos < total) {
            int n = (int)std::min<long long>(B, total - pos);
            load(pos, n);
            pos += n;
            consumed += n;
            long long target = (long long)std::llround(consumed * timeRatio);
            int outN = (int)(target - produced);
            if (outN < 0) outN = 0;
            if ((int)out[0].size() < outN) for (auto& v : out) v.resize(outN);
            st.process(in, n, out, outN);
            produced += outN;
            o.put(out, outN);
            if (onProgress && (++blocks % 64) == 0) {
                if (!env->CallBooleanMethod(progress, onProgress, (jfloat)((double)pos / total))) { cancelled = true; break; }
            }
        }
        if (cancelled) break;
        int fl = st.outputLatency();
        if ((int)out[0].size() < fl) for (auto& v : out) v.resize(fl);
        st.flush(out, fl);
        o.put(out, fl);
        // Если не хватило до нужной длины — дописываем тишину.
        if (o.written < o.limit) {
            int rest = (int)(o.limit - o.written);
            for (auto& v : out) { v.assign(rest, 0.f); }
            long long sk = o.skip; o.skip = 0;
            o.put(out, rest);
            o.skip = sk;
        }
        result = o.written;
    } while (false);
    if (f) fclose(f);
    if (src) munmap((void*)src, bytes);
    if (fd >= 0) close(fd);
    env->ReleaseStringUTFChars(jin, inPath);
    env->ReleaseStringUTFChars(jout, outPath);
    return (jlong)result;
}
