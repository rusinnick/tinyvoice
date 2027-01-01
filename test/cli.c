/* cli <models-dir> <speech-file> <listen-for|-> <gain|0=auto> file.pcm... : runs the app's engine on raw 16 kHz mono s16 recordings. */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include "engine.h"

static double now(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return t.tv_sec + t.tv_nsec * 1e-9; }
static int by_value(const void *a, const void *b) { float x = *(const float *)a, y = *(const float *)b; return (x > y) - (x < y); }

int main(int argc, char **argv) {
    char err[256] = "", lang[32], text[4096];
    double t = now();
    if (argc < 6 || engine_load(argv[1], argv[2], !strcmp(argv[3], "-") ? "" : argv[3], err, sizeof err)) { fprintf(stderr, "load failed: %s\n", err); return 1; }
    printf("loaded in %.2f s\n", now() - t);
    for (int i = 5; i < argc; i++) {
        FILE *f = fopen(argv[i], "rb");
        if (!f) continue;
        static short s[16000 * 60];
        static float x[16000 * 60], m[16000 * 60];
        size_t n = fread(s, 2, 16000 * 60, f);
        fclose(f);
        float gain = atof(argv[4]);
        if (gain == 0) {        /* like the app, drop the first and last 0.1 s of sound */
            size_t from = 0;
            while (from < n && abs(s[from]) <= 1) from++;
            from = from + 1600 < n ? from + 1600 : n;
            size_t to = n;
            while (to > 0 && abs(s[to - 1]) <= 1) to--;
            to = to > from + 1600 ? to - 1600 : from;
            n = to - from;
            memmove(s, s + from, n * sizeof *s);
        }
        for (size_t k = 0; k < n; k++) x[k] = s[k] / 32768.f;
        if (gain == 0) engine_denoise(x, n);
        for (size_t k = 0; k < n; k++) m[k] = x[k] < 0 ? -x[k] : x[k];
        if (gain == 0 && n) {   /* same rule as Engine.normalize in the app */
            qsort(m, n, sizeof *m, by_value);
            float loud = m[(size_t)(n * 0.995)];
            gain = loud > 0 ? 0.5f / loud : 1;
            gain = gain > 30 ? 30 : gain < 1 ? 1 : gain;
        }
        for (size_t k = 0; k < n; k++) { float v = x[k] * gain; x[k] = v > 1 ? 1 : v < -1 ? -1 : v; }
        t = now();
        int r = engine_run(x, n, lang, sizeof lang, text, sizeof text);
        const char *name = strrchr(argv[i], '/');
        printf("%-28s gain %5.1f  r=%d lang=%-3s %.2f s  [%s]\n", name ? name + 1 : argv[i], gain, r, lang, now() - t, text);
    }
    return 0;
}
