// 7.1.0 — JNI surface of libkydewarp (UVDoc engine, see uvdoc.h). Built for every ABI: no CPU-feature gate needed.
#include <jni.h>

#include <algorithm>
#include <new>
#include <string>
#include <thread>

#include "uvdoc.h"

namespace {
void setError(JNIEnv *env, jobjectArray errorOut, const std::string &message) {
    if (errorOut == nullptr || env->GetArrayLength(errorOut) < 1) return;
    jstring s = env->NewStringUTF(message.c_str());
    env->SetObjectArrayElement(errorOut, 0, s);
    env->DeleteLocalRef(s);
}
}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL Java_com_khodroyar_app_scanner_dewarp_UvDocNative_nativeLoad(
        JNIEnv *env, jclass, jstring path, jobjectArray errorOut) {
    const char *p = env->GetStringUTFChars(path, nullptr);
    std::string file(p ? p : "");
    if (p) env->ReleaseStringUTFChars(path, p);
    auto *net = new (std::nothrow) kyuv::Net();
    if (!net) { setError(env, errorOut, "out of memory"); return 0; }
    std::string err;
    bool ok = false;
    try { ok = kyuv::load(file, *net, err); } catch (const std::bad_alloc &) { err = "out of memory"; }
    if (!ok) { delete net; setError(env, errorOut, err); return 0; }
    return reinterpret_cast<jlong>(net);
}

JNIEXPORT jfloatArray JNICALL Java_com_khodroyar_app_scanner_dewarp_UvDocNative_nativeRun(
        JNIEnv *env, jclass, jlong handle, jfloatArray rgb, jint threads) {
    auto *net = reinterpret_cast<kyuv::Net *>(handle);
    if (!net || rgb == nullptr || env->GetArrayLength(rgb) != 3 * kyuv::kInW * kyuv::kInH) return nullptr;
    std::vector<float> in(3 * kyuv::kInW * kyuv::kInH);
    env->GetFloatArrayRegion(rgb, 0, static_cast<jsize>(in.size()), in.data());
    std::vector<float> grid(2 * kyuv::kGridW * kyuv::kGridH);
    int n = threads > 0 ? threads : static_cast<int>(std::max(1u, std::thread::hardware_concurrency()));
    bool ok = false;
    try { ok = kyuv::run(*net, in.data(), grid.data(), std::min(n, 8)); } catch (const std::bad_alloc &) { ok = false; }
    if (!ok) return nullptr;
    jfloatArray out = env->NewFloatArray(static_cast<jsize>(grid.size()));
    if (out) env->SetFloatArrayRegion(out, 0, static_cast<jsize>(grid.size()), grid.data());
    return out;
}

JNIEXPORT void JNICALL Java_com_khodroyar_app_scanner_dewarp_UvDocNative_nativeFree(JNIEnv *, jclass, jlong handle) {
    delete reinterpret_cast<kyuv::Net *>(handle);
}

}  // extern "C"
