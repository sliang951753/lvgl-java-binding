/**
 * @file lvjb_jni.c
 * @brief The entire JNI surface: 4 methods (NativeBridge.java).
 *
 * All LVGL work happens on the render thread via lvjb_bridge; JNI methods
 * only copy bytes across the boundary. No upcalls, no AttachCurrentThread.
 */
#include "lvjb/lvjb_bridge.h"
#include <jni.h>
#include <stdlib.h>
#include <string.h>

JNIEXPORT jint JNICALL
Java_io_lvjb_runtime_NativeBridge_applyBatch(JNIEnv *env, jclass cls, jobject buf)
{
    (void)cls;
    if (!buf) return -1;
    uint8_t *base = (*env)->GetDirectBufferAddress(env, buf);
    jlong cap = (*env)->GetDirectBufferCapacity(env, buf);
    if (!base || cap <= 0) return -1;
    /* Wire contract: exactly limit bytes are the batch. Direct buffers
     * expose no position/limit to JNI, so the Java pump size-slices the
     * reusable buffer before calling (RuntimePump.submit). */
    return lvjb_bridge_submit_batch(base, (uint32_t)cap) == 0 ? 0 : -1;
}

JNIEXPORT jint JNICALL
Java_io_lvjb_runtime_NativeBridge_pollEvents(JNIEnv *env, jclass cls, jobject buf)
{
    (void)cls;
    if (!buf) return 0;
    uint8_t *base = (*env)->GetDirectBufferAddress(env, buf);
    jlong cap = (*env)->GetDirectBufferCapacity(env, buf);
    if (!base || cap < LVJB_EVENT_SIZE) return 0;
    return (jint)lvjb_bridge_poll_events(base, (uint32_t)(cap / LVJB_EVENT_SIZE));
}

JNIEXPORT void JNICALL
Java_io_lvjb_runtime_NativeBridge_start(JNIEnv *env, jclass cls, jint w, jint h, jstring title)
{
    (void)cls;
    const char *t = title ? (*env)->GetStringUTFChars(env, title, NULL) : "lvjb";
    lvjb_bridge_start(w, h, t);
    if (title) (*env)->ReleaseStringUTFChars(env, title, t);
}

JNIEXPORT void JNICALL
Java_io_lvjb_runtime_NativeBridge_stop(JNIEnv *env, jclass cls)
{
    (void)env; (void)cls;
    lvjb_bridge_stop();
}