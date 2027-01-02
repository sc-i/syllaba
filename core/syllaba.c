#if defined(__ANDROID__) && !defined(SYLLABA_NO_STD)
#define _GNU_SOURCE
#include <sched.h>
#endif
#include "syllaba.h"
#include "syllaba_signal.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#ifdef SYLLABA_NO_STD
#include <fcntl.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>
#include <time.h>
static double asr_clock(void) {
    struct timespec value;
    if (clock_gettime(CLOCK_MONOTONIC, &value) != 0) return 0;
    return (double)value.tv_sec + (double)value.tv_nsec * 1e-9;
}
#if defined(__arm__) && defined(__ANDROID__)
#include <asm/hwcap.h>
#if __ANDROID_API__ >= 18
#include <sys/auxv.h>
#else
#include <dlfcn.h>
#include <linux/auxvec.h>
#endif
/* Keep this C entry point free of NEON instructions. Rust requires NEON
 * even during model construction, so an unknown capability must fail closed. */
static int arm_has_neon(void) {
#if __ANDROID_API__ >= 18
    return (getauxval(AT_HWCAP) & HWCAP_NEON) != 0;
#else
    typedef unsigned long (*auxval_fn)(unsigned long);
    auxval_fn auxval = (auxval_fn)dlsym(RTLD_DEFAULT, "getauxval");
    if (auxval) return (auxval(AT_HWCAP) & HWCAP_NEON) != 0;
    FILE *f = fopen("/proc/self/auxv", "rb");
    if (!f) return 0;
    unsigned long pair[2];
    int neon = 0;
    while (fread(pair, sizeof pair, 1, f) == 1 && pair[0] != AT_NULL) {
        if (pair[0] == AT_HWCAP) {
            neon = (pair[1] & HWCAP_NEON) != 0;
            break;
        }
    }
    fclose(f);
    return neon;
#endif
}
#endif
#endif

#include "tinyasr.h"
#include "tinylid.h"
/* Local additions to TinyASR's Rust ABI. */
extern int32_t syllaba_lid_prefix_ranges(const TinylidModel *, const float *, size_t, size_t *, size_t, tinyasr_session *);
extern int32_t syllaba_lid_detect(const TinylidModel *, const float *, size_t, const char *, char *, size_t,
                                  float *, tinyasr_session *);
extern const char *syllaba_file_next_at(tinyasr_file *, float);
extern const char *syllaba_finish_for_file(tinyasr_session *);
extern void syllaba_use_finish(tinyasr_file *, tinyasr_session *);
extern const char *syllaba_replay_from(tinyasr_session *, const float *, size_t, const tinyasr_session *);
extern int32_t syllaba_mixed_start(const tinyasr_session *);
extern int32_t syllaba_confirmed_pair(const tinyasr_session *, size_t);
extern int32_t syllaba_latin_tail(const tinyasr_session *, float, float);
extern void syllaba_context(tinyasr_file *, const tinyasr_session *, const char *, float, float, const char *, size_t, int);
#define MAX_SAMPLES ((size_t)16000 * 301)
#define BLOCK 16000
#ifdef SYLLABA_NO_STD
#define LIVE_CLOCK asr_clock
#define LIVE_LOW_CPU 1
#elif defined(__ANDROID__)
#define LIVE_CLOCK NULL
#define LIVE_LOW_CPU 1
/* Only the dedicated ASR thread and its workers. Restrict the candidate set
 * to CPUs already allowed for this thread. Never change system policy. */
static unsigned decoder_workers(void) {
    cpu_set_t allowed, fast;
    if (sched_getaffinity(0, sizeof allowed, &allowed) != 0) return 2;
    int capacity[CPU_SETSIZE] = {0}, peak = 0, count = 0;
    for (int i = 0; i < CPU_SETSIZE; i++) {
        if (!CPU_ISSET(i, &allowed)) continue;
        count++;
        char path[96];
        snprintf(path, sizeof path, "/sys/devices/system/cpu/cpu%d/cpu_capacity", i);
        FILE *file = fopen(path, "r");
        if (!file) continue;
        int c;
        if (fscanf(file, "%d", &c) == 1 && c > 0 && c <= 65536) {
            capacity[i] = c;
            if (c > peak) peak = c;
        }
        fclose(file);
    }
    if (count < 2) return 1;
    if (!peak) return 2;
    CPU_ZERO(&fast);
    int n = 0;
    for (int i = 0; i < CPU_SETSIZE; i++) {
        if (capacity[i] * 10 < peak * 9) continue;
        CPU_SET(i, &fast);
        n++;
    }
    if (n < 2 || (n < count && sched_setaffinity(0, sizeof fast, &fast) != 0)) return 2;
    return n > 4 ? 4 : (unsigned)n;
}
#else
#define LIVE_CLOCK NULL
#define LIVE_LOW_CPU 0
#endif
struct syllaba_model {
    tinyasr_models *native;
    TinylidModel *lid;
    size_t refs;
};
struct syllaba_session {
    syllaba_model *model;
    tinyasr_session *live; /* NULL for file-only replay */
    int16_t *pcm;
    size_t count, cap;
    char lang[32], *candidates, *vocab, *result;
    enum { ACCEPTING_PCM, INPUT_FINISHED, REFINE_STARTED } stage;
    int automatic, confirmed;
    uint32_t refine_beam;
    float refine_gain;
    size_t next_check, refined;
};
static void error(char *err, size_t n, const char *msg) {
    if (err && n) snprintf(err, n, "%s", msg);
}
static char *copy(const char *s) {
    size_t n = strlen(s) + 1;
    char *p = malloc(n);
    if (p) memcpy(p, s, n);
    return p;
}
#ifdef SYLLABA_NO_STD
/* TinyASR's no_std ABI accepts memory instead of filesystem paths. The
 * constructors copy/parse the input during the call, never retaining it. */
typedef struct { const unsigned char *data; size_t len; } model_map;
static model_map map_model(const char *path) {
    model_map result = {0};
    int fd = open(path, O_RDONLY);
    if (fd < 0) return result;
    struct stat s;
    if (fstat(fd, &s) == 0 && S_ISREG(s.st_mode) && s.st_size > 0 && s.st_size <= 64 * 1024 * 1024) {
        void *bytes = mmap(NULL, (size_t)s.st_size, PROT_READ, MAP_PRIVATE, fd, 0);
        if (bytes != MAP_FAILED) {
            result.data = bytes;
            result.len = (size_t)s.st_size;
        }
    }
    close(fd);
    return result;
}
static void unmap_model(model_map blob) {
    if (blob.data) munmap((void *)blob.data, blob.len);
}
#endif
syllaba_model *syllaba_load(const char *a, const char *v, const char *p, char *err, size_t n) {
    if (!a || !v) {
        error(err, n, "Missing model path");
        return NULL;
    }
#ifdef SYLLABA_NO_STD
#if defined(__arm__) && defined(__ANDROID__)
    if (!arm_has_neon()) {
        error(err, n, "ARM NEON unavailable or unconfirmed");
        return NULL;
    }
#endif
    model_map asr = map_model(a), vad = map_model(v);
    tinyasr_models *m = NULL;
    if (asr.data && vad.data)
        m = tinyasr_load(asr.data, asr.len, vad.data, vad.len, err, n);
    else error(err, n, "Cannot map speech model");
    unmap_model(asr);
    unmap_model(vad);
    if (!m) return NULL;
    if (p && *p) {
        model_map para = map_model(p);
        int ok = para.data && tinyasr_set_para(m, para.data, para.len, err, n);
        if (!para.data) error(err, n, "Cannot map punctuation model");
        unmap_model(para);
        if (!ok) {
            tinyasr_free(m);
            return NULL;
        }
    }
#else
    tinyasr_models *m = tinyasr_load_file(a, v, err, n);
    if (!m) return NULL;
    if (p && *p && !tinyasr_set_para_file(m, p, err, n)) {
        tinyasr_free(m);
        return NULL;
    }
#endif
    syllaba_model *out = malloc(sizeof *out);
    if (!out) {
        tinyasr_free(m);
        error(err, n, "Out of memory");
        return NULL;
    }
#if defined(__ANDROID__) && !defined(SYLLABA_NO_STD)
    tinyasr_set_threads(m, decoder_workers());
#endif
    out->native = m;
    out->lid = NULL;
    out->refs = 1;
    return out;
}
static unsigned char *read_model(const char *path, size_t *length) {
    FILE *f = path ? fopen(path, "rb") : NULL;
    if (!f) return NULL;
    long sz = fseek(f, 0, SEEK_END) == 0 ? ftell(f) : -1;
    if (sz < 1 || sz > 32 * 1024 * 1024 || fseek(f, 0, SEEK_SET) != 0) {
        fclose(f);
        return NULL;
    }
    unsigned char *data = malloc((size_t)sz);
    if (data && fread(data, 1, (size_t)sz, f) != (size_t)sz) {
        free(data);
        data = NULL;
    }
    fclose(f);
    *length = (size_t)sz;
    return data;
}
int syllaba_enable_lid(syllaba_model *m, const char *path, const char *vad, char *err, size_t n) {
    if (!m || m->refs != 1) {
        error(err, n, "No model or session in progress");
        return 0;
    }
    if (m->lid) return 1;
    size_t bytes = 0;
    unsigned char *data = read_model(path, &bytes);
    TinylidModel *lid = data ? tinylid_load(data, bytes) : NULL;
    free(data);
    data = read_model(vad, &bytes);
    int ok = lid && data && tinylid_set_vad(lid, data, bytes) == 0;
    free(data);
    if (!ok) {
        tinylid_free(lid);
        error(err, n, "Could not load TinyLID or Silero VAD");
        return 0;
    }
    tinylid_set_threads(lid, 2);
    m->lid = lid;
    return 1;
}
const char *syllaba_language(const syllaba_session *s) {
    return s && (!s->automatic || s->confirmed) ? s->lang : "";
}
size_t syllaba_refined_samples(const syllaba_session *s) {
    return s ? s->refined : 0;
}
void syllaba_free(syllaba_model *m) {
    if (m && --m->refs == 0) {
        tinylid_free(m->lid);
        tinyasr_free(m->native);
        free(m);
    }
}
static const char *model_language(const syllaba_model *m, const char *text, size_t len) {
    for (uint32_t i = 0; i < tinyasr_lang_count(m->native); ++i) {
        const char *code = tinyasr_lang(m->native, i);
        if (code && strlen(code) == len && !strncmp(code, text, len)) return code;
    }
    return NULL;
}
static syllaba_session *new_session(syllaba_model *m, const char *vocab, char *err, size_t n) {
    if (!m) {
        error(err, n, "Missing model");
        return NULL;
    }
    syllaba_session *s = calloc(1, sizeof *s);
    if (!s) {
        error(err, n, "Out of memory");
        return NULL;
    }
    s->vocab = copy(vocab ? vocab : "");
    if (!s->vocab) {
        error(err, n, "Out of memory");
        free(s);
        return NULL;
    }
    s->refine_beam = 4;
    s->refine_gain = 1.0f;
    s->model = m;
    ++m->refs;
    return s;
}
static int set_fixed_language(syllaba_session *s, const char *code, char *err, size_t n) {
    size_t len = code ? strlen(code) : 0;
    if (!len || len >= sizeof s->lang || strchr(code, ',') || !strncmp(code, "auto", 4)) {
        error(err, n, "Expected a single language code");
        return 0;
    }
    const char *lang = model_language(s->model, code, len);
    if (!lang) {
        error(err, n, "Language not present in the selected model");
        return 0;
    }
    strcpy(s->lang, lang);
    s->automatic = 0;
    return 1;
}
syllaba_session *syllaba_begin_file(syllaba_model *m, const char *lang, const char *vocab, char *err, size_t n) {
    syllaba_session *s = new_session(m, vocab, err, n);
    if (!s) return NULL;
    if (!set_fixed_language(s, lang, err, n)) {
        syllaba_close(s);
        return NULL;
    }
    return s;
}
syllaba_session *syllaba_begin(syllaba_model *m, const char *lang, const char *vocab, char *err, size_t n) {
    if (!lang) {
        error(err, n, "Missing language");
        return NULL;
    }
    syllaba_session *s = new_session(m, vocab, err, n);
    if (!s) return NULL;
    const char *choices = !strcmp(lang, "auto-ru-en") ? "ru,en" :
                          !strcmp(lang, "auto") ? "ru,en,uk" :
                          !strncmp(lang, "auto:", 5) ? lang + 5 : NULL;
    s->automatic = choices != NULL;
    if (choices && !m->lid) {
        error(err, n, "Auto mode requires TinyLID");
        syllaba_close(s);
        return NULL;
    }
    // Require each candidate to be present in this model. Start in the first
    // selected language and replay the initial PCM if TinyLID changes it.
    if (choices) {
        const char *next = choices;
        do {
            size_t len = strcspn(next, ",");
            if (!len || len >= sizeof s->lang || !model_language(m, next, len)) {
                error(err, n, "Language not present in the selected model");
                syllaba_close(s);
                return NULL;
            }
            if (next == choices) {
                memcpy(s->lang, next, len);
                s->lang[len] = 0;
            }
            if (!next[len]) break;
            next += len + 1;
        } while (1);
        s->candidates = copy(choices);
        if (!s->candidates) {
            error(err, n, "Out of memory");
            syllaba_close(s);
            return NULL;
        }
    } else {
        if (strlen(lang) >= sizeof s->lang) {
            error(err, n, "Invalid language");
            syllaba_close(s);
            return NULL;
        }
        strcpy(s->lang, lang);
    }
    s->next_check = 20 * 1280;
    s->live = tinyasr_session_new(m->native, s->lang, LIVE_CLOCK, 4, LIVE_LOW_CPU, err, n);
    if (!s->live) {
        syllaba_close(s);
        return NULL;
    }
    tinyasr_session_set_context(s->live, s->vocab, NULL, NULL, 0);
    return s;
}

static void convert_pcm(float *out, const int16_t *pcm, size_t count, float gain) {
    /* With unit gain the power-of-two scale is exact for every PCM16 value. */
    const float scale = gain / 32768.0f;
    for (size_t i = 0; i < count; ++i) out[i] = pcm[i] * scale;
}
static float *language_audio(const syllaba_session *s, float gain) {
    float *out = malloc(s->count * sizeof *out);
    if (out) convert_pcm(out, s->pcm, s->count, gain);
    return out;
}
/* Only unscaled prefixes may reuse the session's TinyLID VAD state. */
static int detect(const syllaba_session *s, const float *audio, size_t count, char lang[32], float *p,
                  tinyasr_session *prefix) {
    if (syllaba_lid_detect(s->model->lid, audio, count, s->candidates, lang, 32, p, prefix) != 1)
        return 0;
    // TinyLID may know a more specific dialect than this ASR bundle.
    for (const char *q = s->candidates; q && *q; ) {
        size_t n = strcspn(q, ",");
        if (!strncmp(q, lang, n) && (!lang[n] || lang[n] == '-')) {
            lang[n] = 0;
            return 1;
        }
        q = q[n] ? q + n + 1 : NULL;
    }
    return 0;
}

/* Short mixed commands can end with several English names. A moderately
 * confident prediction over the entire clip must not discard a repeatedly
 * heard Russian opening. Strong evidence and separate speech spans still win. */
static int mixed_start(const syllaba_session *s, const char *code, float confidence) {
    return s->count <= 6 * BLOCK && !strcmp(s->lang, "ru") && !strcmp(code, "en")
        && confidence < .90f && syllaba_mixed_start(s->live);
}

/* A language switch must replace all previously displayed words. Replay the
 * original samples in a new session, never feed the old draft into recognition. */
static const char *check_live(syllaba_session *s, const char *previous) {
    if (!s->automatic || s->count < s->next_check || s->count > BLOCK * 9) return previous;
    s->next_check = s->count + (s->count < 3 * BLOCK ? BLOCK * 3 / 2 : BLOCK * 3);
    float *audio = language_audio(s, 1.0f);
    if (!audio) return previous;
    char code[32];
    float p = 0;
    float threshold = s->confirmed ? .86f : s->count < 3 * BLOCK ? .85f : .65f;
    if (!detect(s, audio, s->count, code, &p, s->live) || p < threshold || mixed_start(s, code, p)) {
        free(audio);
        return previous;
    }
    if (!strcmp(code, s->lang)) {
        s->confirmed = 1;
        free(audio);
        return previous;
    }
    tinyasr_session *replacement = tinyasr_session_new(s->model->native, code, LIVE_CLOCK, 4, LIVE_LOW_CPU, NULL, 0);
    if (!replacement) {
        free(audio);
        return previous;
    }
    tinyasr_session_set_context(replacement, s->vocab, NULL, NULL, 0);
    const char *events = syllaba_replay_from(replacement, audio, s->count, s->live);
    free(audio);
    const char *reset = "[{\"type\":\"replace\",\"words\":[]}";
    size_t bytes = events ? strlen(events) : 0;
    char *result = bytes > 2 ? malloc(strlen(reset) + bytes + 1) : NULL;
    if (!result) {
        tinyasr_session_free(replacement);
        return previous;
    }
    strcpy(result, reset);
    strcat(result, ",");
    strcat(result, events + 1);
    tinyasr_session_free(s->live);
    s->live = replacement;
    strcpy(s->lang, code);
    s->confirmed = 1;
    free(s->result);
    s->result = result;
    return result;
}
static int reserve_pcm(syllaba_session *s, size_t count, char *err, size_t n) {
    if (count > MAX_SAMPLES - s->count) {
        error(err, n, "Recording exceeds 301 seconds");
        return 0;
    }
    if (s->count + count > s->cap) {
        size_t cap = s->cap ? s->cap : BLOCK;
        while (cap < s->count + count) {
            cap *= 2;
            if (cap > MAX_SAMPLES) cap = MAX_SAMPLES;
        }
        int16_t *p = realloc(s->pcm, cap * sizeof *p);
        if (!p) {
            error(err, n, "Out of memory");
            return 0;
        }
        s->pcm = p;
        s->cap = cap;
    }
    return 1;
}
static void store_pcm(syllaba_session *s, const int16_t *pcm, size_t count) {
    if (count) memcpy(s->pcm + s->count, pcm, count * sizeof *pcm);
    s->count += count;
}
int syllaba_append_file(syllaba_session *s, const int16_t *pcm, size_t count, char *err, size_t n) {
    if (!s || s->live || s->stage != ACCEPTING_PCM) {
        error(err, n, "Session is not accepting file audio");
        return 0;
    }
    if (!pcm || !count) {
        error(err, n, "Expected a nonempty PCM buffer");
        return 0;
    }
    if (!reserve_pcm(s, count, err, n)) return 0;
    store_pcm(s, pcm, count);
    return 1;
}
const char *syllaba_push(syllaba_session *s, const int16_t *pcm, size_t count, char *err, size_t n) {
    if (!s || !s->live || s->stage != ACCEPTING_PCM || (!pcm && count)) {
        error(err, n, "Session is not recording");
        return NULL;
    }
    if (!reserve_pcm(s, count, err, n)) return NULL;
    float *f = malloc((count ? count : 1) * sizeof *f);
    if (!f) {
        error(err, n, "Out of memory");
        return NULL;
    }
    for (size_t i = 0; i < count; i++) f[i] = pcm[i] / 32768.0f;
    const char *result = tinyasr_session_push(s->live, f, count);
    free(f);
    if (!result) {
        error(err, n, "Live recognition failed");
        return NULL;
    }
    store_pcm(s, pcm, count);
    return check_live(s, result);
}
const char *syllaba_finish(syllaba_session *s, char *err, size_t n) {
    if (!s || s->stage != ACCEPTING_PCM) {
        error(err, n, "Session already finished");
        return NULL;
    }
    if (!s->live && !s->count) {
        error(err, n, "Cannot finish an empty file");
        return NULL;
    }
    const char *r = s->live ? syllaba_finish_for_file(s->live) : "[]";
    if (!r) {
        error(err, n, "Could not finish recognition");
        return NULL;
    }
    s->stage = INPUT_FINISHED;
    return r;
}
int syllaba_refine_language(syllaba_session *s, const char *code, char *err, size_t n) {
    if (!s || !s->live || s->stage != INPUT_FINISHED) {
        error(err, n, "Select a language after live finish and before refinement");
        return 0;
    }
    /* Leave the finished live session and its output intact. The manual file
     * path uses all original PCM and the user's vocabulary, without live hints. */
    return set_fixed_language(s, code, err, n);
}
int syllaba_refine_beam(syllaba_session *s, int width, char *err, size_t n) {
    if (!syllaba_valid_refine_beam(width)) {
        error(err, n, "Expected a refinement beam width of 2, 4 or 8");
        return 0;
    }
    if (!s || s->stage != INPUT_FINISHED) {
        error(err, n, "Select a beam width after finish and before refinement");
        return 0;
    }
    s->refine_beam = (uint32_t)width;
    return 1;
}
float syllaba_refine_quiet(syllaba_session *s, int enabled, char *err, size_t n) {
    if (!s || s->stage != INPUT_FINISHED) {
        error(err, n, "Select quiet audio correction after finish and before refinement");
        return 0.0f;
    }
    float gain = enabled ? syllaba_pcm16_gain(s->pcm, s->count) : 1.0f;
    s->refine_gain = gain;
    return gain;
}
/* TinyASR supplies valid JSON arrays; concatenate their contents without re-encoding words. */
static int append(char **out, size_t *len, size_t *cap, const char *chunk) {
    size_t n = strlen(chunk);
    if (n < 2 || chunk[0] != '[' || chunk[n - 1] != ']') return 0;
    if (n == 2) return 1;
    size_t add = n - 2, comma = *len > 1;
    if (*len + comma + add + 2 > *cap) {
        size_t needed = *len + comma + add + 2, c = *cap;
        while (c < needed) {
            if (c > SIZE_MAX / 2) return 0;
            c *= 2;
        }
        char *p = realloc(*out, c);
        if (!p) return 0;
        *out = p;
        *cap = c;
    }
    if (comma) (*out)[(*len)++] = ',';
    memcpy(*out + *len, chunk + 1, add);
    *len += add;
    return 1;
}
typedef struct {
    size_t start;
    char lang[32];
    int tentative;
} Span;
#define MAX_SPANS 512

static int poll_cancel(syllaba_observer_fn observe, void *user) {
    return observe && observe(user, 0, 0);
}

/* Find language changes only between sufficiently long VAD islands. Keep
 * short terms in the surrounding context. Cuts bisect silence, so the primary
 * spans cover every sample exactly once. A weak final vote can also
 * request a bounded retry without splitting the audio. Return -1 on cancellation, 0 on failure. */
static int plan(syllaba_session *s, Span *spans, size_t *retry_from,
                syllaba_observer_fn observe, void *user) {
    spans[0].start = 0;
    spans[0].tentative = 0;
    *retry_from = 0;
    strcpy(spans[0].lang, s->lang);
    if (!s->automatic || !s->count) return 1;
    float *x = language_audio(s, s->refine_gain);
    if (!x) {
#ifdef SYLLABA_NO_STD
        /* Legacy can offer the live draft for manual review. Do not retry
         * under memory pressure or silently assume a single language. */
        return 0;
#else
        return 1;
#endif
    }
    char code[32];
    float p = 0;
    size_t prefix = s->count < 24 * BLOCK ? s->count : 24 * BLOCK;
    if (poll_cancel(observe, user)) goto cancelled;
    tinyasr_session *cache = s->refine_gain == 1.0f ? s->live : NULL;
    int identified = detect(s, x, prefix, code, &p, cache);
    if (identified && p >= (s->confirmed ? .70f : .52f)
        && !mixed_start(s, code, p)) {
        strcpy(spans[0].lang, code);
        s->confirmed = 1;
    }
    size_t ranges[MAX_SPANS * 2];
    if (poll_cancel(observe, user)) goto cancelled;
    int total = syllaba_lid_prefix_ranges(s->model->lid, x, s->count, ranges, MAX_SPANS, cache);
    /* Two complete utterances in different languages can leave TinyLID
     * undecided over the whole recording. Require both islands to agree
     * independently with a transition before relaxing the usual cutoff.
     * Reserve both 200 ms VAD margins around two seconds of speech so a
     * short name inside a sentence doesn't suffice. */
    const size_t min_turn = 2 * BLOCK + 2 * (BLOCK / 5);
    int two_turns = total == 2 && prefix == s->count && identified && p < .52f
        && ranges[1] - ranges[0] >= min_turn && ranges[3] - ranges[2] >= min_turn;
    /* A short English reply after a complete Russian statement can be
     * omitted altogether by the Russian decoder. Only examine a final
     * island separated by the VAD margins, never a word inside a turn.
     * Keep explicit vocabulary and the original long-turn rules intact. */
    int short_answer = total == 2 && s->count <= 8 * BLOCK && ranges[3] <= 6 * BLOCK
        && identified && (!s->vocab || !*s->vocab)
        && ranges[1] - ranges[0] >= BLOCK * 3 / 2
        && ranges[3] - ranges[2] >= 4 * BLOCK / 5 && ranges[3] - ranges[2] < BLOCK * 3 / 2;
    int possible_reply = short_answer && p >= .52f && !strcmp(code, "ru");
    int short_tail = possible_reply && p >= .70f && ranges[3] - ranges[2] >= BLOCK;
    /* Low confidence in the entire clip need not hide a distinct answer.
     * Ask for another reading only. Never split the file on this vote. */
    int inspect_tail = short_answer && p < .52f && !strcmp(spans[0].lang, "ru")
        && ranges[2] > ranges[1];
    int strong_opening = 0;
    int first_supported = 0;
    int k = 1;
    for (int i = 0; total > 1 && i < total; ++i) {
        if (poll_cancel(observe, user)) goto cancelled;
        size_t a = ranges[i * 2], b = ranges[i * 2 + 1];
        int brief = b - a < BLOCK * 3 / 2;
        if (brief && !(i == 1 && (inspect_tail || (possible_reply && strong_opening)))) continue;
        if (!detect(s, x + a, b - a, code, &p, NULL)) continue;
        if (possible_reply && i == 0 && p >= .80f && !strcmp(code, "ru")) strong_opening = 1;
        if (two_turns && i == 0 && p >= .65f && !strcmp(code, spans[0].lang))
            first_supported = 1;
        int transition = i == 1 && first_supported && strcmp(code, spans[0].lang);
        if (brief) {
            if (inspect_tail) {
                if (!strcmp(code, "en") && p >= .25f && !strcmp(spans[0].lang, "ru")) {
                    *retry_from = (ranges[1] + ranges[2]) / 2;
                    spans[0].tentative = 1;
                }
                continue;
            }
            if (strcmp(code, "en") || !(p >= .15f)) continue;
            size_t mid = (ranges[1] + ranges[2]) / 2;
            /* A complete live pair may already be right. Let the original
             * full-context pass verify it before allowing a local retry.
             * A weaker language vote likewise must never force a split. */
            int pair = syllaba_confirmed_pair(s->live, mid);
            if (pair || !short_tail || p < .45f ||
                    (p < .65f && !syllaba_latin_tail(s->live, (float)a / BLOCK, (float)b / BLOCK))) {
                if (pair || p >= .30f) *retry_from = mid;
                continue;
            }
        } else if (p < (transition ? .65f : .76f)) continue;
        if (i == 0) {
            strcpy(spans[0].lang, code);
        } else if (strcmp(spans[k - 1].lang, code)) {
            spans[k].start = (ranges[i * 2 - 1] + a) / 2;
            strcpy(spans[k++].lang, code);
        }
        s->confirmed = 1;
    }
    free(x);
    strcpy(s->lang, spans[0].lang);
    return k;
cancelled:
    free(x);
    return -1;
}

const char *syllaba_refine(syllaba_session *s, char *err, size_t n) {
    return syllaba_refine_until(s, NULL, NULL, err, n);
}
typedef struct { syllaba_progress_fn report; void *user; } Progress;
static int report_only(void *user, int progress, size_t decoded) {
    Progress *p = user;
    if (progress) p->report(p->user, decoded);
    return 0;
}
const char *syllaba_refine_progress(syllaba_session *s, syllaba_progress_fn report, void *user, char *err, size_t n) {
    Progress p = {report, user};
    return syllaba_refine_until(s, report ? report_only : NULL, &p, err, n);
}
const char *syllaba_refine_until(syllaba_session *s, syllaba_observer_fn observe, void *user, char *err, size_t n) {
    if (!s || s->stage == ACCEPTING_PCM) {
        error(err, n, "Finish the session first");
        return NULL;
    }
    if (!s->live && s->stage == REFINE_STARTED) {
        error(err, n, "File refinement already started");
        return NULL;
    }
    s->stage = REFINE_STARTED;
    s->refined = 0;
    char initial_language[sizeof s->lang];
    strcpy(initial_language, s->lang);
    int initial_confirmed = s->confirmed;
    tinyasr_file *f = NULL;
    char *out = NULL;
    float *buf = NULL;
    size_t notified = 0;
    if (observe && observe(user, 1, 0)) goto cancelled;
    if (poll_cancel(observe, user)) goto cancelled;
    Span spans[MAX_SPANS];
    size_t retry_from;
    int parts = plan(s, spans, &retry_from, observe, user);
    if (parts < 0 || poll_cancel(observe, user)) goto cancelled;
    if (!parts) {
        error(err, n, "Not enough memory to verify the recording's languages");
        goto failed;
    }
    size_t len = 1, cap = 256;
    out = malloc(cap);
    buf = malloc(BLOCK * sizeof *buf);
    if (!out || !buf) {
        error(err, n, "Out of memory");
        goto failed;
    }
    out[0] = '[';
    for (int i = 0; i < parts; ++i) {
        if (poll_cancel(observe, user)) goto cancelled;
        size_t from = spans[i].start, to = i + 1 == parts ? s->count : spans[i + 1].start;
        const char *lang = s->automatic ? spans[i].lang : s->lang;
        f = tinyasr_file_new(s->model->native, lang, s->refine_beam, err, n);
        if (!f) goto failed;
        if (s->live && parts == 1 && s->refine_gain == 1.0f)
            syllaba_use_finish(f, s->live);
        float offset = (float)from / BLOCK;
        if (s->automatic)
            syllaba_context(f, s->live, s->vocab, offset, (float)to / BLOCK,
                            s->candidates, parts == 1 ? retry_from : 0,
                            parts == 1 && spans[0].tentative);
        else
            tinyasr_file_set_context(f, s->vocab, NULL, NULL, 0);
        size_t pos = from;
        for (;;) {
            if (poll_cancel(observe, user)) goto cancelled;
            size_t count = to - pos;
            if (count > BLOCK) count = BLOCK;
            if (count) {
                convert_pcm(buf, s->pcm + pos, count, s->refine_gain);
                tinyasr_file_push(f, buf, count);
                s->refined += count;
                pos += count;
            } else {
                tinyasr_file_finish(f);
            }
            for (;;) {
                if (poll_cancel(observe, user)) goto cancelled;
                const char *chunk = syllaba_file_next_at(f, offset);
                if (!chunk) break;
                if (!append(&out, &len, &cap, chunk)) goto incomplete;
                if (observe) {
                    float seconds = tinyasr_file_position(f);
                    size_t consumed = seconds > 0 ? (size_t)(seconds * BLOCK + .5f) : 0;
                    size_t decoded = consumed < pos - from ? from + consumed : pos;
                    if (decoded / BLOCK > notified / BLOCK && decoded < s->count) {
                        if (observe(user, 1, decoded)) goto cancelled;
                        notified = decoded;
                    }
                }
            }
            if (!count) break;
        }
        tinyasr_file_free(f);
        f = NULL;
        if (observe && to > notified && to < s->count) {
            if (observe(user, 1, to)) goto cancelled;
            notified = to;
        }
    }
    if (s->refined != s->count) goto incomplete;
    out[len++] = ']';
    out[len] = 0;
    if (observe && s->count && observe(user, 1, s->count)) goto cancelled;
    free(buf);
    free(s->result);
    s->result = out;
    return out;

incomplete:
    error(err, n, "Could not assemble complete refined words");
    goto failed;
cancelled:
    error(err, n, "Refinement cancelled");
failed:
    if (f) tinyasr_file_free(f);
    free(buf);
    free(out);
    s->refined = 0;
    strcpy(s->lang, initial_language);
    s->confirmed = initial_confirmed;
    return NULL;
}
void syllaba_close(syllaba_session *s) {
    if (!s) return;
    if (s->live) tinyasr_session_free(s->live);
    syllaba_free(s->model);
    free(s->pcm);
    free(s->candidates);
    free(s->vocab);
    free(s->result);
    free(s);
}
