// Big round PART B — stub libkyvision for every ABI/build without the real runtime (see CMakeLists.txt).
// Same JNI surface as vision_jni.cpp; it only says "not available" and never loads anything.
#include <jni.h>

extern "C" {

JNIEXPORT jboolean JNICALL Java_com_khodroyar_app_vision_VisionNative_nativeAvailable(JNIEnv *, jclass) {
    return JNI_FALSE;
}

JNIEXPORT jstring JNICALL Java_com_khodroyar_app_vision_VisionNative_nativeRuntimeVersion(JNIEnv *env, jclass) {
    return env->NewStringUTF("stub-" KY_LLAMA_TAG);
}

JNIEXPORT jlong JNICALL Java_com_khodroyar_app_vision_VisionNative_nativeLoad(
        JNIEnv *env, jclass, jstring, jstring, jint, jint, jint, jobjectArray errorOut) {
    if (errorOut) env->SetObjectArrayElement(errorOut, 0, env->NewStringUTF("unsupported_abi"));
    return 0;
}

JNIEXPORT jobjectArray JNICALL Java_com_khodroyar_app_vision_VisionNative_nativeRun(
        JNIEnv *env, jclass, jlong, jbyteArray, jint, jint, jstring, jstring, jint, jobject) {
    jobjectArray out = env->NewObjectArray(6, env->FindClass("java/lang/Object"), nullptr);
    jclass boolClass = env->FindClass("java/lang/Boolean");
    jmethodID boolOf = env->GetStaticMethodID(boolClass, "valueOf", "(Z)Ljava/lang/Boolean;");
    env->SetObjectArrayElement(out, 0, env->CallStaticObjectMethod(boolClass, boolOf, JNI_FALSE));
    env->SetObjectArrayElement(out, 1, env->NewStringUTF("unsupported_abi"));
    return out;
}

JNIEXPORT void JNICALL Java_com_khodroyar_app_vision_VisionNative_nativeCancel(JNIEnv *, jclass, jlong) {}

JNIEXPORT void JNICALL Java_com_khodroyar_app_vision_VisionNative_nativeFree(JNIEnv *, jclass, jlong) {}

}  // extern "C"
