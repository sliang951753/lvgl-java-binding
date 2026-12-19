/**
 * @file lvjb_native.c
 * @brief Shared-library entry placeholder. JNI bridge lands in M3; for now
 *        exposes the core through lvjb_port/lvjb_core headers.
 */
#include "lvjb/lvjb_core.h"
#include "lvjb/lvjb_port.h"

int lvjb_native_version(void) { return 1; }