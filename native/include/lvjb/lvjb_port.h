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

#ifdef __cplusplus
}
#endif
#endif /* LVJB_PORT_H */