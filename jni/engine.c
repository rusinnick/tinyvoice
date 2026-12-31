#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "tinyasr.h"
#include "tinylid.h"
#include "engine.h"

#define THREADS 4
static tinyasr_models *asr;
static TinylidModel *lid;

static unsigned char *slurp(const char *dir, const char *name, size_t *len) {
    char path[512];
    snprintf(path, sizeof path, "%s/%s", dir, name);
    FILE *f = fopen(path, "rb");
    if (!f) return NULL;
    fseek(f, 0, SEEK_END);
    long n = ftell(f);
    rewind(f);
    unsigned char *p = n > 0 ? malloc(n) : NULL;
    if (p && fread(p, 1, n, f) != (size_t)n) { free(p); p = NULL; }
    fclose(f);
    *len = p ? (size_t)n : 0;
    return p;
}

int engine_load(const char *dir, char *err, size_t err_len) {
    if (asr && lid) return 0;
    char a[512], v[512];
    snprintf(a, sizeof a, "%s/en-ru-uk.tzf", dir);
    snprintf(v, sizeof v, "%s/silero_vad.onnx", dir);
    if (!asr) asr = tinyasr_load_file(a, v, err, err_len);
    if (!asr) return -1;
    tinyasr_set_threads(asr, THREADS);
    size_t ln, vn;
    unsigned char *l = slurp(dir, "tinylid.bin", &ln), *s = slurp(dir, "silero_vad.onnx", &vn);
    if (l && !lid) lid = tinylid_load(l, ln);
    if (lid && s) tinylid_set_vad(lid, s, vn);
    if (lid) tinylid_set_threads(lid, THREADS);
    free(l);
    free(s);
    if (!lid) { snprintf(err, err_len, "cannot load tinylid.bin"); return -1; }
    return 0;
}

void engine_unload(void) {
    if (asr) tinyasr_free(asr);
    if (lid) tinylid_free(lid);
    asr = NULL;
    lid = NULL;
}

int engine_check(const char *asr_path, const char *vad_path, const char *lid_path, char *err, size_t err_len) {
    tinyasr_models *a = tinyasr_load_file(asr_path, vad_path, err, err_len);
    if (!a) return -1;
    int en = 0, ru = 0;
    for (uint32_t i = 0; i < tinyasr_lang_count(a); i++) {
        en |= !strcmp(tinyasr_lang(a, i), "en");
        ru |= !strcmp(tinyasr_lang(a, i), "ru");
    }
    tinyasr_free(a);
    if (!en || !ru) { snprintf(err, err_len, "the speech model lacks English or Russian"); return -1; }
    FILE *f = fopen(lid_path, "rb");
    if (!f) { snprintf(err, err_len, "cannot read the language model"); return -1; }
    fseek(f, 0, SEEK_END);
    long n = ftell(f);
    rewind(f);
    unsigned char *p = n > 0 ? malloc(n) : NULL;
    TinylidModel *l = p && fread(p, 1, n, f) == (size_t)n ? tinylid_load(p, n) : NULL;
    free(p);
    fclose(f);
    if (!l) { snprintf(err, err_len, "the language model does not load"); return -1; }
    tinylid_free(l);
    return 0;
}

/* Appends the "text" values of tinyasr's JSON array, undoing its string escapes. */
static void append(const char *json, char *out, size_t cap) {
    size_t o = strlen(out);
    for (const char *p = json; (p = strstr(p, "\"text\":\"")) != NULL;) {
        p += 8;
        if (o && o + 1 < cap) out[o++] = ' ';
        for (; *p && *p != '"'; p++) {
            char c = *p;
            if (c == '\\' && p[1]) {
                c = *++p;
                if (c == 'n' || c == 't') c = ' ';
                else if (c == 'u') { p += 4; c = ' '; }   /* only control characters are written this way */
            }
            if (o + 1 < cap) out[o++] = c;
        }
    }
    out[o] = 0;
}

int engine_run(const float *pcm, size_t n, char *lang, size_t lang_len, char *text, size_t text_len) {
    text[0] = 0;
    lang[0] = 0;
    int found = tinylid_detect(lid, pcm, n, "en,ru", lang, lang_len, NULL);
    if (found <= 0) return found;
    char err[256];
    tinyasr_file *f = tinyasr_file_new(asr, lang, 0, err, sizeof err);
    if (!f) return -1;
    static const float silence[8000];   /* half a second, so the last word is not cut off */
    tinyasr_file_push(f, pcm, n);
    tinyasr_file_push(f, silence, 8000);
    tinyasr_file_finish(f);
    for (const char *j; (j = tinyasr_file_next(f)) != NULL;) append(j, text, text_len);
    tinyasr_file_free(f);
    return 0;
}

#ifdef __ANDROID__
#include <jni.h>

static jbyteArray bytes(JNIEnv *env, const char *s) {
    jsize n = (jsize)strlen(s);
    jbyteArray a = (*env)->NewByteArray(env, n);
    if (a) (*env)->SetByteArrayRegion(env, a, 0, n, (const jbyte *)s);
    return a;
}

/* null on success, else the reason */
JNIEXPORT jbyteArray JNICALL Java_local_tinyvoice_Engine_load(JNIEnv *env, jclass c, jstring dir) {
    char err[256] = "";
    const char *d = (*env)->GetStringUTFChars(env, dir, NULL);
    int r = engine_load(d, err, sizeof err);
    (*env)->ReleaseStringUTFChars(env, dir, d);
    return r == 0 ? NULL : bytes(env, err);
}

JNIEXPORT void JNICALL Java_local_tinyvoice_Engine_unload(JNIEnv *env, jclass c) {
    engine_unload();
}

/* null if the files can be used, else the reason */
JNIEXPORT jbyteArray JNICALL Java_local_tinyvoice_Engine_check(JNIEnv *env, jclass c, jstring a, jstring v, jstring l) {
    char err[256] = "";
    const char *pa = (*env)->GetStringUTFChars(env, a, NULL), *pv = (*env)->GetStringUTFChars(env, v, NULL),
               *pl = (*env)->GetStringUTFChars(env, l, NULL);
    int r = engine_check(pa, pv, pl, err, sizeof err);
    (*env)->ReleaseStringUTFChars(env, a, pa);
    (*env)->ReleaseStringUTFChars(env, v, pv);
    (*env)->ReleaseStringUTFChars(env, l, pl);
    return r == 0 ? NULL : bytes(env, err);
}

/* "lang\ntext", or null on failure */
JNIEXPORT jbyteArray JNICALL Java_local_tinyvoice_Engine_run(JNIEnv *env, jclass c, jfloatArray pcm) {
    jsize n = (*env)->GetArrayLength(env, pcm);
    jfloat *p = (*env)->GetFloatArrayElements(env, pcm, NULL);
    char lang[32], text[4096], out[4200];
    int r = engine_run(p, (size_t)n, lang, sizeof lang, text, sizeof text);
    (*env)->ReleaseFloatArrayElements(env, pcm, p, JNI_ABORT);
    if (r < 0) return NULL;
    snprintf(out, sizeof out, "%s\n%s", lang, text);
    return bytes(env, out);
}
#endif
