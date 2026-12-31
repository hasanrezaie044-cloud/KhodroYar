// 7.2.0 — JNI surface of the offline assistant engine (agent_engine.*), class com.khodroyar.app.ai.local.AgentNative.
// Additive: lives in libkyvision next to the reader's functions (vision_jni.cpp), which are not changed.
#include <jni.h>

#include <mutex>
#include <string>

#include "agent_engine.h"

namespace {
std::string str(JNIEnv *env, jstring s) {
    if (!s) return {};
    const jchar *c = env->GetStringChars(s, nullptr);
    const jsize n = env->GetStringLength(s);
    std::string out;
    out.reserve(static_cast<size_t>(n) * 2);
    // UTF-16 → UTF-8 (GetStringUTFChars is "modified UTF-8" and would mangle supplementary characters).
    for (jsize i = 0; i < n; ++i) {
        uint32_t cp = c[i];
        if (cp >= 0xD800 && cp <= 0xDBFF && i + 1 < n && c[i + 1] >= 0xDC00 && c[i + 1] <= 0xDFFF) {
            cp = 0x10000 + ((cp - 0xD800) << 10) + (c[i + 1] - 0xDC00); ++i;
        } else if (cp >= 0xD800 && cp <= 0xDFFF) {
            cp = 0xFFFD;
        }
        if (cp < 0x80) out += static_cast<char>(cp);
        else if (cp < 0x800) { out += static_cast<char>(0xC0 | (cp >> 6)); out += static_cast<char>(0x80 | (cp & 0x3F)); }
        else if (cp < 0x10000) { out += static_cast<char>(0xE0 | (cp >> 12)); out += static_cast<char>(0x80 | ((cp >> 6) & 0x3F)); out += static_cast<char>(0x80 | (cp & 0x3F)); }
        else { out += static_cast<char>(0xF0 | (cp >> 18)); out += static_cast<char>(0x80 | ((cp >> 12) & 0x3F)); out += static_cast<char>(0x80 | ((cp >> 6) & 0x3F)); out += static_cast<char>(0x80 | (cp & 0x3F)); }
    }
    env->ReleaseStringChars(s, c);
    return out;
}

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
    kyagent::ChatEngine engine;
    std::mutex run_lock;
};

void set_error(JNIEnv *env, jobjectArray errorOut, const char *why) {
    if (errorOut) env->SetObjectArrayElement(errorOut, 0, env->NewStringUTF(why));
}
}  // namespace

extern "C" {

JNIEXPORT jboolean JNICALL Java_com_khodroyar_app_ai_local_AgentNative_nativeAgentAvailable(JNIEnv *, jclass) {
    return JNI_TRUE;
}

JNIEXPORT jlong JNICALL Java_com_khodroyar_app_ai_local_AgentNative_nativeAgentLoad(
        JNIEnv *env, jclass, jstring model, jint threads, jint nCtx, jobjectArray errorOut) {
    auto *h = new (std::nothrow) Handle();
    if (!h) { set_error(env, errorOut, "out_of_memory"); return 0; }
    kyagent::LoadOptions opt;
    opt.n_threads = threads > 0 ? threads : 4;
    opt.n_ctx = nCtx >= 1024 ? nCtx : 3072;
    std::string err = h->engine.load(str(env, model), opt);
    if (!err.empty()) { delete h; set_error(env, errorOut, err.c_str()); return 0; }
    return reinterpret_cast<jlong>(h);
}

/**
 * [listener] has `boolean onText(String delta)`; returning false stops. Result: Object[] { Boolean ok, String error,
 * String text, long[] {promptTokens, reusedTokens, generatedTokens, prefillMs, generateMs, truncated} }.
 */
JNIEXPORT jobjectArray JNICALL Java_com_khodroyar_app_ai_local_AgentNative_nativeAgentGenerate(
        JNIEnv *env, jclass, jlong handle, jstring prompt, jstring grammar, jboolean lazy, jint maxTokens, jfloat temperature,
        jint seed, jobject listener) {
    auto *hd = reinterpret_cast<Handle *>(handle);
    jclass objectClass = env->FindClass("java/lang/Object");
    jobjectArray out = env->NewObjectArray(4, objectClass, nullptr);
    jclass boolClass = env->FindClass("java/lang/Boolean");
    jmethodID boolOf = env->GetStaticMethodID(boolClass, "valueOf", "(Z)Ljava/lang/Boolean;");
    auto fail = [&](const char *why) {
        env->SetObjectArrayElement(out, 0, env->CallStaticObjectMethod(boolClass, boolOf, JNI_FALSE));
        env->SetObjectArrayElement(out, 1, env->NewStringUTF(why));
        return out;
    };
    if (!hd) return fail("not_loaded");
    std::unique_lock<std::mutex> lock(hd->run_lock, std::try_to_lock);
    if (!lock.owns_lock()) return fail("busy");
    jmethodID onText = nullptr;
    if (listener) {
        jclass lc = env->GetObjectClass(listener);
        onText = env->GetMethodID(lc, "onText", "(Ljava/lang/String;)Z");
        if (!onText) { env->ExceptionClear(); return fail("bad_listener"); }
    }
    kyagent::GenerateOptions g;
    g.grammar = str(env, grammar);
    g.lazy = lazy == JNI_TRUE;
    g.max_tokens = maxTokens > 0 ? maxTokens : 384;
    g.temperature = temperature;
    g.seed = static_cast<uint32_t>(seed);
    kyagent::GenerateResult r = hd->engine.generate(str(env, prompt), g, [&](const std::string &delta) {
        if (!onText) return true;
        jstring piece = jstr(env, delta);
        jboolean go = env->CallBooleanMethod(listener, onText, piece);
        env->DeleteLocalRef(piece);
        if (env->ExceptionCheck()) { env->ExceptionClear(); return false; }
        return go == JNI_TRUE;
    });
    env->SetObjectArrayElement(out, 0, env->CallStaticObjectMethod(boolClass, boolOf, r.ok ? JNI_TRUE : JNI_FALSE));
    env->SetObjectArrayElement(out, 1, env->NewStringUTF(r.error.c_str()));
    env->SetObjectArrayElement(out, 2, jstr(env, r.text));
    jlongArray stats = env->NewLongArray(6);
    jlong s[6] = {r.prompt_tokens, r.reused_tokens, r.generated_tokens, r.prefill_ms, r.generate_ms, r.truncated ? 1 : 0};
    env->SetLongArrayRegion(stats, 0, 6, s);
    env->SetObjectArrayElement(out, 3, stats);
    return out;
}

JNIEXPORT jint JNICALL Java_com_khodroyar_app_ai_local_AgentNative_nativeAgentCountTokens(JNIEnv *env, jclass, jlong handle, jstring text) {
    auto *hd = reinterpret_cast<Handle *>(handle);
    return hd ? hd->engine.count_tokens(str(env, text)) : -1;
}

JNIEXPORT jstring JNICALL Java_com_khodroyar_app_ai_local_AgentNative_nativeAgentCheckGrammar(JNIEnv *env, jclass, jlong handle, jstring grammar) {
    auto *hd = reinterpret_cast<Handle *>(handle);
    return env->NewStringUTF(hd ? hd->engine.check_grammar(str(env, grammar)).c_str() : "not_loaded");
}

JNIEXPORT void JNICALL Java_com_khodroyar_app_ai_local_AgentNative_nativeAgentForget(JNIEnv *, jclass, jlong handle) {
    auto *hd = reinterpret_cast<Handle *>(handle);
    if (!hd) return;
    std::lock_guard<std::mutex> wait(hd->run_lock);
    hd->engine.forget_cache();
}

JNIEXPORT void JNICALL Java_com_khodroyar_app_ai_local_AgentNative_nativeAgentCancel(JNIEnv *, jclass, jlong handle) {
    auto *hd = reinterpret_cast<Handle *>(handle);
    if (hd) hd->engine.cancel();
}

JNIEXPORT void JNICALL Java_com_khodroyar_app_ai_local_AgentNative_nativeAgentFree(JNIEnv *, jclass, jlong handle) {
    auto *hd = reinterpret_cast<Handle *>(handle);
    if (!hd) return;
    hd->engine.cancel();
    { std::lock_guard<std::mutex> wait(hd->run_lock); }
    delete hd;
}

}  // extern "C"
