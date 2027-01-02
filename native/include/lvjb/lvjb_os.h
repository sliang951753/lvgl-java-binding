/**
 * @file lvjb_os.h
 * @brief OS services contract (threads, locks, time, atomics).
 *
 * The binding core (native/src/core) and the JNI layer (native/src/jni)
 * are platform independent: they never include <pthread.h>, <windows.h>,
 * <stdatomic.h> or any other OS header. Everything they need from the OS
 * goes through this header, which is implemented ONCE per OS family in
 * native/src/port/os/:
 *
 *   lvjb_os_posix.c  - pthreads + clock_gettime + GCC/Clang __atomic
 *   lvjb_os_win32.c  - Win32 threads/SRWLOCK/CONDITION_VARIABLE +
 *                      QueryPerformanceCounter + Interlocked*
 *
 * The OS family is selected at build time (CMake), exactly like the
 * display/input backend (lvjb_port.h).
 */
#ifndef LVJB_OS_H
#define LVJB_OS_H

#include <stdbool.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/* --- threads ----------------------------------------------------------------- */

typedef struct lvjb_thread lvjb_thread;      /* opaque */
typedef void (*lvjb_thread_fn)(void *arg);

/** Start a joinable thread running fn(arg). 0 on success, -1 on failure. */
int  lvjb_thread_create(lvjb_thread **out, lvjb_thread_fn fn, void *arg);
/** Wait for the thread to finish and release its handle. NULL is a no-op. */
void lvjb_thread_join(lvjb_thread *t);

/* --- mutex (non-recursive) --------------------------------------------------- */

typedef struct lvjb_mutex lvjb_mutex;        /* opaque */

/** NULL on allocation failure. */
lvjb_mutex *lvjb_mutex_create(void);
void lvjb_mutex_destroy(lvjb_mutex *m);
void lvjb_mutex_lock(lvjb_mutex *m);
void lvjb_mutex_unlock(lvjb_mutex *m);

/* --- condition variable ------------------------------------------------------ */

typedef struct lvjb_cond lvjb_cond;          /* opaque */

/** NULL on allocation failure. */
lvjb_cond *lvjb_cond_create(void);
void lvjb_cond_destroy(lvjb_cond *c);
void lvjb_cond_signal(lvjb_cond *c);
void lvjb_cond_broadcast(lvjb_cond *c);
/** Wait on c while releasing m, for at most timeout_ms. Returns true on
 *  signal/spurious wakeup, false on timeout. Caller must hold m. */
bool lvjb_cond_timedwait(lvjb_cond *c, lvjb_mutex *m, uint32_t timeout_ms);

/* --- counting semaphore ------------------------------------------------------ */

typedef struct lvjb_sem lvjb_sem;            /* opaque */

/** NULL on allocation failure. */
lvjb_sem *lvjb_sem_create(unsigned initial);
void lvjb_sem_destroy(lvjb_sem *s);
void lvjb_sem_post(lvjb_sem *s);
void lvjb_sem_wait(lvjb_sem *s);

/* --- time -------------------------------------------------------------------- */

/** Sleep the calling thread for at least ms milliseconds. */
void     lvjb_os_sleep_ms(uint32_t ms);
/** Monotonic milliseconds (wraps at 2^32; usable as an LVGL tick source). */
uint32_t lvjb_os_tick_ms(void);
/** Monotonic nanoseconds (high-resolution profiling timer). */
uint64_t lvjb_os_now_ns(void);
/** Process CPU time (user + kernel) in nanoseconds, monotonic. */
uint64_t lvjb_os_cpu_ns(void);

/* --- 32-bit atomics ---------------------------------------------------------
 * Every operation is sequentially consistent (a superset of the
 * acquire/release ordering the SPSC ring needs). The storage is a plain
 * aligned word that ONLY these functions may touch. */

typedef struct { volatile uint32_t v; } lvjb_atomic_u32;

void     lvjb_atomic_init(lvjb_atomic_u32 *a, uint32_t v);   /* not concurrent */
uint32_t lvjb_atomic_load(const lvjb_atomic_u32 *a);
void     lvjb_atomic_store(lvjb_atomic_u32 *a, uint32_t v);
/** Returns the PREVIOUS value. */
uint32_t lvjb_atomic_fetch_add(lvjb_atomic_u32 *a, uint32_t delta);
/** Returns the PREVIOUS value. */
uint32_t lvjb_atomic_exchange(lvjb_atomic_u32 *a, uint32_t v);

#ifdef __cplusplus
}
#endif
#endif /* LVJB_OS_H */
