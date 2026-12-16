// The 3DS decryption library (n3ds-crypto, from the iPhone app) for Kotlin: library/N3dsCrypto.kt. Every key comes from
// the player's own aes_keys.txt; nothing key-like is built in. GPL-3.0-or-later, as the library.
#include <jni.h>

#include <cstdio>
#include <cstring>
#include <string>

#include "n3ds-crypto/n3ds_crypto.h"
#include "n3ds-crypto/port/CommonCrypto/CommonCrypto.h"
#ifdef KESTREL_N3DS_FIXTURE
#include "n3ds-crypto/test/n3ds_fixture.h"
#endif

#define N3DS(type, name) extern "C" JNIEXPORT type JNICALL Java_com_samgoldsteinm_kestrellab_library_N3dsCrypto_##name

namespace {

std::string text(JNIEnv *env, jstring value) {
    if (!value) return {};
    const char *chars = env->GetStringUTFChars(value, nullptr);
    std::string result = chars ? chars : "";
    if (chars) env->ReleaseStringUTFChars(value, chars);
    return result;
}

jobjectArray pair(JNIEnv *env, int status, const char *message) {
    jobjectArray out = env->NewObjectArray(2, env->FindClass("java/lang/String"), nullptr);
    jstring a = env->NewStringUTF(std::to_string(status).c_str());
    jstring b = env->NewStringUTF(message ? message : "");
    env->SetObjectArrayElement(out, 0, a);
    env->SetObjectArrayElement(out, 1, b);
    env->DeleteLocalRef(a);
    env->DeleteLocalRef(b);
    return out;
}

struct Progress {
    JNIEnv *env;
    jobject listener;
    jmethodID step;
};

int onProgress(void *context, uint64_t done, uint64_t total) {
    auto *progress = static_cast<Progress *>(context);
    if (!progress || !progress->listener) return 0;
    const jboolean stop = progress->env->CallBooleanMethod(progress->listener, progress->step, jlong(done), jlong(total));
    if (progress->env->ExceptionCheck()) {
        progress->env->ExceptionClear();
        return 1;
    }
    return stop ? 1 : 0;
}

} // namespace

// [format, encrypted, uses seed, partly decrypted, title ID], or null when the file can't be read as a 3DS file.
N3DS(jlongArray, inspect)(JNIEnv *env, jobject, jstring path) {
    n3ds_file_info info{};
    n3ds_error error{};
    if (n3ds_inspect(text(env, path).c_str(), &info, &error) != N3DS_OK) return nullptr;
    const jlong values[] = {info.format, info.encrypted, info.uses_seed, info.partly_decrypted, jlong(info.title_id)};
    jlongArray out = env->NewLongArray(5);
    env->SetLongArrayRegion(out, 0, 5, values);
    return out;
}

// [status, missing key names or the library's message]: status 0 and "" when nothing is missing. A text that names no
// key at all is status 4 (a keys file that isn't one).
N3DS(jobjectArray, missingKeys)(JNIEnv *env, jobject, jstring contents) {
    const std::string keysText = text(env, contents);
    n3ds_keys *keys = nullptr;
    n3ds_error error{};
    const n3ds_status status = n3ds_keys_parse(keysText.data(), keysText.size(), &keys, &error);
    if (status != N3DS_OK || !keys) return pair(env, status == N3DS_OK ? N3DS_ERR_KEYS_FILE : status, error.message);
    if (n3ds_keys_count(keys) == 0) {
        n3ds_keys_free(keys);
        return pair(env, N3DS_ERR_KEYS_FILE, "The file names none of the 3DS AES keys.");
    }
    char names[512] = {};
    n3ds_keys_missing(keys, 1, names, sizeof names);
    n3ds_keys_free(keys);
    return pair(env, N3DS_OK, names);
}

// Decrypts `path`: in place (mode -1), or a .cia into `out` as a whole decrypted .cia (0) or as its game program, a
// .cxi (1). `listener.step(done, total)` returns true to stop. [status, the library's message].
N3DS(jobjectArray, decrypt)(JNIEnv *env, jobject, jstring path, jstring out, jint mode, jstring keysPath, jstring seedsPath,
                            jobject listener) {
    n3ds_keys *keys = nullptr;
    n3ds_error error{};
    if (n3ds_keys_load_file(text(env, keysPath).c_str(), &keys, &error) != N3DS_OK || !keys)
        return pair(env, error.code == N3DS_OK ? N3DS_ERR_KEYS_FILE : error.code, error.message);
    Progress progress{env, listener, nullptr};
    if (listener) progress.step = env->GetMethodID(env->GetObjectClass(listener), "step", "(JJ)Z");
    const std::string seeds = text(env, seedsPath), file = text(env, path), target = text(env, out);
    const char *seedFile = seeds.empty() ? nullptr : seeds.c_str();
    const n3ds_status status = mode < 0
        ? n3ds_decrypt_in_place(file.c_str(), keys, seedFile, listener ? onProgress : nullptr, &progress, &error)
        : n3ds_decrypt_cia(file.c_str(), target.c_str(), mode == 1 ? N3DS_CIA_OUTPUT_CXI : N3DS_CIA_OUTPUT_CIA, keys, seedFile,
                           listener ? onProgress : nullptr, &progress, &error);
    n3ds_keys_free(keys);
    return pair(env, status, status == N3DS_OK ? "" : error.message);
}

N3DS(jboolean, hardwareAes)(JNIEnv *, jobject) { return kestrel_cc_hardware_aes() ? JNI_TRUE : JNI_FALSE; }

// Debug builds only (the self-test): a synthetic encrypted game made with the library's MADE-UP test keys, the
// decrypted file it should become, and an aes_keys.txt with those made-up keys. 0 when made; -1 in a release build.
N3DS(jint, makeTestGame)(JNIEnv *env, jobject, jint kind, jstring encrypted, jstring plain, jstring cxi, jstring keysFile, jstring seeddb) {
#ifdef KESTREL_N3DS_FIXTURE
    static const uint8_t seed[16] = {0x6b, 0x65, 0x73, 0x74, 0x72, 0x65, 0x6c, 0x20, 0x74, 0x65, 0x73, 0x74, 0x20, 0x73, 0x65, 0x64};
    const std::string seeds = text(env, seeddb);
    const std::string program = text(env, cxi);
    const int made = n3ds_fixture_make(kind, text(env, encrypted).c_str(), text(env, plain).c_str(),
                                       program.empty() ? nullptr : program.c_str(), 0x01, 2,
                                       seeds.empty() ? nullptr : seed, seeds.empty() ? nullptr : seeds.c_str(), "Kestrel Test", 2u << 20);
    if (made != 0) return made;
    char keys[8192];
    n3ds_fixture_keys(keys, sizeof keys);
    FILE *f = fopen(text(env, keysFile).c_str(), "wb");
    if (!f) return -2;
    fwrite(keys, 1, strlen(keys), f);
    fclose(f);
    return 0;
#else
    (void)env; (void)kind; (void)encrypted; (void)plain; (void)cxi; (void)keysFile; (void)seeddb;
    return -1;
#endif
}
