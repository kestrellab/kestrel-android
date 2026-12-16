/* Kestrel Lab's door into lithogen (BSD-3-Clause, by Geolith's author), built with it by cores/build-lithogen.sh:
 * a MAME Neo Geo set (mslug.zip) turned into the .neo file Geolith opens. library/NeoGeoSets.kt is the other side.
 * lithogen keeps state between conversions, so the app runs one at a time. */
#include <jni.h>
#include <stdlib.h>
#include <string.h>
#include "lithogen.h"

/* Converts `zip` into `out`, reading ROMs it lacks from `aux` (the parent's and the BIOS's zips). Null when it worked,
 * else why not, in lithogen's words. */
JNIEXPORT jstring JNICALL Java_com_samgoldsteinm_kestrellab_library_NeoGeoSets_convert(JNIEnv *env, jclass type,
                                                                                      jstring zip, jstring out, jobjectArray aux) {
    (void)type;
    const char *zip_path = (*env)->GetStringUTFChars(env, zip, NULL);
    const char *out_path = (*env)->GetStringUTFChars(env, out, NULL);
    const jsize count = aux ? (*env)->GetArrayLength(env, aux) : 0;
    const char **paths = count ? calloc((size_t)count, sizeof(char *)) : NULL;
    jstring held[64];
    jsize kept = 0;
    for (jsize i = 0; i < count && kept < 64; i++) {
        held[kept] = (jstring)(*env)->GetObjectArrayElement(env, aux, i);
        paths[kept] = (*env)->GetStringUTFChars(env, held[kept], NULL);
        kept++;
    }
    lithogen_options options;
    lithogen_options_init(&options);
    /* Everything it may read is given: nothing beside the file is looked for. */
    options.no_auto_parent = 1;
    options.aux_zips = kept ? paths : NULL;
    options.num_aux_zips = (size_t)kept;
    lithogen_report report;
    memset(&report, 0, sizeof(report));
    const lithogen_status status = lithogen_convert(zip_path, out_path, &options, &report);
    for (jsize i = 0; i < kept; i++) {
        (*env)->ReleaseStringUTFChars(env, held[i], paths[i]);
        (*env)->DeleteLocalRef(env, held[i]);
    }
    free(paths);
    (*env)->ReleaseStringUTFChars(env, zip, zip_path);
    (*env)->ReleaseStringUTFChars(env, out, out_path);
    if (status == LITHOGEN_OK) return NULL;
    return (*env)->NewStringUTF(env, report.errstr[0] ? report.errstr : lithogen_status_str(status));
}

/* The parent set lithogen knows for a set, "" for a parent, or null when it doesn't know the set. */
JNIEXPORT jstring JNICALL Java_com_samgoldsteinm_kestrellab_library_NeoGeoSets_parent(JNIEnv *env, jclass type, jstring set) {
    (void)type;
    const char *name = (*env)->GetStringUTFChars(env, set, NULL);
    const int index = lithogen_find_game(name);
    (*env)->ReleaseStringUTFChars(env, set, name);
    lithogen_game_desc desc;
    if (index < 0 || !lithogen_game_desc_get((size_t)index, &desc)) return NULL;
    return (*env)->NewStringUTF(env, desc.parent ? desc.parent : "");
}
