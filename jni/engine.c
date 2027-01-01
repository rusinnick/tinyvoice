#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <strings.h>
#include "tinyasr.h"
#include "tinylid.h"
#include "engine.h"

#define THREADS 4
static tinyasr_models *asr;
static TinylidModel *lid;
static char speech[256];             /* file name of the speech model in asr */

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

int engine_load(const char *dir, const char *name, char *err, size_t err_len) {
    if (asr && strcmp(speech, name)) { tinyasr_free(asr); asr = NULL; }
    if (asr && lid) return 0;
    char a[512], v[512];
    snprintf(a, sizeof a, "%s/%s", dir, name);
    snprintf(v, sizeof v, "%s/silero_vad.onnx", dir);
    if (!asr) {
        asr = tinyasr_load_file(a, v, err, err_len);
        if (!asr) return -1;
        snprintf(speech, sizeof speech, "%s", name);
        tinyasr_set_threads(asr, THREADS);
    }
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
    speech[0] = 0;
}

int engine_check(const char *asr_path, const char *vad_path, const char *lid_path, char *err, size_t err_len) {
    tinyasr_models *a = tinyasr_load_file(asr_path, vad_path, err, err_len);
    if (!a) return -1;
    uint32_t languages = tinyasr_lang_count(a);
    tinyasr_free(a);
    if (languages == 0) { snprintf(err, err_len, "the speech model has no languages"); return -1; }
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

#define FFT 512
#define HOP 128
#define BINS (FFT / 2 + 1)

/* In-place radix-2 FFT of FFT points. */
static void fft(float *re, float *im) {
    for (int i = 1, j = 0; i < FFT; i++) {
        int bit = FFT >> 1;
        for (; j & bit; bit >>= 1) j ^= bit;
        j |= bit;
        if (i < j) {
            float r = re[i], m = im[i];
            re[i] = re[j]; im[i] = im[j];
            re[j] = r; im[j] = m;
        }
    }
    for (int len = 2; len <= FFT; len <<= 1) {
        float a = -6.28318530718f / len;
        for (int k = 0; k < len / 2; k++) {
            float wr = cosf(a * k), wi = sinf(a * k);
            for (int i = k; i < FFT; i += len) {
                int j = i + len / 2;
                float r = re[j] * wr - im[j] * wi, m = re[j] * wi + im[j] * wr;
                re[j] = re[i] - r; im[j] = im[i] - m;
                re[i] += r; im[i] += m;
            }
        }
    }
}

/* The spectrum of the windowed frame that starts at x[at - FFT]; samples outside x are zero. */
static void spectrum(const float *x, size_t n, size_t at, const float *win, float *re, float *im) {
    for (int i = 0; i < FFT; i++) {
        size_t p = at + i;
        re[i] = p >= FFT && p - FFT < n ? x[p - FFT] * win[i] : 0;
        im[i] = 0;
    }
    fft(re, im);
}

static int by_power(const void *a, const void *b) {
    float x = *(const float *)a, y = *(const float *)b;
    return (x > y) - (x < y);
}

/* Spectral subtraction of the steady hiss of the remote's mic. The noise in each frequency is judged from the quieter
   frames of this recording; no frequency is turned down by more than 0.4 (8 dB). Leaves x as it is on failure. */
void engine_denoise(float *x, size_t n) {
    size_t frames = (n + FFT + HOP - 1) / HOP;
    if (frames < 16) return;
    float *gain = malloc(frames * BINS * sizeof *gain), *column = malloc(frames * sizeof *column);
    float *out = calloc(n + 2 * FFT, sizeof *out), *weight = calloc(n + 2 * FFT, sizeof *weight);
    if (gain && column && out && weight) {
        float win[FFT], re[FFT], im[FFT];
        for (int i = 0; i < FFT; i++) win[i] = 0.5f - 0.5f * cosf(6.28318530718f * i / (FFT - 1));
        for (size_t f = 0; f < frames; f++) {      /* power first, turned into gains below */
            spectrum(x, n, f * HOP, win, re, im);
            for (int b = 0; b < BINS; b++) gain[f * BINS + b] = re[b] * re[b] + im[b] * im[b];
        }
        for (int b = 0; b < BINS; b++) {
            size_t count = frames - 8;             /* not the frames that hang over the ends */
            for (size_t f = 0; f < count; f++) column[f] = gain[(f + 4) * BINS + b];
            qsort(column, count, sizeof *column, by_power);
            float noise = 3 * column[count / 5];
            for (size_t f = 0; f < frames; f++) {
                float g = 1 - 0.8f * noise / (gain[f * BINS + b] + 1e-9f);
                gain[f * BINS + b] = g > 0.4f ? g : 0.4f;
            }
        }
        for (size_t f = 0; f < frames; f++) {
            spectrum(x, n, f * HOP, win, re, im);
            for (int b = 0; b < BINS; b++) {       /* smoothed over three frames, against chirps */
                float g = (gain[(f ? f - 1 : f) * BINS + b] + gain[f * BINS + b]
                           + gain[(f + 1 < frames ? f + 1 : f) * BINS + b]) / 3;
                re[b] *= g;
                im[b] *= -g;                       /* conjugate: the same FFT then inverts */
                if (b && b < FFT / 2) { re[FFT - b] = re[b]; im[FFT - b] = -im[b]; }
            }
            fft(re, im);
            for (int i = 0; i < FFT && f * HOP + i < n + 2 * FFT; i++) {
                out[f * HOP + i] += re[i] / FFT * win[i];
                weight[f * HOP + i] += win[i] * win[i];
            }
        }
        for (size_t i = 0; i < n; i++) x[i] = weight[i + FFT] > 1e-9f ? out[i + FFT] / weight[i + FFT] : 0;
    }
    free(gain);
    free(column);
    free(out);
    free(weight);
}

/* Whether tinylid knows this code. */
static int known(const char *code) {
    if (!lid) return 0;
    for (uint32_t i = 0; i < tinylid_num_languages(lid); i++) {
        if (!strcasecmp(tinylid_language(lid, i), code)) return 1;
    }
    return 0;
}

/* tinylid's names for the codes (comma-separated, as the speech models name them), written to out as comma-separated
   names. A code tinylid does not know is given by its base ("zh-Hans" is "zh"); codes of one base give one name, as
   tinylid cannot hear spelling ("uz-Latn" and "uz-Cyrl" are both "uz"). Codes that are unknown too are left out.
   Returns how many names there are. */
int engine_names(const char *codes, char *out, size_t cap) {
    char list[4096] = ",";                                  /* ",en,ru," : every name between commas */
    int count = 0;
    for (const char *p = codes; *p; ) {
        size_t len = strcspn(p, ",");
        if (len > 0 && len < 64) {
            char code[64], name[64], key[80];
            snprintf(code, sizeof code, "%.*s", (int)len, p);
            snprintf(name, sizeof name, "%s", code);
            if (!known(name)) {
                snprintf(name, sizeof name, "%.*s", (int)strcspn(code, "-_"), code);
                if (!known(name)) name[0] = 0;
            }
            snprintf(key, sizeof key, ",%s,", name);
            if (name[0] && !strstr(list, key) && strlen(list) + strlen(name) + 2 < sizeof list) {
                strcat(list, name);
                strcat(list, ",");
                count++;
            }
        }
        p += len;
        if (*p == ',') p++;
    }
    size_t n = strlen(list);
    if (n > 1) list[n - 1] = 0;                             /* the last comma */
    snprintf(out, cap, "%s", list + 1);
    return count;
}

/* tinylid's pick among the names (from engine_names): writes it to picked. Returns 1 if a language was heard, 0 if
   there was no speech, -1 on error. */
int engine_detect(const float *pcm, size_t n, const char *names, char *picked, size_t picked_len, float *rating) {
    picked[0] = 0;
    if (!lid) return -1;
    return tinylid_detect(lid, pcm, n, names, picked, picked_len, rating);
}

/* The codes of the loaded speech model, comma-separated. */
int engine_codes(char *out, size_t cap) {
    out[0] = 0;
    if (!asr) return -1;
    for (uint32_t i = 0; i < tinyasr_lang_count(asr); i++) {
        size_t used = strlen(out);
        if (used + strlen(tinyasr_lang(asr, i)) + 2 > cap) break;
        if (i) strcat(out, ",");
        strcat(out, tinyasr_lang(asr, i));
    }
    return 0;
}

/* The speech model's own code for a name tinylid picked: the same code, or else the first code of its base. */
int engine_code_for(const char *picked, char *code, size_t code_len) {
    code[0] = 0;
    if (!asr) return -1;
    uint32_t n = tinyasr_lang_count(asr);
    for (uint32_t i = 0; i < n; i++) {
        if (!strcasecmp(tinyasr_lang(asr, i), picked)) return snprintf(code, code_len, "%s", tinyasr_lang(asr, i)) > 0 ? 0 : -1;
    }
    size_t base = strcspn(picked, "-_");
    for (uint32_t i = 0; i < n; i++) {
        const char *c = tinyasr_lang(asr, i);
        if (strcspn(c, "-_") == base && !strncasecmp(c, picked, base)) return snprintf(code, code_len, "%s", c) > 0 ? 0 : -1;
    }
    return -1;
}

/* Recognizes with the loaded speech model, in the language `code` (one of its codes). Writes the text. 0 on success. */
int engine_run(const float *pcm, size_t n, const char *code, char *text, size_t text_len) {
    text[0] = 0;
    if (!asr) return -1;
    char err[256];
    tinyasr_file *f = tinyasr_file_new(asr, code, 0, err, sizeof err);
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
JNIEXPORT jbyteArray JNICALL Java_local_tinyvoice_Engine_load(JNIEnv *env, jclass c, jstring dir, jstring name) {
    char err[256] = "";
    const char *d = (*env)->GetStringUTFChars(env, dir, NULL);
    const char *s = (*env)->GetStringUTFChars(env, name, NULL);
    int r = engine_load(d, s, err, sizeof err);
    (*env)->ReleaseStringUTFChars(env, dir, d);
    (*env)->ReleaseStringUTFChars(env, name, s);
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

JNIEXPORT void JNICALL Java_local_tinyvoice_Engine_denoise(JNIEnv *env, jclass c, jfloatArray pcm) {
    jsize n = (*env)->GetArrayLength(env, pcm);
    jfloat *p = (*env)->GetFloatArrayElements(env, pcm, NULL);
    engine_denoise(p, (size_t)n);
    (*env)->ReleaseFloatArrayElements(env, pcm, p, 0);
}

/* The names tinylid listens for, comma-separated, for the codes given; null on failure */
JNIEXPORT jbyteArray JNICALL Java_local_tinyvoice_Engine_names(JNIEnv *env, jclass c, jstring codes) {
    const char *k = (*env)->GetStringUTFChars(env, codes, NULL);
    char out[4096] = "";
    engine_names(k, out, sizeof out);
    (*env)->ReleaseStringUTFChars(env, codes, k);
    return bytes(env, out);
}

/* tinylid's pick among the names: the name, "" for no speech, null on failure */
JNIEXPORT jbyteArray JNICALL Java_local_tinyvoice_Engine_detect(JNIEnv *env, jclass c, jfloatArray pcm, jstring names,
        jfloatArray rating) {
    jsize n = (*env)->GetArrayLength(env, pcm);
    jfloat *p = (*env)->GetFloatArrayElements(env, pcm, NULL);
    const char *k = (*env)->GetStringUTFChars(env, names, NULL);
    char picked[64] = "";
    float probability = 0;
    int r = engine_detect(p, (size_t)n, k, picked, sizeof picked, &probability);
    (*env)->ReleaseStringUTFChars(env, names, k);
    (*env)->ReleaseFloatArrayElements(env, pcm, p, JNI_ABORT);
    if (r < 0) return NULL;
    if (r > 0 && rating != NULL && (*env)->GetArrayLength(env, rating) > 0)
        (*env)->SetFloatArrayRegion(env, rating, 0, 1, &probability);
    return bytes(env, r == 0 ? "" : picked);
}

/* the text, or null on failure */
JNIEXPORT jbyteArray JNICALL Java_local_tinyvoice_Engine_run(JNIEnv *env, jclass c, jfloatArray pcm, jstring code) {
    jsize n = (*env)->GetArrayLength(env, pcm);
    jfloat *p = (*env)->GetFloatArrayElements(env, pcm, NULL);
    const char *k = (*env)->GetStringUTFChars(env, code, NULL);
    char text[4096];
    int r = engine_run(p, (size_t)n, k, text, sizeof text);
    (*env)->ReleaseStringUTFChars(env, code, k);
    (*env)->ReleaseFloatArrayElements(env, pcm, p, JNI_ABORT);
    return r < 0 ? NULL : bytes(env, text);
}

/* TinyASR's version, which decides the model files this library can use */
JNIEXPORT jint JNICALL Java_local_tinyvoice_Engine_version(JNIEnv *env, jclass c) {
    return (jint)tinyasr_version();
}
#endif
