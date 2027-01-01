#include <stddef.h>
/* Loads silero_vad.onnx and tinylid.bin from dir, and the speech model `speech` (a file name in dir). Loads it again
   only if it is another one than the loaded. 0 on success. */
/* listen_for: comma-separated codes to pick from, as tinylid names them ("en,ru"); "" for all the model's. */
int  engine_load(const char *dir, const char *speech, const char *listen_for, char *err, size_t err_len);
/* Frees the loaded models, so that engine_load reads the files again. */
void engine_unload(void);
/* 0 if these files can be loaded and the speech model has at least one language. */
int  engine_check(const char *asr_path, const char *vad_path, const char *lid_path, char *err, size_t err_len);
/* Reduces steady hiss in place; x: 16 kHz mono float. Call before setting the gain. */
void engine_denoise(float *x, size_t n);
/* pcm: 16 kHz mono float. Fills lang (the speech model's code for the language, or "" for no speech) and the recognized
   text. 0 on success. */
int  engine_run(const float *pcm, size_t n, char *lang, size_t lang_len, char *text, size_t text_len);
