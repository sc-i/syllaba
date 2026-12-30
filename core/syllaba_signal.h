#ifndef SYLLABA_SIGNAL_H
#define SYLLABA_SIGNAL_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/* Quiet-speech gain for one complete 16 kHz mono recording, in [1, 16].
 * NULL, empty, misaligned, wrapping or over-301-second ranges return 1
 * without reading PCM. Otherwise pcm must point to count readable int16_t
 * samples in one allocation, unchanged for the duration of this call. */
float syllaba_pcm16_gain(const int16_t *pcm, size_t count);

#ifdef __cplusplus
}
#endif
#endif
