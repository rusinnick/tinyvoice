#include <stddef.h>
int  engine_load(const char *dir, char *err, size_t err_len);
/* pcm: 16 kHz mono float. Fills lang ("en"/"ru", or "" for no speech) and the recognized text. 0 on success. */
int  engine_run(const float *pcm, size_t n, char *lang, size_t lang_len, char *text, size_t text_len);
