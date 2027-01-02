/**
 * @file lvjb_jni.c
 * @brief The entire JNI surface: 4 methods (NativeBridge.java).
 *
 * All LVGL work happens on the render thread via lvjb_bridge; JNI methods
 * only copy bytes across the boundary. No upcalls, no AttachCurrentThread.
 */
#include "lvjb/lvjb_bridge.h"
#include "io_lvjb_runtime_NativeBridge.h"
#include <stdlib.h>
#include <string.h>

JNIEXPORT jint JNICALL
Java_io_lvjb_runtime_NativeBridge_applyBatch(JNIEnv *env, jclass cls, jobject buf, jint len)
{
    (void)cls;
    if (!buf || len <= 0) return -1;
    uint8_t *base = (*env)->GetDirectBufferAddress(env, buf);
    jlong cap = (*env)->GetDirectBufferCapacity(env, buf);
    if (!base || cap < len) return -1;
    /* Honor the buffer's position: Java reuses ONE grow-only direct
     * buffer and hands it over flipped (position = batch start). JNI has
     * no GetDirectBufferPosition — read the Buffer.position field
     * (java.base, stable since 1.4). */
    jclass bufCls = (*env)->GetObjectClass(env, buf);
    jfieldID posFid = (*env)->GetFieldID(env, bufCls, "position", "I");
    (*env)->DeleteLocalRef(env, bufCls);
    if (!posFid) return -1;
    jlong pos = (*env)->GetIntField(env, buf, posFid);
    if (pos < 0 || cap < pos + len) return -1;
    return lvjb_bridge_submit_batch(base + pos, (uint32_t)len) == 0 ? 0 : -1;
}

JNIEXPORT jint JNICALL
Java_io_lvjb_runtime_NativeBridge_pollEvents(JNIEnv *env, jclass cls, jobject buf)
{
    (void)cls;
    if (!buf) return 0;
    uint8_t *base = (*env)->GetDirectBufferAddress(env, buf);
    jlong cap = (*env)->GetDirectBufferCapacity(env, buf);
    if (!base || cap < LVJB_EVENT_SIZE) return 0;
    /* perf item 5: block up to one frame period when idle so the state
     * thread costs ~0% CPU; returns immediately when events arrive. Still
     * one of the 4 JNI methods, signature unchanged. */
    /* 20 ms idle wait (> 16.67 ms 60 Hz VSync): wakes immediately on input events
     * or right after SDL_GL_SwapWindow via lvjb_bridge_notify_frame_presented(). */
    return (jint)lvjb_bridge_poll_events_wait(base, (uint32_t)(cap / LVJB_EVENT_SIZE), 20);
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

JNIEXPORT jstring JNICALL
Java_io_lvjb_runtime_NativeBridge_getText(JNIEnv *env, jclass cls, jint nodeId)
{
    (void)cls;
    char buf[4096];
    int32_t n = lvjb_bridge_get_text((uint32_t)nodeId, buf, (uint32_t)sizeof(buf));
    if (n < 0) return (*env)->NewStringUTF(env, "");
    return (*env)->NewStringUTF(env, buf);
}