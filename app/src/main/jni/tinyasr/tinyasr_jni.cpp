#include "tinyasr.h"

#include <jni.h>
#include <zlib.h>
#include <algorithm>
#include <cstdint>
#include <cstring>
#include <memory>
#include <new>
#include <vector>

namespace {

void fail(JNIEnv *env, const char *message) {
    jclass type = env->FindClass("java/io/IOException");
    if (type != nullptr) env->ThrowNew(type, message);
}

template <typename T>
T *from_handle(jlong handle) {
    return reinterpret_cast<T *>(static_cast<intptr_t>(handle));
}

template <typename T>
jlong to_handle(T *ptr) {
    return static_cast<jlong>(reinterpret_cast<intptr_t>(ptr));
}

struct Utf {
    JNIEnv *env;
    jstring s;
    const char *str;
    Utf(JNIEnv *env, jstring s) : env(env), s(s), str(s ? env->GetStringUTFChars(s, nullptr) : nullptr) {}
    ~Utf() { if (str) env->ReleaseStringUTFChars(s, str); }
};

bool read_exact_gzip(const char *path, std::vector<uint8_t>& buffer) {
    std::unique_ptr<gzFile_s, decltype(&gzclose)> in(gzopen(path, "rb"), gzclose);
    if (!in || gzdirect(in.get())) return false;
    size_t offset = 0;
    while (offset < buffer.size()) {
        const auto remaining = std::min(buffer.size() - offset, size_t(64 * 1024));
        const int n = gzread(in.get(), buffer.data() + offset, static_cast<unsigned>(remaining));
        if (n <= 0) return false;
        offset += static_cast<size_t>(n);
    }
    unsigned char extra;
    return gzread(in.get(), &extra, 1) == 0 && gzclose(in.release()) == Z_OK;
}

} // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_org_scrib_transcriber_TinyAsrNative_load(JNIEnv *env, jobject, jstring weightsPath,
                                             jint weightsBytes, jstring vadPath, jint vadBytes, jint threads) {
    if (weightsBytes <= 0 || weightsBytes > 64 * 1024 * 1024 || vadBytes <= 0 || vadBytes > 4 * 1024 * 1024) {
        fail(env, "Invalid tinyasr model size");
        return 0;
    }
    Utf weights(env, weightsPath), vad(env, vadPath);
    if (weights.str == nullptr || vad.str == nullptr) return 0;
    try {
        std::vector<uint8_t> weightsData(static_cast<size_t>(weightsBytes));
        std::vector<uint8_t> vadData(static_cast<size_t>(vadBytes));
        if (!read_exact_gzip(weights.str, weightsData) || !read_exact_gzip(vad.str, vadData)) {
            fail(env, "Invalid tinyasr model archive");
            return 0;
        }
        char reason[256]{};
        auto *model = tinyasr_load(weightsData.data(), weightsData.size(), vadData.data(), vadData.size(), reason, sizeof(reason));
        if (model == nullptr) {
            fail(env, reason[0] ? reason : "Could not load tinyasr model");
            return 0;
        }
        tinyasr_set_threads(model, static_cast<uint32_t>(std::clamp(threads, 1, 4)));
        return to_handle(model);
    } catch (const std::bad_alloc&) {
        fail(env, "Not enough memory to load tinyasr model");
        return 0;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_org_scrib_transcriber_TinyAsrNative_free(JNIEnv *, jobject, jlong model) {
    tinyasr_free(from_handle<tinyasr_models>(model));
}

extern "C" JNIEXPORT jlong JNICALL
Java_org_scrib_transcriber_TinyAsrNative_open(JNIEnv *env, jobject, jlong model,
                                             jobject buffer, jint samples, jstring language) {
    auto *pcm = static_cast<const float *>(env->GetDirectBufferAddress(buffer));
    if (pcm == nullptr || samples <= 0 ||
        env->GetDirectBufferCapacity(buffer) < static_cast<jlong>(samples) * sizeof(float)) {
        fail(env, "Invalid tinyasr audio buffer");
        return 0;
    }
    Utf lang(env, language);
    if (env->ExceptionCheck()) return 0;
    return to_handle(tinyasr_file_new(from_handle<tinyasr_models>(model), pcm, samples, lang.str, 0));
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_org_scrib_transcriber_TinyAsrNative_next(JNIEnv *env, jobject, jlong file) {
    const char *json = tinyasr_file_next(from_handle<tinyasr_file>(file));
    if (json == nullptr) return nullptr;
    const auto n = static_cast<jsize>(std::strlen(json));
    jbyteArray out = env->NewByteArray(n);
    if (out) env->SetByteArrayRegion(out, 0, n, reinterpret_cast<const jbyte *>(json));
    return out;
}

extern "C" JNIEXPORT jfloat JNICALL
Java_org_scrib_transcriber_TinyAsrNative_progress(JNIEnv *, jobject, jlong file) {
    return tinyasr_file_progress(from_handle<tinyasr_file>(file));
}

extern "C" JNIEXPORT jstring JNICALL
Java_org_scrib_transcriber_TinyAsrNative_language(JNIEnv *env, jobject, jlong file) {
    const char *language = tinyasr_file_lang(from_handle<tinyasr_file>(file));
    return language ? env->NewStringUTF(language) : nullptr;
}

extern "C" JNIEXPORT void JNICALL
Java_org_scrib_transcriber_TinyAsrNative_close(JNIEnv *, jobject, jlong file) {
    tinyasr_file_free(from_handle<tinyasr_file>(file));
}
