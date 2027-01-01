#include <stddef.h>
/* Loads silero_vad.onnx and tinylid.bin from dir, and the speech model `speech` (a file name in dir). Loads it again
   only if it is another one than the loaded. 0 on success. */
int  engine_load(const char *dir, const char *speech, char *err, size_t err_len);
/* Frees the loaded models, so that engine_load reads the files again. */
void engine_unload(void);
/* 0 if these files can be loaded and the speech model has at least one language. */
int  engine_check(const char *asr_path, const char *vad_path, const char *lid_path, char *err, size_t err_len);
/* Reduces steady hiss in place; x: 16 kHz mono float. Call before setting the gain. */
void engine_denoise(float *x, size_t n);
/* Codes (comma-separated) to names tinylid picks from; returns how many names. */
int  engine_names(const char *codes, char *out, size_t cap);
/* Which of the names is spoken: 1 and the name/rating, 0 for no speech, -1 on error. */
int  engine_detect(const float *pcm, size_t n, const char *names, char *picked, size_t picked_len, float *rating);
/* The loaded speech model's codes, comma-separated, and the code for a picked name. */
int  engine_codes(char *out, size_t cap);
int  engine_code_for(const char *picked, char *code, size_t code_len);
/* Recognizes pcm (16 kHz mono float) in the language `code` of the loaded speech model. 0 on success. */
int  engine_run(const float *pcm, size_t n, const char *code, char *text, size_t text_len);
