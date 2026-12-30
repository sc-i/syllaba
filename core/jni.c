#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#include "syllaba.h"
#define JNI(name) Java_ru_stormcage_syllaba_Native_##name
static void fail_as(JNIEnv *e, const char *type, const char *msg) {
    if (!(*e)->ExceptionCheck(e)) {
        jclass c = (*e)->FindClass(e, type);
        if (c) (*e)->ThrowNew(e, c, msg && *msg ? msg : "Native recognition failed");
    }
}
static void fail(JNIEnv *e, const char *msg) {
    fail_as(e, "java/lang/IllegalStateException", msg);
}
/* Java's UTF-8 codec handles supplementary characters unlike modified JNI UTF-8. */
static char *utf8(JNIEnv *e, jstring s) {
    if (!s) return NULL;
    jclass cls = (*e)->FindClass(e, "java/lang/String");
    if (!cls) return NULL;
    jmethodID method = (*e)->GetMethodID(e, cls, "getBytes", "(Ljava/lang/String;)[B");
    jstring charset = (*e)->NewStringUTF(e, "UTF-8");
    if (!method || !charset) return NULL;
    jbyteArray bytes = (jbyteArray)(*e)->CallObjectMethod(e, s, method, charset);
    (*e)->DeleteLocalRef(e, charset);
    (*e)->DeleteLocalRef(e, cls);
    if (!bytes || (*e)->ExceptionCheck(e)) return NULL;
    jsize n = (*e)->GetArrayLength(e, bytes);
    char *out = malloc((size_t)n + 1);
    if (!out) {
        (*e)->DeleteLocalRef(e, bytes);
        fail(e, "Out of memory");
        return NULL;
    }
    (*e)->GetByteArrayRegion(e, bytes, 0, n, (jbyte *)out);
    (*e)->DeleteLocalRef(e, bytes);
    if ((*e)->ExceptionCheck(e)) {
        free(out);
        return NULL;
    }
    if (memchr(out, 0, (size_t)n)) {
        free(out);
        fail(e, "NUL is not allowed in strings");
        return NULL;
    }
    out[n] = 0;
    return out;
}
static jstring from_utf8(JNIEnv *e, const char *s) {
    size_t n = strlen(s);
    if (n > INT32_MAX) {
        fail(e, "Result too large");
        return NULL;
    }
    jbyteArray bytes = (*e)->NewByteArray(e, (jsize)n);
    if (!bytes) return NULL;
    (*e)->SetByteArrayRegion(e, bytes, 0, (jsize)n, (const jbyte *)s);
    jclass cls = (*e)->FindClass(e, "java/lang/String");
    jmethodID ctor = cls ? (*e)->GetMethodID(e, cls, "<init>", "([BLjava/lang/String;)V") : NULL;
    jstring charset = (*e)->NewStringUTF(e, "UTF-8");
    jstring result = NULL;
    if (ctor && charset && !(*e)->ExceptionCheck(e))
        result = (jstring)(*e)->NewObject(e, cls, ctor, bytes, charset);
    if (charset) (*e)->DeleteLocalRef(e, charset);
    if (cls) (*e)->DeleteLocalRef(e, cls);
    (*e)->DeleteLocalRef(e, bytes);
    return result;
}
JNIEXPORT jlong JNICALL JNI(load)(JNIEnv *e, jclass c, jstring a, jstring v, jstring p, jstring l) {
    (void)c;
    char err[512] = {0};
    char *asr = utf8(e, a), *vad = utf8(e, v), *para = utf8(e, p), *lid = utf8(e, l);
    syllaba_model *m = NULL;
    if (!(*e)->ExceptionCheck(e) && asr && vad && (!p || para) && lid)
        m = syllaba_load(asr, vad, para, err, sizeof err);
    if (m && !syllaba_enable_lid(m, lid, vad, err, sizeof err)) {
        syllaba_free(m);
        m = NULL;
    }
    free(lid);
    free(asr);
    free(vad);
    free(para);
    if (!m) fail(e, *err ? err : "Missing model path");
    return (jlong)(intptr_t)m;
}
JNIEXPORT void JNICALL JNI(free)(JNIEnv *e, jclass c, jlong m) {
    (void)e;
    (void)c;
    syllaba_free((syllaba_model *)(intptr_t)m);
}
static jlong begin_session(JNIEnv *e, jlong m, jstring l, jstring v, int file_only) {
    char err[512] = {0};
    char *lang = utf8(e, l);
    char *vocab = lang ? utf8(e, v) : NULL;
    syllaba_model *model = (syllaba_model *)(intptr_t)m;
    syllaba_session *s = NULL;
    if (!(*e)->ExceptionCheck(e) && lang && (!v || vocab))
        s = file_only ? syllaba_begin_file(model, lang, vocab, err, sizeof err)
                      : syllaba_begin(model, lang, vocab, err, sizeof err);
    free(lang);
    free(vocab);
    if (!s) fail(e, *err ? err : "Missing language");
    return (jlong)(intptr_t)s;
}
JNIEXPORT jlong JNICALL JNI(begin)(JNIEnv *e, jclass c, jlong m, jstring l, jstring v) {
    (void)c;
    return begin_session(e, m, l, v, 0);
}
JNIEXPORT jlong JNICALL JNI(beginFile)(JNIEnv *e, jclass c, jlong m, jstring l, jstring v) {
    (void)c;
    return begin_session(e, m, l, v, 1);
}
static jshort *pcm_samples(JNIEnv *e, jshortArray pcm, jint count) {
    if (!pcm || count < 0 || count > (*e)->GetArrayLength(e, pcm)) {
        fail(e, "Invalid PCM buffer length");
        return NULL;
    }
    jshort *samples = (*e)->GetShortArrayElements(e, pcm, NULL);
    if (!samples) fail(e, "Could not read PCM buffer");
    return samples;
}
JNIEXPORT void JNICALL JNI(appendFile)(JNIEnv *e, jclass c, jlong ptr, jshortArray pcm, jint count) {
    (void)c;
    jshort *samples = pcm_samples(e, pcm, count);
    if (!samples) return;
    char err[512] = {0};
    int ok = syllaba_append_file((syllaba_session *)(intptr_t)ptr, (const int16_t *)samples,
                                 (size_t)count, err, sizeof err);
    (*e)->ReleaseShortArrayElements(e, pcm, samples, JNI_ABORT);
    if (!ok) fail(e, err);
}
JNIEXPORT jstring JNICALL JNI(push)(JNIEnv *e, jclass c, jlong ptr, jshortArray pcm, jint count) {
    (void)c;
    jshort *samples = pcm_samples(e, pcm, count);
    if (!samples) return NULL;
    char err[512] = {0};
    const char *r = syllaba_push((syllaba_session *)(intptr_t)ptr, (const int16_t *)samples, (size_t)count,
                                 err, sizeof err);
    (*e)->ReleaseShortArrayElements(e, pcm, samples, JNI_ABORT);
    if (!r) {
        fail(e, err);
        return NULL;
    }
    return from_utf8(e, r);
}
JNIEXPORT jstring JNICALL JNI(finish)(JNIEnv *e, jclass c, jlong ptr) {
    (void)c;
    char err[512] = {0};
    const char *r = syllaba_finish((syllaba_session *)(intptr_t)ptr, err, sizeof err);
    if (!r) {
        fail(e, err);
        return NULL;
    }
    return from_utf8(e, r);
}
JNIEXPORT void JNICALL JNI(refineLanguage)(JNIEnv *e, jclass c, jlong ptr, jstring code) {
    (void)c;
    char err[512] = {0};
    char *lang = utf8(e, code);
    int ok = !(*e)->ExceptionCheck(e) &&
             syllaba_refine_language((syllaba_session *)(intptr_t)ptr, lang, err, sizeof err);
    free(lang);
    if (!ok) fail(e, err);
}
JNIEXPORT void JNICALL JNI(refineBeam)(JNIEnv *e, jclass c, jlong ptr, jint width) {
    (void)c;
    char err[512] = {0};
    if (!syllaba_refine_beam((syllaba_session *)(intptr_t)ptr, width, err, sizeof err)) {
        if (syllaba_valid_refine_beam(width)) fail(e, err);
        else fail_as(e, "java/lang/IllegalArgumentException", err);
    }
}
JNIEXPORT jfloat JNICALL JNI(refineQuiet)(JNIEnv *e, jclass c, jlong ptr, jboolean enabled) {
    (void)c;
    char err[512] = {0};
    float gain = syllaba_refine_quiet((syllaba_session *)(intptr_t)ptr, enabled, err, sizeof err);
    if (gain == 0.0f) fail(e, err);
    return gain;
}
typedef struct {
    JNIEnv *env;
    jobject consumer, supplier;
    jmethodID accept, get;
    int cancelled;
} Progress;
static int observe_refinement(void *user, int progress, size_t samples) {
    Progress *p = user;
    JNIEnv *e = p->env;
    if (p->supplier) {
        jboolean stop = (*e)->CallBooleanMethod(e, p->supplier, p->get);
        if ((*e)->ExceptionCheck(e)) return 1;
        if (stop) {
            p->cancelled = 1;
            return 1;
        }
    }
    if (progress && p->consumer) {
        (*e)->CallVoidMethod(e, p->consumer, p->accept, (jlong)samples);
        if ((*e)->ExceptionCheck(e)) return 1;
    }
    return 0;
}
static jmethodID callback(JNIEnv *e, jobject target, const char *name, const char *signature) {
    jclass cls = (*e)->GetObjectClass(e, target);
    if (!cls) return NULL;
    jmethodID method = (*e)->GetMethodID(e, cls, name, signature);
    (*e)->DeleteLocalRef(e, cls);
    return method;
}
static jstring refine(JNIEnv *e, jlong ptr, jobject consumer, jobject supplier) {
    char err[512] = {0};
    Progress p = {e, consumer, supplier, NULL, NULL, 0};
    if (consumer) {
        p.accept = callback(e, consumer, "accept", "(J)V");
        if (!p.accept) return NULL;
    }
    if (supplier) {
        p.get = callback(e, supplier, "getAsBoolean", "()Z");
        if (!p.get) return NULL;
    }
    const char *r = syllaba_refine_until((syllaba_session *)(intptr_t)ptr,
        consumer || supplier ? observe_refinement : NULL, &p, err, sizeof err);
    if ((*e)->ExceptionCheck(e)) return NULL;
    if (!r) {
        if (p.cancelled) fail_as(e, "java/util/concurrent/CancellationException", err);
        else fail(e, err);
        return NULL;
    }
    return from_utf8(e, r);
}
JNIEXPORT jstring JNICALL JNI(refine)(JNIEnv *e, jclass c, jlong ptr, jobject consumer) {
    (void)c;
    return refine(e, ptr, consumer, NULL);
}
JNIEXPORT jstring JNICALL JNI(refineUntil)(JNIEnv *e, jclass c, jlong ptr, jobject consumer, jobject supplier) {
    (void)c;
    return refine(e, ptr, consumer, supplier);
}
JNIEXPORT jstring JNICALL JNI(language)(JNIEnv *e, jclass c, jlong ptr) {
    (void)c;
    return from_utf8(e, syllaba_language((syllaba_session *)(intptr_t)ptr));
}
JNIEXPORT jlong JNICALL JNI(refinedSamples)(JNIEnv *e, jclass c, jlong ptr) {
    (void)e;
    (void)c;
    return (jlong)syllaba_refined_samples((syllaba_session *)(intptr_t)ptr);
}
JNIEXPORT void JNICALL JNI(close)(JNIEnv *e, jclass c, jlong ptr) {
    (void)e;
    (void)c;
    syllaba_close((syllaba_session *)(intptr_t)ptr);
}
