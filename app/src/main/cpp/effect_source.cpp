// The screen effects' shader source, for the effect list's preview (ui/EffectPreview.kt), which draws a sample picture
// through the very same shader the game's picture goes through in host.cpp.
#include <jni.h>
#include <string>
#include "effects.h"

extern "C" JNIEXPORT jstring JNICALL
Java_com_samgoldsteinm_kestrellab_emulation_Native_effectSource(JNIEnv *env, jobject, jint which) {
    if (which < 1 || which > 6) return nullptr;
    const char *bodies[] = {effects::lcd, effects::crt, effects::scanlines, effects::gameBoyGreen, effects::softLcd, effects::arcadeCrt};
    const bool lottes = which == 2 || which == 6;
    const std::string source = std::string(effects::common) + (lottes ? effects::lottes : "") + bodies[which - 1];
    return env->NewStringUTF(source.c_str());
}
