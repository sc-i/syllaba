#ifndef SYLLABA_H
#define SYLLABA_H
#include <stddef.h>
#include <stdint.h>
typedef struct syllaba_model syllaba_model;
typedef struct syllaba_session syllaba_session;
/* Errors are written to err when provided. Returned JSON belongs to the session. */
syllaba_model *syllaba_load(const char *, const char *, const char *, char *, size_t);
/* Call after load, before creating sessions. Pass "auto:fr,de" for a set in the active model. "auto" and "auto-ru-en" are legacy aliases. */
int syllaba_enable_lid(syllaba_model *, const char *, const char *, char *, size_t);
const char *syllaba_language(const syllaba_session *);
size_t syllaba_refined_samples(const syllaba_session *);
void syllaba_free(syllaba_model *);
syllaba_session *syllaba_begin(syllaba_model *, const char *, const char *, char *, size_t);
const char *syllaba_push(syllaba_session *, const int16_t *, size_t, char *, size_t);
/* File-only replay takes one exact model language and no live decoder.
 * Append nonempty chunks of 16 kHz mono PCM (1 on success, 0 on error).
 * Finish requires audio, returns "[]", then permits one full pass. */
syllaba_session *syllaba_begin_file(syllaba_model *, const char *language, const char *vocabulary, char *, size_t);
int syllaba_append_file(syllaba_session *, const int16_t *pcm, size_t count, char *, size_t);
const char *syllaba_finish(syllaba_session *, char *, size_t);
/* Live sessions only, after finish and before the first refine. Use one exact model code
 * for this recording's full pass. Returns 1 on success, 0 with no change on error. */
int syllaba_refine_language(syllaba_session *, const char *code, char *err, size_t n);
static inline int syllaba_valid_refine_beam(int width) {
    return width == 2 || width == 4 || width == 8;
}
/* Optional, after finish and before the first refine. Applies to every language
 * span in this session's full pass only. Default 4. Returns 1 on success,
 * 0 with no change on error. */
int syllaba_refine_beam(syllaba_session *, int width, char *err, size_t n);
/* Optional, after finish and before the first refine. Set one gain for all
 * full-pass audio, including language detection. Off by default. Returns the
 * applied gain (1..16), or 0 with no change on error. */
float syllaba_refine_quiet(syllaba_session *, int enabled, char *err, size_t n);
/* Refinement returns a JSON word array. If its first word carries
 * "missingOpening":true, only a trailing reply was recovered. It is
 * review-only, never a complete result to insert or submit automatically.
 * The same rule applies to the progress and cancellation variants. */
const char *syllaba_refine(syllaba_session *, char *, size_t);
/* Synchronous, on the decoding thread. Progress is decoded PCM samples, not bytes fed. */
typedef void (*syllaba_progress_fn)(void *user, size_t decoded);
const char *syllaba_refine_progress(syllaba_session *, syllaba_progress_fn, void *, char *, size_t);
/* Same thread. Return nonzero to cancel. A poll (progress == 0) has no
 * position. For progress == 1, check cancellation before publishing decoded.
 * Cancellation returns NULL and resets refined_samples to zero. */
typedef int (*syllaba_observer_fn)(void *user, int progress, size_t decoded);
const char *syllaba_refine_until(syllaba_session *, syllaba_observer_fn, void *, char *, size_t);
void syllaba_close(syllaba_session *);
#endif
