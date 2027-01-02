#include "tinyasr.h"
#include "tinylid.h"

#include <jni.h>
#include <zlib.h>
#include <algorithm>
#include <cstdint>
#include <cstring>
#include <memory>
#include <new>
#include <string>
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

using AsrPtr = std::unique_ptr<tinyasr_models, decltype(&tinyasr_free)>;
using LidPtr = std::unique_ptr<TinylidModel, decltype(&tinylid_free)>;
using FilePtr = std::unique_ptr<tinyasr_file, decltype(&tinyasr_file_free)>;

struct Models {
    AsrPtr asr{nullptr, tinyasr_free};
    LidPtr lid{nullptr, tinylid_free};
};

struct Reader {
    FilePtr file{nullptr, tinyasr_file_free};
    std::vector<float> pcm;
    size_t pushed = 0;
    bool finished = false;
};

} // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_org_scrib_transcriber_TinyAsrNative_load(JNIEnv *env, jobject, jstring weightsPath,
                                             jint weightsBytes, jstring vadPath, jint vadBytes, jbyteArray lid, jint threads) {
    if (weightsBytes <= 0 || weightsBytes > 64 * 1024 * 1024 || vadBytes <= 0 || vadBytes > 4 * 1024 * 1024 || (lid && env->GetArrayLength(lid) != 4'443'098)) {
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
        auto model = std::make_unique<Models>();
        model->asr.reset(tinyasr_load(weightsData.data(), weightsData.size(), vadData.data(), vadData.size(), reason, sizeof(reason)));
        if (!model->asr) {
            fail(env, reason[0] ? reason : "Could not load tinyasr model");
            return 0;
        }
        if (lid) {
            std::vector<uint8_t> lidData(static_cast<size_t>(env->GetArrayLength(lid)));
            env->GetByteArrayRegion(lid, 0, static_cast<jsize>(lidData.size()), reinterpret_cast<jbyte *>(lidData.data()));
            if (env->ExceptionCheck()) return 0;
            model->lid.reset(tinylid_load(lidData.data(), lidData.size()));
            if (!model->lid || tinylid_set_vad(model->lid.get(), vadData.data(), vadData.size()) != 0) {
                fail(env, "Could not load TinyLID model");
                return 0;
            }
        }
        tinyasr_set_threads(model->asr.get(), static_cast<uint32_t>(std::clamp(threads, 1, 4)));
        if (model->lid) tinylid_set_threads(model->lid.get(), static_cast<uint32_t>(std::clamp(threads, 1, 2)));
        return to_handle(model.release());
    } catch (const std::bad_alloc&) {
        fail(env, "Not enough memory to load tinyasr model");
        return 0;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_org_scrib_transcriber_TinyAsrNative_free(JNIEnv *, jobject, jlong model) {
    delete from_handle<Models>(model);
}

extern "C" JNIEXPORT jlong JNICALL
Java_org_scrib_transcriber_TinyAsrNative_open(JNIEnv *env, jobject, jlong model,
                                             jobject buffer, jint samples, jstring language, jstring candidates) {
    auto *pcm = static_cast<const float *>(env->GetDirectBufferAddress(buffer));
    if (pcm == nullptr || samples <= 0 || samples > 91 * 16000 ||
        env->GetDirectBufferCapacity(buffer) < static_cast<jlong>(samples) * sizeof(float)) {
        fail(env, "Invalid tinyasr audio buffer");
        return 0;
    }
    Utf lang(env, language), choices(env, candidates);
    if (env->ExceptionCheck()) return 0;
    auto *models = from_handle<Models>(model);
    if (!models || !choices.str || !*choices.str) {
        fail(env, "Invalid TinyASR language candidates");
        return 0;
    }
    try {
        auto reader = std::make_unique<Reader>();
        char detected[32]{};
        const char *selected = lang.str;
        if (!selected) {
            if (!models->lid) { fail(env, "Choose a TinyASR language"); return 0; }
            const auto result = tinylid_detect(models->lid.get(), pcm, samples, choices.str, detected, sizeof(detected), nullptr);
            if (result == 0) return to_handle(reader.release());
            if (result != 1) {
                fail(env, "TinyLID language detection failed");
                return 0;
            }
            selected = detected;
        }
        char reason[256]{};
        reader->file.reset(tinyasr_file_new(models->asr.get(), selected, 0, reason, sizeof(reason)));
        if (!reader->file) {
            fail(env, reason[0] ? reason : "Could not start tinyasr recognition");
            return 0;
        }
        reader->pcm.assign(pcm, pcm + samples);
        return to_handle(reader.release());
    } catch (const std::bad_alloc&) {
        fail(env, "Not enough memory to start tinyasr recognition");
        return 0;
    }
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_org_scrib_transcriber_TinyAsrNative_next(JNIEnv *env, jobject, jlong file) {
    auto *reader = from_handle<Reader>(file);
    if (!reader || !reader->file) return nullptr;
    const char *json = nullptr;
    for (;;) {
        json = tinyasr_file_next(reader->file.get());
        if (json) break;
        if (reader->finished) return nullptr;
        if (reader->pushed < reader->pcm.size()) {
            const auto count = std::min(size_t(16000), reader->pcm.size() - reader->pushed);
            tinyasr_file_push(reader->file.get(), reader->pcm.data() + reader->pushed, count);
            reader->pushed += count;
        } else {
            tinyasr_file_finish(reader->file.get());
            reader->finished = true;
        }
    }
    const auto n = static_cast<jsize>(std::strlen(json));
    jbyteArray out = env->NewByteArray(n);
    if (out) env->SetByteArrayRegion(out, 0, n, reinterpret_cast<const jbyte *>(json));
    return out;
}

extern "C" JNIEXPORT jfloat JNICALL
Java_org_scrib_transcriber_TinyAsrNative_progress(JNIEnv *, jobject, jlong file) {
    auto *reader = from_handle<Reader>(file);
    if (!reader || !reader->file || reader->pcm.empty()) return 1.0f;
    return std::clamp(tinyasr_file_position(reader->file.get()) * 16000.0f / reader->pcm.size(), 0.0f, 1.0f);
}

extern "C" JNIEXPORT jstring JNICALL
Java_org_scrib_transcriber_TinyAsrNative_language(JNIEnv *env, jobject, jlong file) {
    auto *reader = from_handle<Reader>(file);
    const char *language = reader && reader->file ? tinyasr_file_lang(reader->file.get()) : nullptr;
    return language ? env->NewStringUTF(language) : nullptr;
}

extern "C" JNIEXPORT void JNICALL
Java_org_scrib_transcriber_TinyAsrNative_close(JNIEnv *, jobject, jlong file) {
    delete from_handle<Reader>(file);
}
