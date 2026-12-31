// 7.1.0 — JNI surface of libkydewarp (UVDoc engine, see uvdoc.h). No CPU-feature gate needed.
#include <jni.h>
#include <unistd.h>

#include <algorithm>
#include <new>
#include <vector>

#include "uvdoc.h"

namespace {
void setError(JNIEnv *env, jobjectArray errorOut, const char *message) {
    if (errorOut == nullptr || env->GetArrayLength(errorOut) < 1) return;
    jstring s = env->NewStringUTF(message);
    env->SetObjectArrayElement(errorOut, 0, s);
    env->DeleteLocalRef(s);
}
}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL Java_com_khodroyar_app_scanner_dewarp_UvDocNative_nativeLoad(
        JNIEnv *env, jclass, jstring path, jobjectArray errorOut) {
    const char *p = env->GetStringUTFChars(path, nullptr);
    if (!p) { setError(env, errorOut, "no path"); return 0; }
    auto *net = new (std::nothrow) kyuv::Net();
    if (!net) { env->ReleaseStringUTFChars(path, p); setError(env, errorOut, "out of memory"); return 0; }
    const char *err = "unknown error";
    const bool ok = kyuv::load(p, *net, err);
    env->ReleaseStringUTFChars(path, p);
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
    long cpus = sysconf(_SC_NPROCESSORS_ONLN);
    int n = threads > 0 ? threads : static_cast<int>(cpus > 0 ? cpus : 1);
    if (!kyuv::run(*net, in.data(), grid.data(), std::min(n, 8))) return nullptr;
    jfloatArray out = env->NewFloatArray(static_cast<jsize>(grid.size()));
    if (out) env->SetFloatArrayRegion(out, 0, static_cast<jsize>(grid.size()), grid.data());
    return out;
}

JNIEXPORT void JNICALL Java_com_khodroyar_app_scanner_dewarp_UvDocNative_nativeFree(JNIEnv *, jclass, jlong handle) {
    delete reinterpret_cast<kyuv::Net *>(handle);
}

}  // extern "C"
