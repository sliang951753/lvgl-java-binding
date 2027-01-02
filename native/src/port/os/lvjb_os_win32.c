/**
 * @file lvjb_os_win32.c
 * @brief lvjb_os.h for Windows (MSVC, clang-cl, MinGW-w64).
 *        _beginthreadex + SRWLOCK/CONDITION_VARIABLE + QPC + Interlocked*.
 */
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#include <windows.h>
#include <process.h>
#include <stdlib.h>

#include "lvjb/lvjb_os.h"

/* --- threads ----------------------------------------------------------------- */

struct lvjb_thread {
    HANDLE h;
    lvjb_thread_fn fn;
    void *arg;
};

static unsigned __stdcall thread_tramp(void *p)
{
    struct lvjb_thread *t = p;
    t->fn(t->arg);
    return 0;
}

int lvjb_thread_create(lvjb_thread **out, lvjb_thread_fn fn, void *arg)
{
    if (!out || !fn) return -1;
    struct lvjb_thread *t = malloc(sizeof *t);
    if (!t) return -1;
    t->fn = fn;
    t->arg = arg;
    /* _beginthreadex (not CreateThread): initializes the CRT per-thread
     * state used by malloc/printf/errno on the render thread. */
    t->h = (HANDLE)_beginthreadex(NULL, 0, thread_tramp, t, 0, NULL);
    if (!t->h) { free(t); return -1; }
    *out = t;
    return 0;
}

void lvjb_thread_join(lvjb_thread *t)
{
    if (!t) return;
    WaitForSingleObject(t->h, INFINITE);
    CloseHandle(t->h);
    free(t);
}

/* --- mutex ------------------------------------------------------------------- */

struct lvjb_mutex { SRWLOCK lock; };

lvjb_mutex *lvjb_mutex_create(void)
{
    struct lvjb_mutex *m = malloc(sizeof *m);
    if (!m) return NULL;
    InitializeSRWLock(&m->lock);
    return m;
}

void lvjb_mutex_destroy(lvjb_mutex *m) { free(m); /* SRWLOCK needs no teardown */ }
void lvjb_mutex_lock(lvjb_mutex *m)    { AcquireSRWLockExclusive(&m->lock); }
void lvjb_mutex_unlock(lvjb_mutex *m)  { ReleaseSRWLockExclusive(&m->lock); }

/* --- condition variable ------------------------------------------------------ */

struct lvjb_cond { CONDITION_VARIABLE cv; };

lvjb_cond *lvjb_cond_create(void)
{
    struct lvjb_cond *c = malloc(sizeof *c);
    if (!c) return NULL;
    InitializeConditionVariable(&c->cv);
    return c;
}

void lvjb_cond_destroy(lvjb_cond *c)   { free(c); }
void lvjb_cond_signal(lvjb_cond *c)    { WakeConditionVariable(&c->cv); }
void lvjb_cond_broadcast(lvjb_cond *c) { WakeAllConditionVariable(&c->cv); }

bool lvjb_cond_timedwait(lvjb_cond *c, lvjb_mutex *m, uint32_t timeout_ms)
{
    if (SleepConditionVariableSRW(&c->cv, &m->lock, timeout_ms, 0))
        return true;
    return GetLastError() != ERROR_TIMEOUT;
}

/* --- semaphore --------------------------------------------------------------- */

struct lvjb_sem {
    SRWLOCK lock;
    CONDITION_VARIABLE cv;
    unsigned count;
};

lvjb_sem *lvjb_sem_create(unsigned initial)
{
    struct lvjb_sem *s = malloc(sizeof *s);
    if (!s) return NULL;
    InitializeSRWLock(&s->lock);
    InitializeConditionVariable(&s->cv);
    s->count = initial;
    return s;
}

void lvjb_sem_destroy(lvjb_sem *s) { free(s); }

void lvjb_sem_post(lvjb_sem *s)
{
    AcquireSRWLockExclusive(&s->lock);
    s->count++;
    ReleaseSRWLockExclusive(&s->lock);
    WakeConditionVariable(&s->cv);
}

void lvjb_sem_wait(lvjb_sem *s)
{
    AcquireSRWLockExclusive(&s->lock);
    while (s->count == 0)
        SleepConditionVariableSRW(&s->cv, &s->lock, INFINITE, 0);
    s->count--;
    ReleaseSRWLockExclusive(&s->lock);
}

/* --- time -------------------------------------------------------------------- */

void lvjb_os_sleep_ms(uint32_t ms)
{
    /* Sleep() granularity is the system timer period (often 15.6 ms). A
     * high-resolution waitable timer (Win10 1803+) gives ~1 ms; fall back
     * to Sleep() where it is unavailable. */
#ifdef CREATE_WAITABLE_TIMER_HIGH_RESOLUTION
    HANDLE t = CreateWaitableTimerExW(NULL, NULL,
                                      CREATE_WAITABLE_TIMER_HIGH_RESOLUTION,
                                      TIMER_ALL_ACCESS);
    if (t) {
        LARGE_INTEGER due;
        due.QuadPart = -(LONGLONG)ms * 10000;   /* relative, 100 ns units */
        if (SetWaitableTimer(t, &due, 0, NULL, NULL, FALSE))
            WaitForSingleObject(t, INFINITE);
        else
            Sleep(ms);
        CloseHandle(t);
        return;
    }
#endif
    Sleep(ms);
}

uint32_t lvjb_os_tick_ms(void)
{
    static LARGE_INTEGER freq;   /* benign race: every writer stores the same value */
    LARGE_INTEGER now;
    if (freq.QuadPart == 0 && !QueryPerformanceFrequency(&freq))
        return (uint32_t)GetTickCount64();
    QueryPerformanceCounter(&now);
    return (uint32_t)((uint64_t)now.QuadPart * 1000u / (uint64_t)freq.QuadPart);
}

uint64_t lvjb_os_now_ns(void)
{
    static LARGE_INTEGER freq;
    LARGE_INTEGER now;
    if (freq.QuadPart == 0 && !QueryPerformanceFrequency(&freq))
        return (uint64_t)GetTickCount64() * 1000000ULL;
    QueryPerformanceCounter(&now);
    uint64_t q = (uint64_t)now.QuadPart;
    uint64_t f = (uint64_t)freq.QuadPart;
    return (q / f) * 1000000000ULL + ((q % f) * 1000000000ULL) / f;
}

uint64_t lvjb_os_cpu_ns(void)
{
    FILETIME ct, et, kt, ut;
    if (!GetProcessTimes(GetCurrentProcess(), &ct, &et, &kt, &ut)) return 0;
    ULARGE_INTEGER k, u;
    k.LowPart = kt.dwLowDateTime; k.HighPart = kt.dwHighDateTime;
    u.LowPart = ut.dwLowDateTime; u.HighPart = ut.dwHighDateTime;
    return (k.QuadPart + u.QuadPart) * 100ULL;
}

/* --- atomics -----------------------------------------------------------------
 * Interlocked* are full barriers on every Windows architecture (x86, x64,
 * ARM64), which satisfies the seq_cst contract of lvjb_os.h. */

#define AS_LONG(a) ((volatile LONG *)&(a)->v)

void lvjb_atomic_init(lvjb_atomic_u32 *a, uint32_t v) { a->v = v; }

uint32_t lvjb_atomic_load(const lvjb_atomic_u32 *a)
{
    /* CAS(0 -> 0) is a full-barrier read that never changes the value */
    return (uint32_t)InterlockedCompareExchange((volatile LONG *)&a->v, 0, 0);
}

void lvjb_atomic_store(lvjb_atomic_u32 *a, uint32_t v)
{
    InterlockedExchange(AS_LONG(a), (LONG)v);
}

uint32_t lvjb_atomic_fetch_add(lvjb_atomic_u32 *a, uint32_t delta)
{
    return (uint32_t)InterlockedExchangeAdd(AS_LONG(a), (LONG)delta);
}

uint32_t lvjb_atomic_exchange(lvjb_atomic_u32 *a, uint32_t v)
{
    return (uint32_t)InterlockedExchange(AS_LONG(a), (LONG)v);
}
