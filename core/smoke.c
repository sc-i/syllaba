#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "syllaba.h"
int main(int argc, char **argv) {
    if (argc < 6 || argc > 9 || (argc == 9 && strcmp(argv[8], "quiet"))) {
        fprintf(stderr, "Usage: [SYLLABA_REFINE_LANGUAGE=code] %s asr.tzf vad.onnx para.tpar|- language audio.s16le [vocabulary [refine_beam [quiet]]]\n",
                argv[0]);
        return 2;
    }
    int beam = 4;
    if (argc >= 8) {
        if (!argv[7][0] || argv[7][1] || !syllaba_valid_refine_beam(argv[7][0] - '0')) {
            fprintf(stderr, "Expected a refinement beam width of 2, 4 or 8\n");
            return 2;
        }
        beam = argv[7][0] - '0';
    }
    char err[512] = {0};
    syllaba_model *m =
        syllaba_load(argv[1], argv[2], argv[3][0] == '-' && !argv[3][1] ? NULL : argv[3], err, sizeof err);
    if (!m) {
        fprintf(stderr, "load: %s\n", err);
        return 1;
    }
    if (getenv("SYLLABA_LID") && !syllaba_enable_lid(m, getenv("SYLLABA_LID"), argv[2], err, sizeof err)) {
        fprintf(stderr, "lid: %s\n", err);
        syllaba_free(m);
        return 1;
    }
    syllaba_session *s = syllaba_begin(m, argv[4], argc >= 7 ? argv[6] : "", err, sizeof err);
    if (!s) {
        fprintf(stderr, "begin: %s\n", err);
        syllaba_free(m);
        return 1;
    }
    FILE *f = fopen(argv[5], "rb");
    if (!f) {
        perror("audio");
        syllaba_close(s);
        syllaba_free(m);
        return 1;
    }
    unsigned char bytes[2560];
    int16_t pcm[1280];
    size_t n, samples = 0;
    int status = 0;
    while ((n = fread(bytes, 1, sizeof bytes, f)) > 0) {
        if (n % 2) {
            fprintf(stderr, "audio has an incomplete sample\n");
            status = 1;
            break;
        }
        for (size_t i = 0; i < n / 2; i++) {
            uint16_t u = (uint16_t)bytes[2 * i] | ((uint16_t)bytes[2 * i + 1] << 8);
            pcm[i] = (int16_t)(u < 32768 ? (int32_t)u : (int32_t)u - 65536);
        }
        const char *r = syllaba_push(s, pcm, n / 2, err, sizeof err);
        if (!r) {
            fprintf(stderr, "push: %s\n", err);
            status = 1;
            break;
        }
        samples += n / 2;
        printf("live: %s\n", r);
        printf("language: %s\n", syllaba_language(s));
        fflush(stdout);  /* Keep live events visible to clients reading a pipe. */
    }
    if (ferror(f)) {
        perror("audio read");
        status = 1;
    }
    fclose(f);
    if (!status) {
        const char *r = syllaba_finish(s, err, sizeof err);
        if (!r) {
            fprintf(stderr, "finish: %s\n", err);
            status = 1;
        } else {
            printf("finish: %s\n", r);
        }
    }
    const char *code = getenv("SYLLABA_REFINE_LANGUAGE");
    if (!status && code && !syllaba_refine_language(s, code, err, sizeof err)) {
        fprintf(stderr, "refine language: %s\n", err);
        status = 1;
    }
    if (!status && argc >= 8 && !syllaba_refine_beam(s, beam, err, sizeof err)) {
        fprintf(stderr, "refine beam: %s\n", err);
        status = 1;
    }
    if (!status && argc == 9 && syllaba_refine_quiet(s, 1, err, sizeof err) == 0.0f) {
        fprintf(stderr, "refine quiet: %s\n", err);
        status = 1;
    }
    if (!status) {
        const char *r = syllaba_refine(s, err, sizeof err);
        if (!r) {
            fprintf(stderr, "refine: %s\n", err);
            status = 1;
        } else {
            printf("refined: %s\n", r);
            printf("primary=%s samples=%zu refined=%zu\n", syllaba_language(s), samples,
                   syllaba_refined_samples(s));
            if (syllaba_refined_samples(s) != samples) status = 1;
        }
    }
    syllaba_close(s);
    syllaba_free(m);
    return status;
}
