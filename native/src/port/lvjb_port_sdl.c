/**
 * @file lvjb_port_sdl.c
 * @brief SDL backend skeleton (M2). Smoke-test target only (Termux:X11);
 *        real validation happens on aarch64 EGL/GLES.
 */
#include "lvjb/lvjb_port.h"

static int sdl_init(const lvjb_port_cfg *cfg) { (void)cfg; return -1; /* TODO M2 */ }
static void sdl_run(void) { /* TODO M2 */ }
static void sdl_deinit(void) { }

static const lvjb_port port_sdl = { sdl_init, sdl_run, sdl_deinit };

const lvjb_port *lvjb_port_get(void) { return &port_sdl; }