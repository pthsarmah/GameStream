#include <jni.h>
#include <mutex>
#include <android/log.h>
#include <android/native_window_jni.h>

#include "stream_pipeline.h"

#define LOG_TAG "GameStreamJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

static std::mutex g_mutex;
static StreamPipeline* g_pipeline = nullptr;
static ANativeWindow* g_window = nullptr;

extern "C" JNIEXPORT void JNICALL
Java_com_example_gamestream_MainActivity_nativeStart(
        JNIEnv* env,
        jobject /* this */,
        jobject surface) {

    std::lock_guard<std::mutex> lock(g_mutex);

    if (!surface) {
        LOGE("nativeStart called with null surface");
        return;
    }

    // Tear down any existing pipeline first
    if (g_pipeline) {
        LOGI("Pipeline already running, stopping first");
        g_pipeline->stop();
        delete g_pipeline;
        g_pipeline = nullptr;
    }

    if (g_window) {
        ANativeWindow_release(g_window);
        g_window = nullptr;
    }

    g_window = ANativeWindow_fromSurface(env, surface);
    if (!g_window) {
        LOGE("Failed to get ANativeWindow from surface");
        return;
    }

    g_pipeline = new (std::nothrow) StreamPipeline();
    if (!g_pipeline) {
        LOGE("Failed to allocate StreamPipeline");
        ANativeWindow_release(g_window);
        g_window = nullptr;
        return;
    }

    if (!g_pipeline->start(g_window)) {
        LOGE("Failed to start pipeline");
        delete g_pipeline;
        g_pipeline = nullptr;
        ANativeWindow_release(g_window);
        g_window = nullptr;
        return;
    }

    LOGI("nativeStart complete");
}

extern "C" JNIEXPORT void JNICALL
Java_com_example_gamestream_MainActivity_nativeStop(
        JNIEnv* /* env */,
        jobject /* this */) {

    std::lock_guard<std::mutex> lock(g_mutex);

    if (g_pipeline) {
        g_pipeline->stop();
        delete g_pipeline;
        g_pipeline = nullptr;
    }

    if (g_window) {
        ANativeWindow_release(g_window);
        g_window = nullptr;
    }

    LOGI("nativeStop complete");
}
