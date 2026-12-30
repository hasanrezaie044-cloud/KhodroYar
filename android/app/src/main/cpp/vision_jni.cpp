// Big round PART B — JNI surface of libkyvision (real runtime, arm64-v8a). Same functions as vision_stub.cpp.
#include <jni.h>

#include <memory>
#include <mutex>
#include <string>

#include "vision_engine.h"

using kyvision::Engine;

namespace {
std::string str(JNIEnv *env, jstring s) {
    if (!s) return {};
    const char *c = env->GetStringUTFChars(s, nullptr);
    std::string out(c ? c : "");
    if (c) env->ReleaseStringUTFChars(s, c);
    return out;
}

// Modified UTF-8 cannot carry 4-byte sequences; build Java strings from UTF-16 instead.
jstring jstr(JNIEnv *env, const std::string &utf8) {
    std::u16string u16;
    u16.reserve(utf8.size());
    for (size_t i = 0; i < utf8.size();) {
        unsigned char c = static_cast<unsigned char>(utf8[i]);
        uint32_t cp; size_t len;
        if (c < 0x80) { cp = c; len = 1; }
        else if ((c >> 5) == 0x6) { cp = c & 0x1F; len = 2; }
        else if ((c >> 4) == 0xE) { cp = c & 0x0F; len = 3; }
        else if ((c >> 3) == 0x1E) { cp = c & 0x07; len = 4; }
        else { u16.push_back(0xFFFD); ++i; continue; }
        if (i + len > utf8.size()) { u16.push_back(0xFFFD); break; }
        bool bad = false;
        for (size_t k = 1; k < len; ++k) {
            unsigned char cc = static_cast<unsigned char>(utf8[i + k]);
            if ((cc >> 6) != 0x2) { bad = true; break; }
            cp = (cp << 6) | (cc & 0x3F);
        }
        if (bad) { u16.push_back(0xFFFD); ++i; continue; }
        i += len;
        if (cp >= 0x10000) {
            cp -= 0x10000;
            u16.push_back(static_cast<char16_t>(0xD800 + (cp >> 10)));
            u16.push_back(static_cast<char16_t>(0xDC00 + (cp & 0x3FF)));
        } else {
            u16.push_back(static_cast<char16_t>(cp));
        }
    }
    return env->NewString(reinterpret_cast<const jchar *>(u16.data()), static_cast<jsize>(u16.size()));
}

struct Handle {
    Engine engine;
    std::mutex run_lock;
};
}  // namespace

extern "C" {

JNIEXPORT jboolean JNICALL Java_com_khodroyar_app_vision_VisionNative_nativeAvailable(JNIEnv *, jclass) {
    return JNI_TRUE;
}

JNIEXPORT jstring JNICALL Java_com_khodroyar_app_vision_VisionNative_nativeRuntimeVersion(JNIEnv *env, jclass) {
    return env->NewStringUTF("llama.cpp-" KY_LLAMA_TAG);
}

/** Returns a handle (>0) or 0; [errorOut] (String[1]) receives the reason on failure. */
JNIEXPORT jlong JNICALL Java_com_khodroyar_app_vision_VisionNative_nativeLoad(
        JNIEnv *env, jclass, jstring model, jstring mmproj, jint threads, jint nCtx, jint imageMaxTokens, jobjectArray errorOut) {
    auto *h = new (std::nothrow) Handle();
    if (!h) {
        if (errorOut) env->SetObjectArrayElement(errorOut, 0, env->NewStringUTF("out_of_memory"));
        return 0;
    }
    kyvision::LoadOptions opt;
    opt.n_threads = threads > 0 ? threads : 4;
    opt.n_ctx = nCtx > 512 ? nCtx : 4096;
    opt.image_max_tokens = imageMaxTokens > 64 ? imageMaxTokens : 1024;
    std::string err = h->engine.load(str(env, model), str(env, mmproj), opt);
    if (!err.empty()) {
        delete h;
        if (errorOut) env->SetObjectArrayElement(errorOut, 0, env->NewStringUTF(err.c_str()));
        return 0;
    }
    return reinterpret_cast<jlong>(h);
}

/**
 * Runs one image. [listener] has `boolean onToken(String piece, float prob)`; returning false stops.
 * Result: Object[] { Boolean ok, String error, String text, String[] pieces, float[] probs, long[] {encodeMs, generateMs, promptTokens} }.
 */
JNIEXPORT jobjectArray JNICALL Java_com_khodroyar_app_vision_VisionNative_nativeRun(
        JNIEnv *env, jclass, jlong handle, jbyteArray rgb, jint w, jint h, jstring system, jstring prompt, jint maxTokens, jobject listener) {
    auto *hd = reinterpret_cast<Handle *>(handle);
    jclass objectClass = env->FindClass("java/lang/Object");
    jobjectArray out = env->NewObjectArray(6, objectClass, nullptr);
    jclass boolClass = env->FindClass("java/lang/Boolean");
    jmethodID boolOf = env->GetStaticMethodID(boolClass, "valueOf", "(Z)Ljava/lang/Boolean;");
    auto fail = [&](const char *why) {
        env->SetObjectArrayElement(out, 0, env->CallStaticObjectMethod(boolClass, boolOf, JNI_FALSE));
        env->SetObjectArrayElement(out, 1, env->NewStringUTF(why));
        return out;
    };
    if (!hd) return fail("not_loaded");
    const jsize n = rgb ? env->GetArrayLength(rgb) : 0;
    if (w <= 0 || h <= 0 || n != w * h * 3) return fail("bad_image");
    std::unique_lock<std::mutex> lock(hd->run_lock, std::try_to_lock);
    if (!lock.owns_lock()) return fail("busy");

    jmethodID onToken = nullptr;
    if (listener) {
        jclass lc = env->GetObjectClass(listener);
        onToken = env->GetMethodID(lc, "onToken", "(Ljava/lang/String;F)Z");
        if (!onToken) { env->ExceptionClear(); return fail("bad_listener"); }
    }
    kyvision::RunResult r;
    {
        jbyte *pixels = env->GetByteArrayElements(rgb, nullptr);
        if (!pixels) return fail("out_of_memory");
        std::string sys = str(env, system), pr = str(env, prompt);
        // Copy, then release the Java array immediately: the engine keeps its own bitmap copy anyway.
        std::string copy(reinterpret_cast<const char *>(pixels), static_cast<size_t>(n));
        env->ReleaseByteArrayElements(rgb, pixels, JNI_ABORT);
        r = hd->engine.run(reinterpret_cast<const uint8_t *>(copy.data()), static_cast<uint32_t>(w), static_cast<uint32_t>(h),
            sys, pr, maxTokens > 0 ? maxTokens : 512, [&](const kyvision::Token &t) {
                if (!onToken) return true;
                jstring piece = jstr(env, t.piece);
                jboolean go = env->CallBooleanMethod(listener, onToken, piece, static_cast<jfloat>(t.prob));
                env->DeleteLocalRef(piece);
                if (env->ExceptionCheck()) { env->ExceptionClear(); return false; }
                return go == JNI_TRUE;
            });
    }
    env->SetObjectArrayElement(out, 0, env->CallStaticObjectMethod(boolClass, boolOf, r.ok ? JNI_TRUE : JNI_FALSE));
    env->SetObjectArrayElement(out, 1, env->NewStringUTF(r.error.c_str()));
    env->SetObjectArrayElement(out, 2, jstr(env, r.text));
    jclass stringClass = env->FindClass("java/lang/String");
    jobjectArray pieces = env->NewObjectArray(static_cast<jsize>(r.tokens.size()), stringClass, nullptr);
    jfloatArray probs = env->NewFloatArray(static_cast<jsize>(r.tokens.size()));
    for (size_t i = 0; i < r.tokens.size(); ++i) {
        jstring p = jstr(env, r.tokens[i].piece);
        env->SetObjectArrayElement(pieces, static_cast<jsize>(i), p);
        env->DeleteLocalRef(p);
        jfloat f = r.tokens[i].prob;
        env->SetFloatArrayRegion(probs, static_cast<jsize>(i), 1, &f);
    }
    env->SetObjectArrayElement(out, 3, pieces);
    env->SetObjectArrayElement(out, 4, probs);
    jlongArray stats = env->NewLongArray(3);
    jlong s[3] = {r.encode_ms, r.generate_ms, r.prompt_tokens};
    env->SetLongArrayRegion(stats, 0, 3, s);
    env->SetObjectArrayElement(out, 5, stats);
    return out;
}

JNIEXPORT void JNICALL Java_com_khodroyar_app_vision_VisionNative_nativeCancel(JNIEnv *, jclass, jlong handle) {
    auto *hd = reinterpret_cast<Handle *>(handle);
    if (hd) hd->engine.cancel();
}

JNIEXPORT void JNICALL Java_com_khodroyar_app_vision_VisionNative_nativeFree(JNIEnv *, jclass, jlong handle) {
    auto *hd = reinterpret_cast<Handle *>(handle);
    if (!hd) return;
    hd->engine.cancel();
    { std::lock_guard<std::mutex> wait(hd->run_lock); }
    delete hd;
}

}  // extern "C"
