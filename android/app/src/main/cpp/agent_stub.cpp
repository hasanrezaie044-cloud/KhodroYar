// 7.2.0 — stub of the offline assistant engine for every ABI/build without the real runtime (see CMakeLists.txt).
// Same JNI surface as agent_jni.cpp; it only says "not available" and never loads anything.
#include <jni.h>

extern "C" {

JNIEXPORT jboolean JNICALL Java_com_khodroyar_app_ai_local_AgentNative_nativeAgentAvailable(JNIEnv *, jclass) {
    return JNI_FALSE;
}

JNIEXPORT jlong JNICALL Java_com_khodroyar_app_ai_local_AgentNative_nativeAgentLoad(JNIEnv *env, jclass, jstring, jint, jint, jobjectArray errorOut) {
    if (errorOut) env->SetObjectArrayElement(errorOut, 0, env->NewStringUTF("unsupported_abi"));
    return 0;
}

JNIEXPORT jobjectArray JNICALL Java_com_khodroyar_app_ai_local_AgentNative_nativeAgentGenerate(
        JNIEnv *env, jclass, jlong, jstring, jstring, jboolean, jint, jfloat, jint, jobject) {
    jobjectArray out = env->NewObjectArray(4, env->FindClass("java/lang/Object"), nullptr);
    jclass boolClass = env->FindClass("java/lang/Boolean");
    jmethodID boolOf = env->GetStaticMethodID(boolClass, "valueOf", "(Z)Ljava/lang/Boolean;");
    env->SetObjectArrayElement(out, 0, env->CallStaticObjectMethod(boolClass, boolOf, JNI_FALSE));
    env->SetObjectArrayElement(out, 1, env->NewStringUTF("unsupported_abi"));
    return out;
}

JNIEXPORT jint JNICALL Java_com_khodroyar_app_ai_local_AgentNative_nativeAgentCountTokens(JNIEnv *, jclass, jlong, jstring) { return -1; }

JNIEXPORT jstring JNICALL Java_com_khodroyar_app_ai_local_AgentNative_nativeAgentCheckGrammar(JNIEnv *env, jclass, jlong, jstring) {
    return env->NewStringUTF("unsupported_abi");
}

JNIEXPORT void JNICALL Java_com_khodroyar_app_ai_local_AgentNative_nativeAgentForget(JNIEnv *, jclass, jlong) {}

JNIEXPORT void JNICALL Java_com_khodroyar_app_ai_local_AgentNative_nativeAgentCancel(JNIEnv *, jclass, jlong) {}

JNIEXPORT void JNICALL Java_com_khodroyar_app_ai_local_AgentNative_nativeAgentFree(JNIEnv *, jclass, jlong) {}

}  // extern "C"
