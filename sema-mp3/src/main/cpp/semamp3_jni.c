/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 *
 * S5-21: the JNI side of LameEncoder.kt. Calls only LAME's public API (lame.h) in libmp3lame.so.
 */
#include <jni.h>
#include <stdint.h>
#include <lame.h>

static lame_t handle(jlong h) { return (lame_t) (intptr_t) h; }

JNIEXPORT jlong JNICALL
Java_app_semapod_sema_mp3_LameEncoder_nativeOpen(JNIEnv *env, jclass cls, jint rate, jint channels, jint kbps,
                                                 jint quality) {
    (void) env;
    (void) cls;
    lame_t g = lame_init();
    if (g == NULL) return 0;
    lame_set_in_samplerate(g, rate);
    lame_set_num_channels(g, channels);
    lame_set_mode(g, channels == 1 ? MONO : JOINT_STEREO);
    lame_set_VBR(g, vbr_off);
    lame_set_brate(g, kbps);
    lame_set_quality(g, quality);
    /* The ID3 tag is written by the app; LAME only reserves the Info frame (written at the end). */
    lame_set_write_id3tag_automatic(g, 0);
    lame_set_bWriteVbrTag(g, 1);
    if (lame_init_params(g) < 0) {
        lame_close(g);
        return 0;
    }
    return (jlong) (intptr_t) g;
}

JNIEXPORT jint JNICALL
Java_app_semapod_sema_mp3_LameEncoder_nativeEncode(JNIEnv *env, jclass cls, jlong h, jshortArray pcm, jint frames,
                                                   jint channels, jbyteArray out) {
    (void) cls;
    jsize outLen = (*env)->GetArrayLength(env, out);
    jshort *in = (*env)->GetPrimitiveArrayCritical(env, pcm, NULL);
    jbyte *mp3 = (*env)->GetPrimitiveArrayCritical(env, out, NULL);
    int n = -100;
    if (in != NULL && mp3 != NULL) {
        n = channels == 1
            ? lame_encode_buffer(handle(h), in, in, frames, (unsigned char *) mp3, outLen)
            : lame_encode_buffer_interleaved(handle(h), in, frames, (unsigned char *) mp3, outLen);
    }
    if (mp3 != NULL) (*env)->ReleasePrimitiveArrayCritical(env, out, mp3, 0);
    if (in != NULL) (*env)->ReleasePrimitiveArrayCritical(env, pcm, in, JNI_ABORT);
    return n;
}

JNIEXPORT jint JNICALL
Java_app_semapod_sema_mp3_LameEncoder_nativeFlush(JNIEnv *env, jclass cls, jlong h, jbyteArray out) {
    (void) cls;
    jsize outLen = (*env)->GetArrayLength(env, out);
    jbyte *mp3 = (*env)->GetByteArrayElements(env, out, NULL);
    if (mp3 == NULL) return -100;
    int n = lame_encode_flush(handle(h), (unsigned char *) mp3, outLen);
    (*env)->ReleaseByteArrayElements(env, out, mp3, 0);
    return n;
}

JNIEXPORT jint JNICALL
Java_app_semapod_sema_mp3_LameEncoder_nativeInfoFrame(JNIEnv *env, jclass cls, jlong h, jbyteArray out) {
    (void) cls;
    jsize outLen = (*env)->GetArrayLength(env, out);
    jbyte *mp3 = (*env)->GetByteArrayElements(env, out, NULL);
    if (mp3 == NULL) return -100;
    size_t n = lame_get_lametag_frame(handle(h), (unsigned char *) mp3, (size_t) outLen);
    (*env)->ReleaseByteArrayElements(env, out, mp3, 0);
    return n > (size_t) outLen ? -1 : (jint) n;
}

JNIEXPORT jint JNICALL
Java_app_semapod_sema_mp3_LameEncoder_nativeOutRate(JNIEnv *env, jclass cls, jlong h) {
    (void) env;
    (void) cls;
    return lame_get_out_samplerate(handle(h));
}

JNIEXPORT jstring JNICALL
Java_app_semapod_sema_mp3_LameEncoder_nativeVersion(JNIEnv *env, jclass cls) {
    (void) cls;
    return (*env)->NewStringUTF(env, get_lame_version());
}

JNIEXPORT void JNICALL
Java_app_semapod_sema_mp3_LameEncoder_nativeClose(JNIEnv *env, jclass cls, jlong h) {
    (void) env;
    (void) cls;
    if (h != 0) lame_close(handle(h));
}
