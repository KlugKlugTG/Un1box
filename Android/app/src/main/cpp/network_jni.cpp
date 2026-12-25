// JNI for the guest's proxy: the same C ABI the desktop worker binds (crates/lighttouch-sys/src/network_abi.h),
// reached from org.un1box.android.NetworkNative.
//
// Every entry point exists in every build, so a Kotlin caller can always ask whether the proxy is in this one:
// present() is false when the APK was built without -PnetworkDeps (see docs/NETWORK.md), and the rest then refuse
// instead of failing to link. The proxy itself is C++ over OpenSSL 3, so Android carries it only when the build was
// handed an OpenSSL prefix for its ABI.
#include <jni.h>

#ifdef LT_ANDROID_NETWORK
#include "network_abi.h"
#endif

#include <string>

namespace {

// Strings cross in and out in every build: the refusal paths below answer even when the proxy is not compiled in.
[[maybe_unused]] std::string text(JNIEnv *env, jstring value) {
    if (!value)
        return {};
    const char *chars = env->GetStringUTFChars(value, nullptr);
    std::string out = chars ? chars : "";
    if (chars)
        env->ReleaseStringUTFChars(value, chars);
    return out;
}

jstring string(JNIEnv *env, const std::string &value) { return env->NewStringUTF(value.c_str()); }

#ifdef LT_ANDROID_NETWORK

lt_net_proxy *proxy(jlong handle) { return reinterpret_cast<lt_net_proxy *>(static_cast<intptr_t>(handle)); }

// The message a refusal carries: the backend's own when it gave one, else what could not be done.
std::string failure(const char *error, const std::string &fallback) {
    return error[0] ? std::string(error) : fallback;
}

#endif

} // namespace

extern "C" {

JNIEXPORT jboolean JNICALL Java_org_un1box_android_NetworkNative_present(JNIEnv *, jobject) {
#ifdef LT_ANDROID_NETWORK
    return JNI_TRUE;
#else
    return JNI_FALSE;
#endif
}

// [error, handle]: error "" when the proxy was made, handle its address as a decimal string; error set and handle "0"
// when it was not. mode: 1 direct, 2 archive (a proxy cannot be made in off mode -- it has no identity to serve).
JNIEXPORT jobjectArray JNICALL Java_org_un1box_android_NetworkNative_create(JNIEnv *env, jobject, jstring directory,
                                                                           jint mode, jstring date, jboolean local) {
    std::string error, handle = "0";
#ifdef LT_ANDROID_NETWORK
    char message[512] = {0};
    auto created = lt_net_create(text(env, directory).c_str(), static_cast<uint32_t>(mode), text(env, date).c_str(),
                                 local ? 1u : 0u, message, sizeof(message));
    if (created) {
        handle = std::to_string(reinterpret_cast<intptr_t>(created));
    } else {
        error = failure(message, "The proxy could not be created");
    }
#else
    (void)directory; (void)mode; (void)date; (void)local;
    error = "This build has no proxy";
#endif
    auto out = env->NewObjectArray(2, env->FindClass("java/lang/String"), nullptr);
    env->SetObjectArrayElement(out, 0, string(env, error));
    env->SetObjectArrayElement(out, 1, string(env, handle));
    return out;
}

JNIEXPORT jstring JNICALL Java_org_un1box_android_NetworkNative_configure(JNIEnv *env, jobject, jlong handle,
                                                                          jint mode, jstring date, jboolean local) {
#ifdef LT_ANDROID_NETWORK
    char message[512] = {0};
    if (lt_net_configure(proxy(handle), static_cast<uint32_t>(mode), text(env, date).c_str(), local ? 1u : 0u, message,
                         sizeof(message)) != 0)
        return string(env, failure(message, "The proxy refused the settings"));
    return string(env, std::string());
#else
    (void)handle; (void)mode; (void)date; (void)local;
    return string(env, "This build has no proxy");
#endif
}

JNIEXPORT jstring JNICALL Java_org_un1box_android_NetworkNative_listen(JNIEnv *env, jobject, jlong handle,
                                                                       jstring path) {
#ifdef LT_ANDROID_NETWORK
    char message[512] = {0};
    if (lt_net_listen(proxy(handle), text(env, path).c_str(), message, sizeof(message)) != 0)
        return string(env, failure(message, "The proxy could not listen for the guest"));
    return string(env, std::string());
#else
    (void)handle; (void)path;
    return string(env, "This build has no proxy");
#endif
}

// The public CA certificate (DER) the guest is given; the key stays in the device's private folder.
JNIEXPORT jbyteArray JNICALL Java_org_un1box_android_NetworkNative_certificate(JNIEnv *env, jobject, jlong handle) {
#ifdef LT_ANDROID_NETWORK
    size_t size = lt_net_certificate(proxy(handle), nullptr, 0);
    if (!size)
        return env->NewByteArray(0);
    jbyteArray out = env->NewByteArray(static_cast<jsize>(size));
    if (!out)
        return nullptr;
    std::string buffer(size, '\0');
    lt_net_certificate(proxy(handle), reinterpret_cast<uint8_t *>(buffer.data()), size);
    env->SetByteArrayRegion(out, 0, static_cast<jsize>(size), reinterpret_cast<const jbyte *>(buffer.data()));
    return out;
#else
    (void)handle;
    return env->NewByteArray(0);
#endif
}

JNIEXPORT jstring JNICALL Java_org_un1box_android_NetworkNative_fingerprint(JNIEnv *env, jobject, jlong handle) {
#ifdef LT_ANDROID_NETWORK
    char value[128] = {0};
    lt_net_fingerprint(proxy(handle), value, sizeof(value));
    return string(env, value);
#else
    (void)handle;
    return string(env, std::string());
#endif
}

// [connections, active, completed, failed, last_result_error]: the counters the UI shows while a guest browses.
JNIEXPORT jlongArray JNICALL Java_org_un1box_android_NetworkNative_activity(JNIEnv *env, jobject, jlong handle) {
    jlong values[5] = {0, 0, 0, 0, 0};
#ifdef LT_ANDROID_NETWORK
    lt_net_activity activity{};
    lt_net_activity_read(proxy(handle), &activity);
    values[0] = static_cast<jlong>(activity.connections);
    values[1] = static_cast<jlong>(activity.active);
    values[2] = static_cast<jlong>(activity.completed);
    values[3] = static_cast<jlong>(activity.failed);
    values[4] = static_cast<jlong>(activity.last_result_error);
#else
    (void)handle;
#endif
    jlongArray out = env->NewLongArray(5);
    if (out)
        env->SetLongArrayRegion(out, 0, 5, values);
    return out;
}

JNIEXPORT void JNICALL Java_org_un1box_android_NetworkNative_destroy(JNIEnv *, jobject, jlong handle) {
#ifdef LT_ANDROID_NETWORK
    lt_net_destroy(proxy(handle));
#else
    (void)handle;
#endif
}

} // extern "C"
