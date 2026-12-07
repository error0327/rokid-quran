#include <jni.h>
#include <whisper.h>
#include <algorithm>
#include <atomic>
#include <string>
#include <thread>
#include <vector>

struct Engine {
    whisper_context *model;
    std::atomic<bool> stopped{false};
};

extern "C" JNIEXPORT jlong JNICALL Java_dev_rokid_quran_Reciter_loadNative(JNIEnv *env, jclass, jstring path) {
    const char *name = env->GetStringUTFChars(path, nullptr);
    auto config = whisper_context_default_params();
    config.use_gpu = false;
    auto model = whisper_init_from_file_with_params(name, config);
    env->ReleaseStringUTFChars(path, name);
    return model ? reinterpret_cast<jlong>(new Engine{model}) : 0;
}

extern "C" JNIEXPORT jstring JNICALL Java_dev_rokid_quran_Reciter_decode(JNIEnv *env, jclass, jlong handle, jshortArray pcm) {
    auto *engine = reinterpret_cast<Engine *>(handle);
    const int size = env->GetArrayLength(pcm);
    std::vector<jshort> raw(size);
    env->GetShortArrayRegion(pcm, 0, size, raw.data());
    std::vector<float> input(size);
    std::transform(raw.begin(), raw.end(), input.begin(), [](short n){ return n / 32768.0f; });
    auto p = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    p.language = "ar";
    p.translate = false;
    p.no_context = true;
    p.no_timestamps = true;
    p.single_segment = true;
    p.print_progress = p.print_realtime = p.print_timestamps = false;
    p.n_threads = std::min(4u, std::max(1u, std::thread::hardware_concurrency()));
    p.temperature_inc = 0;
    p.greedy.best_of = 1;
    // Vocalized Arabic can use several tokens per word. Allow a fast reciter
    // to finish the window while still bounding repetitive output on unclear audio.
    p.max_tokens = std::min(88, 12 + size * 12 / WHISPER_SAMPLE_RATE);
    p.audio_ctx = std::min(1500, size / 320 + 64);
    p.abort_callback = [](void *user) { return static_cast<Engine *>(user)->stopped.load(); };
    p.abort_callback_user_data = engine;
    std::string result;
    if (!engine->stopped) {
        if (whisper_full(engine->model, p, input.data(), size) != 0) {
            if (!engine->stopped) {
                env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), "Recitation recognition failed");
                return nullptr;
            }
            return env->NewStringUTF("");
        }
        for (int i = 0; i < whisper_full_n_segments(engine->model); ++i) {
            if (whisper_full_get_segment_no_speech_prob(engine->model, i) < 0.7f)
                result += whisper_full_get_segment_text(engine->model, i);
        }
    }
    return env->NewStringUTF(result.c_str());
}
extern "C" JNIEXPORT void JNICALL Java_dev_rokid_quran_Reciter_cancel(JNIEnv *, jclass, jlong h) {
    reinterpret_cast<Engine *>(h)->stopped = true;
}
extern "C" JNIEXPORT void JNICALL Java_dev_rokid_quran_Reciter_resetCancellation(JNIEnv *, jclass, jlong h) {
    reinterpret_cast<Engine *>(h)->stopped = false;
}
extern "C" JNIEXPORT void JNICALL Java_dev_rokid_quran_Reciter_free(JNIEnv *, jclass, jlong h) {
    auto *e = reinterpret_cast<Engine *>(h);
    whisper_free(e->model);
    delete e;
}
