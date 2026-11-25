#include <jni.h>
#include <algorithm>
#include <string>
#include <vector>
#include "whisper.h"

extern "C" JNIEXPORT jlong JNICALL
Java_dev_vocabcast_mobile_MediaTranscriber_open(JNIEnv *env, jclass, jstring path) {
    const char *file = env->GetStringUTFChars(path, nullptr);
    if (!file) return 0;
    auto config = whisper_context_default_params();
    config.use_gpu = false;
    auto *context = whisper_init_from_file_with_params(file, config);
    env->ReleaseStringUTFChars(path, file);
    return reinterpret_cast<jlong>(context);
}

extern "C" JNIEXPORT jstring JNICALL
Java_dev_vocabcast_mobile_MediaTranscriber_decode(JNIEnv *env, jclass, jlong handle,
        jfloatArray input, jint size, jint threads) {
    auto *context = reinterpret_cast<whisper_context *>(handle);
    if (!context || size <= 0 || size > env->GetArrayLength(input)) return nullptr;
    std::vector<float> samples(size);
    env->GetFloatArrayRegion(input, 0, size, samples.data());
    auto parameters = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    parameters.language = "en";
    parameters.n_threads = std::max(1, static_cast<int>(threads));
    parameters.no_context = true;
    parameters.print_progress = false;
    parameters.print_realtime = false;
    parameters.print_timestamps = false;
    parameters.print_special = false;
    if (whisper_full(context, parameters, samples.data(), size) != 0) return nullptr;
    std::string text;
    for (int i = 0; i < whisper_full_n_segments(context); ++i) {
        const auto *segment = whisper_full_get_segment_text(context, i);
        std::string line(segment ? segment : "");
        std::replace(line.begin(), line.end(), '\n', ' ');
        std::replace(line.begin(), line.end(), '\r', ' ');
        text += std::to_string(whisper_full_get_segment_t0(context, i) * 10) + "\t" + line + "\n";
    }
    auto bytes = env->NewByteArray(static_cast<jsize>(text.size()));
    env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(text.size()),
                           reinterpret_cast<const jbyte *>(text.data()));
    auto type = env->FindClass("java/lang/String");
    auto constructor = env->GetMethodID(type, "<init>", "([BLjava/lang/String;)V");
    auto unicode = env->NewStringUTF("UTF-8");
    return static_cast<jstring>(env->NewObject(type, constructor, bytes, unicode));
}

extern "C" JNIEXPORT void JNICALL
Java_dev_vocabcast_mobile_MediaTranscriber_close(JNIEnv *, jclass, jlong handle) {
    if (handle) whisper_free(reinterpret_cast<whisper_context *>(handle));
}
