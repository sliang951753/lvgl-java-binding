/**
 * @file lvjb_os_posix.c
 * @brief lvjb_os.h for POSIX systems (Linux, Android/Termux, macOS, BSD).
 *        pthreads + CLOCK_MONOTONIC + GCC/Clang __atomic builtins.
 *
 * The semaphore is built on mutex+condvar instead of sem_init(): unnamed
 * POSIX semaphores are not implemented on macOS.
 */
#include "lvjb/lvjb_os.h"

#include <errno.h>
#include <pthread.h>
#include <stdlib.h>
#include <time.h>

/* --- threads ----------------------------------------------------------------- */

struct lvjb_thread {
    pthread_t tid;
    lvjb_thread_fn fn;
    void *arg;
};

static void *thread_tramp(void *p)
{
    struct lvjb_thread *t = p;
    t->fn(t->arg);
    return NULL;
}

int lvjb_thread_create(lvjb_thread **out, lvjb_thread_fn fn, void *arg)
{
    if (!out || !fn) return -1;
    struct lvjb_thread *t = malloc(sizeof *t);
    if (!t) return -1;
    t->fn = fn;
    t->arg = arg;
    if (pthread_create(&t->tid, NULL, thread_tramp, t) != 0) {
        free(t);
        return -1;
    }
    *out = t;
    return 0;
}

void lvjb_thread_join(lvjb_thread *t)
{
    if (!t) return;
    pthread_join(t->tid, NULL);
    free(t);
}

/* --- mutex ------------------------------------------------------------------- */

struct lvjb_mutex { pthread_mutex_t m; };

lvjb_mutex *lvjb_mutex_create(void)
{
    struct lvjb_mutex *m = malloc(sizeof *m);
    if (!m) return NULL;
    if (pthread_mutex_init(&m->m, NULL) != 0) { free(m); return NULL; }
    return m;
}

void lvjb_mutex_destroy(lvjb_mutex *m)
{
    if (!m) return;
    pthread_mutex_destroy(&m->m);
    free(m);
}

void lvjb_mutex_lock(lvjb_mutex *m)   { pthread_mutex_lock(&m->m); }
void lvjb_mutex_unlock(lvjb_mutex *m) { pthread_mutex_unlock(&m->m); }

/* --- condition variable ------------------------------------------------------ */

struct lvjb_cond { pthread_cond_t c; };

lvjb_cond *lvjb_cond_create(void)
{
    struct lvjb_cond *c = malloc(sizeof *c);
    if (!c) return NULL;
    if (pthread_cond_init(&c->c, NULL) != 0) { free(c); return NULL; }
    return c;
}

void lvjb_cond_destroy(lvjb_cond *c)
{
    if (!c) return;
    pthread_cond_destroy(&c->c);
    free(c);
}

void lvjb_cond_signal(lvjb_cond *c)    { pthread_cond_signal(&c->c); }
void lvjb_cond_broadcast(lvjb_cond *c) { pthread_cond_broadcast(&c->c); }

bool lvjb_cond_timedwait(lvjb_cond *c, lvjb_mutex *m, uint32_t timeout_ms)
{
    struct timespec ts;
    clock_gettime(CLOCK_REALTIME, &ts);
    ts.tv_sec += (time_t)(timeout_ms / 1000u);
    ts.tv_nsec += (long)(timeout_ms % 1000u) * 1000000L;
    if (ts.tv_nsec >= 1000000000L) { ts.tv_sec++; ts.tv_nsec -= 1000000000L; }
    return pthread_cond_timedwait(&c->c, &m->m, &ts) != ETIMEDOUT;
}

/* --- semaphore --------------------------------------------------------------- */

struct lvjb_sem {
    pthread_mutex_t m;
    pthread_cond_t c;
    unsigned count;
};

lvjb_sem *lvjb_sem_create(unsigned initial)
{
    struct lvjb_sem *s = malloc(sizeof *s);
    if (!s) return NULL;
    if (pthread_mutex_init(&s->m, NULL) != 0) { free(s); return NULL; }
    if (pthread_cond_init(&s->c, NULL) != 0) {
        pthread_mutex_destroy(&s->m);
        free(s);
        return NULL;
    }
    s->count = initial;
    return s;
}

void lvjb_sem_destroy(lvjb_sem *s)
{
    if (!s) return;
    pthread_cond_destroy(&s->c);
    pthread_mutex_destroy(&s->m);
    free(s);
}

void lvjb_sem_post(lvjb_sem *s)
{
    pthread_mutex_lock(&s->m);
    s->count++;
    pthread_cond_signal(&s->c);
    pthread_mutex_unlock(&s->m);
}

void lvjb_sem_wait(lvjb_sem *s)
{
    pthread_mutex_lock(&s->m);
    while (s->count == 0) pthread_cond_wait(&s->c, &s->m);
    s->count--;
    pthread_mutex_unlock(&s->m);
}

/* --- time -------------------------------------------------------------------- */

void lvjb_os_sleep_ms(uint32_t ms)
{
    struct timespec ts = { (time_t)(ms / 1000u), (long)(ms % 1000u) * 1000000L };
    while (nanosleep(&ts, &ts) != 0 && errno == EINTR) { /* resume */ }
}

uint32_t lvjb_os_tick_ms(void)
{
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (uint32_t)((uint64_t)ts.tv_sec * 1000u + (uint64_t)ts.tv_nsec / 1000000u);
}

uint64_t lvjb_os_now_ns(void)
{
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (uint64_t)ts.tv_sec * 1000000000ULL + (uint64_t)ts.tv_nsec;
}

uint64_t lvjb_os_cpu_ns(void)
{
    struct timespec ts;
    if (clock_gettime(CLOCK_PROCESS_CPUTIME_ID, &ts) != 0) return 0;
    return (uint64_t)ts.tv_sec * 1000000000ULL + (uint64_t)ts.tv_nsec;
}

/* --- atomics ----------------------------------------------------------------- */

void lvjb_atomic_init(lvjb_atomic_u32 *a, uint32_t v)
{
    __atomic_store_n(&a->v, v, __ATOMIC_RELAXED);
}

uint32_t lvjb_atomic_load(const lvjb_atomic_u32 *a)
{
    return __atomic_load_n(&a->v, __ATOMIC_SEQ_CST);
}

void lvjb_atomic_store(lvjb_atomic_u32 *a, uint32_t v)
{
    __atomic_store_n(&a->v, v, __ATOMIC_SEQ_CST);
}

uint32_t lvjb_atomic_fetch_add(lvjb_atomic_u32 *a, uint32_t delta)
{
    return __atomic_fetch_add(&a->v, delta, __ATOMIC_SEQ_CST);
}

uint32_t lvjb_atomic_exchange(lvjb_atomic_u32 *a, uint32_t v)
{
    return __atomic_exchange_n(&a->v, v, __ATOMIC_SEQ_CST);
}
