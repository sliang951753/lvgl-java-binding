/**
 * @file lvjb_port.h
 * @brief Platform port contract. ALL platform-specific code implements this
 *        interface inside native/src/port/. Java never sees any of it.
 */
#ifndef LVJB_PORT_H
#define LVJB_PORT_H

#ifdef __cplusplus
extern "C" {
#endif

typedef struct {
    int width;
    int height;
    const char *title;
} lvjb_port_cfg;

typedef struct lvjb_port {
    /** Initialize display, input and tick source. 0 on success. */
    int  (*init)(const lvjb_port_cfg *cfg);
    /** Run the render loop (owns threading model). Returns on shutdown. */
    void (*run)(void);
    /** Tear down. */
    void (*deinit)(void);
} lvjb_port;

/** Provided by the selected backend (link-time selection). */
const lvjb_port *lvjb_port_get(void);

/** Plan Item 5: set OS pointer cursor shape on hover (0=default, 1=pointer,
 *  2=text, 3=move, 4=ew-resize, 5=ns-resize, 6=crosshair, 7=not-allowed).
 *  No-op on headless/non-mouse ports. */
void lvjb_port_set_cursor(int shape);

/* Headless-port test hook (D1c): observe flush areas for partial-redraw
 * assertions. Coordinates passed as plain ints (lv_area_t is anonymous,
 * cannot be forward-declared here). Only linked with the headless port. */
typedef void (*lvjb_flush_probe)(int x1, int y1, int x2, int y2);
void lvjb_port_headless_set_flush_probe(lvjb_flush_probe cb);

/* Headless-port test hook (D1d): read a pixel of the composed frame
 * (ARGB8888) for clip/mask assertions. 0 on success, -1 out of bounds.
 * Test-only — the binding never reads pixels back. */
int lvjb_port_headless_get_pixel(int x, int y, unsigned int *argb);

/* Benchmark hook: dump the composed headless frame to a binary P6 PPM.
 * 0 on success, -1 if no display/buffer or file open failed. */
int lvjb_port_headless_dump_ppm(const char *path);

#ifdef __cplusplus
}
#endif
#endif /* LVJB_PORT_H */