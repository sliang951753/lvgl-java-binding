/**
 * @file lvjb_anim.c
 * @brief A1': declarative animation engine (docs/plan-animation.md).
 *
 * State-driven contract:
 *  - TRANSITION policies are persistent per-node state. When the applier
 *    sees an UPDATE for a whitelisted prop WITH a policy, it calls
 *    lvjb_anim_start_transition(current -> target). The Java store keeps
 *    the TARGET; the screen converges. No "start" commands on the wire.
 *  - ANIM_TIMELINE is content (keyframe blob -> lv_anim_timeline).
 *    ANIM_PLAY is playback STATE, ANIM_SEEK a scrub position.
 *  - Lifecycle (READY/CANCEL) is emitted into the existing SPSC ring as
 *    REC_ANIM records, gated by the node's EventMask bits — polling
 *    downstream, zero upcalls.
 *
 * PUBLIC-API ONLY: lv_anim_* / lv_anim_timeline_* / style getters.
 *
 * Animation identity: lv_anim var = lv_obj_t*, exec_cb = one static
 * trampoline PER PROP. LVGL's remove_concurrent_anims keys on
 * (var, exec_cb), so per-prop callbacks give per-prop retarget semantics
 * for free. Timeline entries reuse the same trampolines but run INSIDE
 * lv_anim_timeline (copies of the descriptors, driven by the timeline's
 * own anim) — a transition cancel for prop P therefore never touches a
 * timeline entry animating P. Before destroying a timeline we
 * lv_anim_delete(obj, NULL) to drop the driver + any spawned anims.
 *
 * Color transitions interpolate per channel INCLUDING alpha: the anim
 * runs 0..255 progress and a custom exec mixes stashed endpoints
 * (exec_mix_color). Endpoints live in the per-(node,prop) ctx slot.
 */
#include "lvjb/lvjb_anim.h"
#include "lvjb/lvjb_batch.h"
#include "lvjb/lvjb_bridge.h"
#include "lvjb/lvjb_display.h"
#include "lvjb/lvjb_events.h"
#include "lvjb/lvjb_registry.h"
#include "lvjb/lvjb_widget.h"

#include <stdlib.h>
#include <string.h>

/* --- animatable prop whitelist (v1, append-only) --------------------------- */

/* forward decls: exec_mix_* wrappers are defined after the ctx table */
static bool start_transition_full(lv_obj_t *obj, uint32_t node_id,
                                  uint16_t prop, int32_t target,
                                  uint8_t curve, uint32_t dur_ms,
                                  uint32_t delay_ms, uint32_t rev_ms,
                                  uint32_t repeat);
static bool lvjb_anim_transition_full_get(uint32_t node_id, uint16_t prop,
                              uint8_t *curve, uint32_t *dur_ms,
                              uint32_t *delay_ms, uint32_t *rev_ms,
                              uint32_t *repeat);
static void exec_mix_bg(void *var, int32_t v);
static void exec_mix_text(void *var, int32_t v);
static void exec_mix_border(void *var, int32_t v);
static void exec_mix_led(void *var, int32_t v);

#define ANIM_PROP_MAX LVJB_PROP_TRANSFORM_SCALE_Y    /* 165 (sparse table) */

static void exec_x(void *var, int32_t v)      { lv_obj_set_x((lv_obj_t *)var, v); }
static void exec_y(void *var, int32_t v)      { lv_obj_set_y((lv_obj_t *)var, v); }
static void exec_translate_x(void *var, int32_t v)
{
    lv_obj_set_style_translate_x((lv_obj_t *)var, v, LV_PART_MAIN);
}
static void exec_translate_y(void *var, int32_t v)
{
    lv_obj_set_style_translate_y((lv_obj_t *)var, v, LV_PART_MAIN);
}
static void exec_transform_rotation(void *var, int32_t v)
{
    lv_obj_set_style_transform_rotation((lv_obj_t *)var, v, LV_PART_MAIN);
}
static void exec_transform_scale_x(void *var, int32_t v)
{
    lv_obj_set_style_transform_scale_x((lv_obj_t *)var, v, LV_PART_MAIN);
}
static void exec_transform_scale_y(void *var, int32_t v)
{
    lv_obj_set_style_transform_scale_y((lv_obj_t *)var, v, LV_PART_MAIN);
}
static void exec_width(void *var, int32_t v)  { lv_obj_set_width((lv_obj_t *)var, v); }
static void exec_height(void *var, int32_t v) { lv_obj_set_height((lv_obj_t *)var, v); }
static void exec_opa(void *var, int32_t v)
{
    lv_obj_set_style_opa((lv_obj_t *)var, (lv_opa_t)v, LV_PART_MAIN);
}
static void exec_radius(void *var, int32_t v)
{
    lv_obj_set_style_radius((lv_obj_t *)var, v, LV_PART_MAIN);
}
static void exec_border_width(void *var, int32_t v)
{
    lv_obj_set_style_border_width((lv_obj_t *)var, v, LV_PART_MAIN);
}
static void exec_pad_all(void *var, int32_t v)
{
    lv_obj_set_style_pad_all((lv_obj_t *)var, v, LV_PART_MAIN);
}

/* colors: v = packed ARGB applied directly (timeline keyframes carry full
 * ARGB endpoints; transitions use exec_mix_color progress mixing instead) */
static lv_color_t argb_rgb(uint32_t argb)
{
    return lv_color_make((argb >> 16) & 0xFF, (argb >> 8) & 0xFF, argb & 0xFF);
}
static void exec_bg_color(void *var, int32_t v)
{
    lv_obj_t *o = (lv_obj_t *)var;
    lv_obj_set_style_bg_color(o, argb_rgb((uint32_t)v), LV_PART_MAIN);
    lv_obj_set_style_bg_opa(o, (lv_opa_t)((uint32_t)v >> 24), LV_PART_MAIN);
}
static void exec_text_color(void *var, int32_t v)
{
    lv_obj_set_style_text_color((lv_obj_t *)var, argb_rgb((uint32_t)v), LV_PART_MAIN);
}
static void exec_border_color(void *var, int32_t v)
{
    lv_obj_t *o = (lv_obj_t *)var;
    lv_obj_set_style_border_color(o, argb_rgb((uint32_t)v), LV_PART_MAIN);
    lv_obj_set_style_border_opa(o, (lv_opa_t)((uint32_t)v >> 24), LV_PART_MAIN);
}
static void exec_led_color(void *var, int32_t v)
{
    lv_led_set_color((lv_obj_t *)var, argb_rgb((uint32_t)v));
}

/* W5d: gauge animation props. Angles are 0.1-degree ints on the anim
 * domain (F32 wire values are cast by lvjb_anim_apply_prop); exec keeps
 * the OTHER endpoint so single-prop anims compose like the plain setter. */
static void exec_arc_start(void *var, int32_t v)
{
    lv_obj_t *o = (lv_obj_t *)var;
    if (lv_obj_has_class(o, &lv_arc_class))
        lv_arc_set_angles(o, (lv_value_precise_t)v, lv_arc_get_angle_end(o));
}
static void exec_arc_end(void *var, int32_t v)
{
    lv_obj_t *o = (lv_obj_t *)var;
    if (lv_obj_has_class(o, &lv_arc_class))
        lv_arc_set_angles(o, lv_arc_get_angle_start(o), (lv_value_precise_t)v);
}
static void exec_needle_value(void *var, int32_t v)
{
    lv_obj_t *o = (lv_obj_t *)var;
    if (!lv_obj_has_class(o, &lv_scale_class)) return;
    uint32_t id = lvjb_registry_id_of(o);
    if (!lvjb_display_scale_line_needle_value(o, id, v))
        lvjb_display_scale_needle_value(o, id, v);
}

/* widget-specific setters; class-guarded inside (safe on any obj) */
static void exec_value(void *var, int32_t v)
{
    lv_obj_t *o = (lv_obj_t *)var;
    if (lv_obj_has_class(o, &lv_slider_class))       lv_slider_set_value(o, v, LV_ANIM_OFF);
    else if (lv_obj_has_class(o, &lv_bar_class))     lv_bar_set_value(o, v, LV_ANIM_OFF);
    else if (lv_obj_has_class(o, &lv_arc_class))     lv_arc_set_value(o, v);
    else if (lv_obj_has_class(o, &lv_spinbox_class)) lv_spinbox_set_value(o, v);
}
static void exec_img_angle(void *var, int32_t v)
{
    lv_obj_t *o = (lv_obj_t *)var;
    if (lv_obj_has_class(o, &lv_image_class)) lv_image_set_rotation(o, v);
}
static void exec_img_zoom(void *var, int32_t v)
{
    lv_obj_t *o = (lv_obj_t *)var;
    if (lv_obj_has_class(o, &lv_image_class)) lv_image_set_scale(o, (uint32_t)v);
}
static void exec_brightness(void *var, int32_t v)
{
    lv_obj_t *o = (lv_obj_t *)var;
    if (lv_obj_has_class(o, &lv_led_class)) lv_led_set_brightness(o, (uint8_t)v);
}

static const struct {
    lv_anim_exec_xcb_t exec;       /* immediate apply (also timeline entries) */
    lv_anim_exec_xcb_t trans_exec; /* transition exec (color = progress mixer) */
    bool is_color;
} g_anim_props[ANIM_PROP_MAX + 1] = {
    [LVJB_PROP_X]            = { exec_x,            exec_x,            false },
    [LVJB_PROP_Y]            = { exec_y,            exec_y,            false },
    [LVJB_PROP_WIDTH]        = { exec_width,        exec_width,        false },
    [LVJB_PROP_HEIGHT]       = { exec_height,       exec_height,       false },
    [LVJB_PROP_VALUE]        = { exec_value,        exec_value,        false },
    [LVJB_PROP_BG_COLOR]     = { exec_bg_color,     exec_mix_bg,       true  },
    [LVJB_PROP_TEXT_COLOR]   = { exec_text_color,   exec_mix_text,     true  },
    [LVJB_PROP_RADIUS]       = { exec_radius,       exec_radius,       false },
    [LVJB_PROP_BORDER_WIDTH] = { exec_border_width, exec_border_width, false },
    [LVJB_PROP_BORDER_COLOR] = { exec_border_color, exec_mix_border,   true  },
    [LVJB_PROP_PAD_ALL]      = { exec_pad_all,      exec_pad_all,      false },
    [LVJB_PROP_OPA]          = { exec_opa,          exec_opa,          false },
    [LVJB_PROP_IMG_ANGLE]    = { exec_img_angle,    exec_img_angle,    false },
    [LVJB_PROP_IMG_ZOOM]     = { exec_img_zoom,     exec_img_zoom,     false },
    [LVJB_PROP_BRIGHTNESS]   = { exec_brightness,    exec_brightness,    false },
    [LVJB_PROP_LED_COLOR]    = { exec_led_color,     exec_mix_led,       true  },
    /* W5d: gauge props (sparse tail) */
    [LVJB_PROP_ARC_ANGLE_START]   = { exec_arc_start,     exec_arc_start,     false },
    [LVJB_PROP_ARC_ANGLE_END]     = { exec_arc_end,       exec_arc_end,       false },
    [LVJB_PROP_SCALE_NEEDLE_VALUE]= { exec_needle_value,  exec_needle_value,  false },
    /* Phase 1: visual offsets & widget transforms */
    [LVJB_PROP_TRANSLATE_X]        = { exec_translate_x,        exec_translate_x,        false },
    [LVJB_PROP_TRANSLATE_Y]        = { exec_translate_y,        exec_translate_y,        false },
    [LVJB_PROP_TRANSFORM_ROTATION] = { exec_transform_rotation, exec_transform_rotation, false },
    [LVJB_PROP_TRANSFORM_SCALE_X]  = { exec_transform_scale_x,  exec_transform_scale_x,  false },
    [LVJB_PROP_TRANSFORM_SCALE_Y]  = { exec_transform_scale_y,  exec_transform_scale_y,  false },
};

bool lvjb_anim_prop_animatable(uint16_t prop)
{
    return prop <= ANIM_PROP_MAX && g_anim_props[prop].exec != NULL;
}

void lvjb_anim_exec(uint16_t prop, lv_obj_t *obj, int32_t v)
{
    if (lvjb_anim_prop_animatable(prop)) g_anim_props[prop].exec(obj, v);
}

/* --- curve table (binding ids 0..6; stable across LVGL upgrades) ----------- */

static lv_anim_path_cb_t curve_path(uint8_t curve)
{
    switch (curve) {
        case 0: return lv_anim_path_linear;
        case 1: return lv_anim_path_ease_in;
        case 2: return lv_anim_path_ease_out;
        case 3: return lv_anim_path_ease_in_out;
        case 4: return lv_anim_path_overshoot;
        case 5: return lv_anim_path_bounce;
        case 6: return lv_anim_path_step;
        default: return NULL;
    }
}
#define CURVE_MAX 6

/* --- current-value readers -------------------------------------------------- */

static uint32_t pack_argb(lv_color_t c, uint8_t alpha)
{
    return ((uint32_t)alpha << 24) | ((uint32_t)c.red << 16)
         | ((uint32_t)c.green << 8) | c.blue;
}

bool lvjb_anim_current_value(lv_obj_t *obj, uint16_t prop, int32_t *out)
{
    if (!obj || !lvjb_anim_prop_animatable(prop)) return false;
    switch (prop) {
        /* style x/y = the SET value (relative to align), matching what
         * lv_obj_set_x wrote — NOT the aligned absolute coordinate. */
        case LVJB_PROP_X:      *out = lv_obj_get_style_x(obj, LV_PART_MAIN); return true;
        case LVJB_PROP_Y:      *out = lv_obj_get_style_y(obj, LV_PART_MAIN); return true;
        case LVJB_PROP_WIDTH:  *out = lv_obj_get_width(obj); return true;
        case LVJB_PROP_HEIGHT: *out = lv_obj_get_height(obj); return true;
        case LVJB_PROP_OPA:    *out = lv_obj_get_style_opa(obj, LV_PART_MAIN); return true;
        case LVJB_PROP_RADIUS: *out = lv_obj_get_style_radius(obj, LV_PART_MAIN); return true;
        case LVJB_PROP_BORDER_WIDTH:
            *out = lv_obj_get_style_border_width(obj, LV_PART_MAIN); return true;
        case LVJB_PROP_PAD_ALL:
            *out = lv_obj_get_style_pad_top(obj, LV_PART_MAIN); return true;
        case LVJB_PROP_BG_COLOR:
            *out = (int32_t)pack_argb(lv_obj_get_style_bg_color(obj, LV_PART_MAIN),
                                      lv_obj_get_style_bg_opa(obj, LV_PART_MAIN));
            return true;
        case LVJB_PROP_TEXT_COLOR:
            *out = (int32_t)pack_argb(lv_obj_get_style_text_color(obj, LV_PART_MAIN), 0xFF);
            return true;
        case LVJB_PROP_BORDER_COLOR:
            *out = (int32_t)pack_argb(lv_obj_get_style_border_color(obj, LV_PART_MAIN),
                                      lv_obj_get_style_border_opa(obj, LV_PART_MAIN));
            return true;
        case LVJB_PROP_VALUE:
            if (lv_obj_has_class(obj, &lv_slider_class))  { *out = lv_slider_get_value(obj); return true; }
            if (lv_obj_has_class(obj, &lv_bar_class))     { *out = lv_bar_get_value(obj); return true; }
            if (lv_obj_has_class(obj, &lv_arc_class))     { *out = lv_arc_get_value(obj); return true; }
            if (lv_obj_has_class(obj, &lv_spinbox_class)) { *out = lv_spinbox_get_value(obj); return true; }
            return false;
        case LVJB_PROP_IMG_ANGLE:
            if (!lv_obj_has_class(obj, &lv_image_class)) return false;
            *out = lv_image_get_rotation(obj); return true;
        case LVJB_PROP_IMG_ZOOM:
            if (!lv_obj_has_class(obj, &lv_image_class)) return false;
            *out = lv_image_get_scale(obj); return true;
        case LVJB_PROP_BRIGHTNESS:
            if (!lv_obj_has_class(obj, &lv_led_class)) return false;
            *out = lv_led_get_brightness(obj); return true;
        case LVJB_PROP_LED_COLOR:
            if (!lv_obj_has_class(obj, &lv_led_class)) return false;
            *out = (int32_t)pack_argb(lv_led_get_color(obj), 0xFF);
            return true;
        /* W5d: gauge props. Angles read back in the same int domain the
         * exec writes (lv_value_precise_t = float when LV_USE_FLOAT). */
        case LVJB_PROP_ARC_ANGLE_START:
            if (!lv_obj_has_class(obj, &lv_arc_class)) return false;
            *out = (int32_t)lv_arc_get_angle_start(obj); return true;
        case LVJB_PROP_ARC_ANGLE_END:
            if (!lv_obj_has_class(obj, &lv_arc_class)) return false;
            *out = (int32_t)lv_arc_get_angle_end(obj); return true;
        case LVJB_PROP_SCALE_NEEDLE_VALUE:
            /* no public needle-value getter; the Java store's last target
             * is the truth. Report it via the registry-side last value. */
            return lvjb_display_scale_last_needle_value(
                    lvjb_registry_id_of(obj), out);
        case LVJB_PROP_TRANSLATE_X:
            *out = lv_obj_get_style_translate_x(obj, LV_PART_MAIN); return true;
        case LVJB_PROP_TRANSLATE_Y:
            *out = lv_obj_get_style_translate_y(obj, LV_PART_MAIN); return true;
        case LVJB_PROP_TRANSFORM_ROTATION:
            *out = lv_obj_get_style_transform_rotation(obj, LV_PART_MAIN); return true;
        case LVJB_PROP_TRANSFORM_SCALE_X:
            *out = lv_obj_get_style_transform_scale_x(obj, LV_PART_MAIN); return true;
        case LVJB_PROP_TRANSFORM_SCALE_Y:
            *out = lv_obj_get_style_transform_scale_y(obj, LV_PART_MAIN); return true;
        default: return false;
    }
}

/* --- lifecycle records (existing ring, mask-gated) -------------------------- */

/* Echo suppression applies to INPUT/VALUE echoes only. Anim lifecycle is
 * binding-synthetic: a CANCEL emitted while applying the retarget UPDATE
 * is exactly what the Java listener must see, so these records bypass
 * g_suppress_depth by design. */
static void emit_anim(uint32_t node_id, uint16_t prop, uint16_t ev)
{
    lv_obj_t *obj = lvjb_registry_get(node_id);
    if (!obj) return;
    uint32_t mask = lvjb_events_mask_of(obj);
    uint32_t bit = (ev == LVJB_ANIM_EV_READY) ? LVJB_EV_ANIM_READY : LVJB_EV_ANIM_CANCEL;
    if (!(mask & bit)) return;
    lvjb_event_rec rec;
    memset(&rec, 0, sizeof rec);
    rec.record_type = LVJB_REC_ANIM;
    rec.event_code = ev;
    rec.node_id = node_id;
    rec.payload0 = prop;               /* 0 for timeline */
    rec.timestamp_ms = lv_tick_get();
    lvjb_bridge_emit_event(&rec, false);
}

/* --- per-(node,prop) transition ctx ------------------------------------------ */

typedef struct {
    uint32_t node_id;                  /* 0 = empty */
    uint16_t prop;
    bool cancelled;                    /* us-requested cancel -> emit CANCEL */
    bool is_color;
    uint32_t from_argb, to_argb;       /* color endpoints (progress mixing) */
} trans_ctx;

#define TRANS_CTX_CAP 64
static trans_ctx g_ctx[TRANS_CTX_CAP];

static trans_ctx *ctx_get(uint32_t node_id, uint16_t prop, bool alloc)
{
    trans_ctx *free_slot = NULL;
    for (int i = 0; i < TRANS_CTX_CAP; i++) {
        if (g_ctx[i].node_id == node_id && g_ctx[i].prop == prop) return &g_ctx[i];
        if (!free_slot && !g_ctx[i].node_id) free_slot = &g_ctx[i];
    }
    if (alloc && free_slot) {
        memset(free_slot, 0, sizeof *free_slot);
        free_slot->node_id = node_id;
        free_slot->prop = prop;
        return free_slot;
    }
    return NULL;
}

/* color transitions: per-prop WRAPPER execs around one mixing routine.
 * Identity stays (var=obj, exec_cb=wrapper), so per-prop cancel/retarget
 * works exactly like scalar props. v = 0..255 mix ratio, endpoints in ctx. */
static void mix_color_apply(lv_obj_t *obj, uint16_t prop, int32_t v)
{
    uint32_t node_id = lvjb_registry_id_of(obj);
    trans_ctx *ctx = ctx_get(node_id, prop, false);
    if (!ctx) return;
    uint32_t f = ctx->from_argb, t = ctx->to_argb;
    uint32_t out = 0;
    for (int shift = 0; shift < 32; shift += 8) {
        int fc = (f >> shift) & 0xFF, tc = (t >> shift) & 0xFF;
        int mix = fc + (((tc - fc) * v) / 255);
        out |= (uint32_t)(mix & 0xFF) << shift;
    }
    lvjb_anim_exec(prop, obj, (int32_t)out);
}
static void exec_mix_bg(void *var, int32_t v)
{ mix_color_apply((lv_obj_t *)var, LVJB_PROP_BG_COLOR, v); }
static void exec_mix_text(void *var, int32_t v)
{ mix_color_apply((lv_obj_t *)var, LVJB_PROP_TEXT_COLOR, v); }
static void exec_mix_border(void *var, int32_t v)
{ mix_color_apply((lv_obj_t *)var, LVJB_PROP_BORDER_COLOR, v); }
static void exec_mix_led(void *var, int32_t v)
{ mix_color_apply((lv_obj_t *)var, LVJB_PROP_LED_COLOR, v); }

static void trans_completed(lv_anim_t *a)
{
    trans_ctx *ctx = (trans_ctx *)lv_anim_get_user_data(a);
    if (!ctx) return;
    emit_anim(ctx->node_id, ctx->prop, LVJB_ANIM_EV_READY);
}

static void trans_deleted(lv_anim_t *a)
{
    trans_ctx *ctx = (trans_ctx *)lv_anim_get_user_data(a);
    if (!ctx) return;
    if (ctx->cancelled) emit_anim(ctx->node_id, ctx->prop, LVJB_ANIM_EV_CANCEL);
    ctx->node_id = 0; ctx->prop = 0; ctx->cancelled = false;
}

/* cancel any in-flight transition for (node, prop). notify=true marks the
 * ctx so deleted_cb emits CANCEL (retarget / policy removal / forget). */
static void cancel_transition(uint32_t node_id, uint16_t prop, bool notify)
{
    lv_obj_t *obj = lvjb_registry_get(node_id);
    if (!obj || !lvjb_anim_prop_animatable(prop)) return;
    trans_ctx *ctx = ctx_get(node_id, prop, false);
    if (ctx) ctx->cancelled = notify;
    lv_anim_delete(obj, g_anim_props[prop].trans_exec);
}

/* --- per-node state ---------------------------------------------------------- */

typedef struct {
    uint16_t prop;
    uint8_t curve;
    uint32_t dur_ms;
    uint32_t delay_ms;
    /* W5d v2: playback (reverse leg) + repeat. v1 blobs leave these 0. */
    uint32_t rev_ms;                   /* 0 = no reverse leg */
    uint32_t repeat;                   /* extra cycles; 0xFFFFFFFF infinite */
} trans_policy;

#define TRANS_CAP 8
#define ANIM_NODE_CAP 64
#define TL_TRACK_CAP 32

typedef struct {
    uint32_t node_id;                  /* 0 = empty slot */
    trans_policy pol[TRANS_CAP];
    uint8_t pol_count;
    lv_anim_timeline_t *tl;            /* NULL = no timeline */
    uint8_t play_state;                /* 0 stopped, 1 playing, 2 paused */
    uint16_t seek;                     /* last scrub position */
    uint32_t playtime;                 /* timeline playtime (public getter) */
    struct {
        uint16_t prop; uint32_t end_time; bool fired;
        uint32_t start_time; int32_t from;   /* pose restoration (STOPPED) */
    } track[TL_TRACK_CAP];
    uint8_t track_count;
    bool tl_ready_fired;
} anim_node;

static anim_node g_nodes[ANIM_NODE_CAP];

static anim_node *node_slot(uint32_t node_id, bool alloc)
{
    anim_node *free_slot = NULL;
    for (int i = 0; i < ANIM_NODE_CAP; i++) {
        if (g_nodes[i].node_id == node_id) return &g_nodes[i];
        if (!free_slot && !g_nodes[i].node_id) free_slot = &g_nodes[i];
    }
    if (alloc && free_slot) {
        memset(free_slot, 0, sizeof *free_slot);
        free_slot->node_id = node_id;
        return free_slot;
    }
    return NULL;
}

/* --- LE cursor ---------------------------------------------------------------- */

typedef struct { const uint8_t *p, *end; bool bad; } acur;
static uint8_t a_u8(acur *c)
{
    if (c->p + 1 > c->end) { c->bad = true; return 0; }
    return *c->p++;
}
static uint16_t a_u16(acur *c)
{
    if (c->p + 2 > c->end) { c->bad = true; return 0; }
    uint16_t v = (uint16_t)(c->p[0] | c->p[1] << 8); c->p += 2; return v;
}
static uint32_t a_u32(acur *c)
{
    if (c->p + 4 > c->end) { c->bad = true; return 0; }
    uint32_t v = (uint32_t)c->p[0] | (uint32_t)c->p[1] << 8
               | (uint32_t)c->p[2] << 16 | (uint32_t)c->p[3] << 24;
    c->p += 4; return v;
}

/* --- transition start ---------------------------------------------------------- */

bool lvjb_anim_start_transition(lv_obj_t *obj, uint32_t node_id,
                                uint16_t prop, int32_t target,
                                uint8_t curve, uint32_t dur_ms,
                                uint32_t delay_ms)
{
    uint32_t rev = 0, rep = 0;
    lvjb_anim_transition_full_get(node_id, prop, NULL, NULL, NULL, &rev, &rep);
    return start_transition_full(obj, node_id, prop, target, curve,
                                 dur_ms, delay_ms, rev, rep);
}

static bool start_transition_full(lv_obj_t *obj, uint32_t node_id,
                                  uint16_t prop, int32_t target,
                                  uint8_t curve, uint32_t dur_ms,
                                  uint32_t delay_ms, uint32_t rev_ms,
                                  uint32_t repeat)
{
    if (!obj || !lvjb_anim_prop_animatable(prop) || curve > CURVE_MAX) return false;
    if (dur_ms == 0) { lvjb_anim_exec(prop, obj, target); return true; }

    int32_t start;
    if (!lvjb_anim_current_value(obj, prop, &start)) return false;

    /* explicit cancel first: emits CANCEL when subscribed */
    cancel_transition(node_id, prop, true);

    if (start == target) {
        /* nothing to converge; still report READY so listeners sequencing
         * on completion don't stall */
        lvjb_anim_exec(prop, obj, target);
        emit_anim(node_id, prop, LVJB_ANIM_EV_READY);
        return true;
    }

    trans_ctx *ctx = ctx_get(node_id, prop, true);
    if (!ctx) return false;

    lv_anim_t a;
    lv_anim_init(&a);
    lv_anim_set_var(&a, obj);
    lv_anim_set_duration(&a, dur_ms);
    lv_anim_set_delay(&a, delay_ms);
    lv_anim_set_path_cb(&a, curve_path(curve));
    lv_anim_set_user_data(&a, ctx);
    lv_anim_set_completed_cb(&a, trans_completed);
    lv_anim_set_deleted_cb(&a, trans_deleted);
    ctx->cancelled = false;
    if (g_anim_props[prop].is_color) {
        /* per-channel ARGB mixing: progress 0..255, endpoints in ctx */
        ctx->is_color = true;
        ctx->from_argb = (uint32_t)start;
        ctx->to_argb = (uint32_t)target;
        lv_anim_set_exec_cb(&a, g_anim_props[prop].trans_exec);
        lv_anim_set_values(&a, 0, 255);
    } else {
        ctx->is_color = false;
        lv_anim_set_exec_cb(&a, g_anim_props[prop].trans_exec);
        lv_anim_set_values(&a, start, target);
    }
    /* W5d v2: playback leg + repeat (infinite gauge loops live here) */
    if (rev_ms) lv_anim_set_reverse_duration(&a, rev_ms);
    if (repeat) lv_anim_set_repeat_count(&a, repeat == 0xFFFFFFFFu
                                         ? LV_ANIM_REPEAT_INFINITE : repeat);
    return lv_anim_start(&a) != NULL;
}

/* --- applier-side entry: policy-aware UPDATE -------------------------------- */

bool lvjb_anim_apply_prop(lv_obj_t *obj, uint32_t node_id, uint16_t prop,
                          const lvjb_value_view *v)
{
    uint8_t curve; uint32_t dur, delay, rev, rep;
    if (!lvjb_anim_transition_full_get(node_id, prop, &curve, &dur, &delay,
                                       &rev, &rep))
        return false;                           /* no policy: caller falls through */
    int32_t target;
    if (v->type == LVJB_VT_I32 || v->type == LVJB_VT_U32) target = v->i32;
    else if (v->type == LVJB_VT_F32) target = (int32_t)v->f32;
    else return false;                          /* blobs never animatable */
    return start_transition_full(obj, node_id, prop, target, curve, dur,
                                 delay, rev, rep);
}

/* --- TRANSITION policy blob ---------------------------------------------------- */

bool lvjb_anim_transition(lv_obj_t *obj, uint32_t node_id,
                          const uint8_t *blob, uint32_t len)
{
    if (!obj || len < 4) return false;
    acur c = { blob, blob + len, false };
    uint8_t ver = a_u8(&c);
    uint8_t count = a_u8(&c);
    (void)a_u16(&c);                            /* pad */
    if (c.bad || ver < 1 || ver > 2) return false;
    if (count > TRANS_CAP) return false;
    /* v1: 12B entries; v2: 20B (rev u32 + repeat u32 appended) */
    uint32_t elen = ver == 1 ? 12 : 20;
    if (len != 4 + elen * count) return false;

    /* validate into tmp; NEVER touch live policies on rejection */
    trans_policy tmp[TRANS_CAP];
    for (uint8_t i = 0; i < count; i++) {
        uint16_t prop = a_u16(&c);
        uint8_t curve = a_u8(&c);
        (void)a_u8(&c);                         /* pad */
        uint32_t dur = a_u32(&c);
        uint32_t delay = a_u32(&c);
        uint32_t rev = ver == 2 ? a_u32(&c) : 0;
        uint32_t rep = ver == 2 ? a_u32(&c) : 0;
        if (c.bad) return false;
        if (!lvjb_anim_prop_animatable(prop) || curve > CURVE_MAX) return false;
        for (uint8_t j = 0; j < i; j++)
            if (tmp[j].prop == prop) return false;   /* duplicate prop */
        tmp[i].prop = prop; tmp[i].curve = curve;
        tmp[i].dur_ms = dur; tmp[i].delay_ms = delay;
        tmp[i].rev_ms = rev; tmp[i].repeat = rep;
    }

    anim_node *n = node_slot(node_id, true);
    if (!n) return false;

    /* cancel in-flight transitions whose policy disappeared */
    for (uint8_t i = 0; i < n->pol_count; i++) {
        bool keep = false;
        for (uint8_t j = 0; j < count; j++)
            if (tmp[j].prop == n->pol[i].prop) { keep = true; break; }
        if (!keep) cancel_transition(node_id, n->pol[i].prop, true);
    }
    memcpy(n->pol, tmp, (size_t)count * sizeof(trans_policy));
    n->pol_count = count;
    return true;
}

bool lvjb_anim_transition_get(uint32_t node_id, uint16_t prop,
                              uint8_t *curve, uint32_t *dur_ms,
                              uint32_t *delay_ms)
{
    return lvjb_anim_transition_full_get(node_id, prop, curve, dur_ms,
                                         delay_ms, NULL, NULL);
}

static bool lvjb_anim_transition_full_get(uint32_t node_id, uint16_t prop,
                              uint8_t *curve, uint32_t *dur_ms,
                              uint32_t *delay_ms, uint32_t *rev_ms,
                              uint32_t *repeat)
{
    anim_node *n = node_slot(node_id, false);
    if (!n) return false;
    for (uint8_t i = 0; i < n->pol_count; i++) {
        if (n->pol[i].prop == prop) {
            if (curve) *curve = n->pol[i].curve;
            if (dur_ms) *dur_ms = n->pol[i].dur_ms;
            if (delay_ms) *delay_ms = n->pol[i].delay_ms;
            if (rev_ms) *rev_ms = n->pol[i].rev_ms;
            if (repeat) *repeat = n->pol[i].repeat;
            return true;
        }
    }
    return false;
}

/* --- timeline ------------------------------------------------------------------ */

static void tl_destroy(anim_node *n, bool notify)
{
    if (!n->tl) return;
    lv_obj_t *obj = lvjb_registry_get(n->node_id);
    if (obj) lv_anim_delete(obj, NULL);  /* driver + spawned entry anims */
    lv_anim_timeline_delete(n->tl);
    n->tl = NULL;
    n->play_state = 0;
    n->track_count = 0;
    n->playtime = 0;
    n->tl_ready_fired = false;
    if (notify) emit_anim(n->node_id, 0, LVJB_ANIM_EV_CANCEL);
}

/* completion poller: single global lv_timer scans playing timelines.
 * Public getters only (progress + lv_anim_get on the timeline var). */
static lv_timer_t *g_tl_timer;

static void tl_poll_cb(lv_timer_t *t)
{
    (void)t;
    bool any = false;
    for (int i = 0; i < ANIM_NODE_CAP; i++) {
        anim_node *n = &g_nodes[i];
        if (!n->node_id || !n->tl || n->play_state != 1) continue;
        any = true;
        if (n->playtime == 0 || n->playtime == LV_ANIM_PLAYTIME_INFINITE) continue;
        /* Authoritative completion: the driver anim is GONE (lv_anim_get
         * with var = tl). Do NOT require progress == 0xFFFF: get_progress
         * is integer-quantised (lv_map) and anim_timer deletes the driver
         * on the FIRST tick act_time overshoots playtime, so the exact-end
         * sample is routinely missed under wall-clock scheduling. When the
         * driver is gone the pose is already at end (anim_timer clamps +
         * execs the final value before completing), so settle ALL
         * remaining tracks here — including end_time == playtime tracks
         * that the quantised mid-flight check below can never reach. */
        if (!lv_anim_get(n->tl, NULL)) {
            for (uint8_t k = 0; k < n->track_count; k++) {
                if (!n->track[k].fired) {
                    n->track[k].fired = true;
                    emit_anim(n->node_id, n->track[k].prop, LVJB_ANIM_EV_READY);
                }
            }
            if (!n->tl_ready_fired) {
                n->tl_ready_fired = true;
                n->play_state = 0;           /* settled: stopped-at-end */
                emit_anim(n->node_id, 0, LVJB_ANIM_EV_READY);
            }
            continue;
        }
        /* mid-flight per-track READY: approximate elapsed from progress is
         * fine for end_time < playtime; the end boundary is settled above. */
        uint16_t prog = lv_anim_timeline_get_progress(n->tl);
        uint32_t elapsed = (uint32_t)(((uint64_t)prog * n->playtime) / 0xFFFF);
        for (uint8_t k = 0; k < n->track_count; k++) {
            if (!n->track[k].fired && elapsed >= n->track[k].end_time) {
                n->track[k].fired = true;
                emit_anim(n->node_id, n->track[k].prop, LVJB_ANIM_EV_READY);
            }
        }
    }
    if (!any && g_tl_timer) {
        lv_timer_delete(g_tl_timer);
        g_tl_timer = NULL;
    }
}

static void tl_timer_ensure(void)
{
    if (!g_tl_timer) g_tl_timer = lv_timer_create(tl_poll_cb, 16, NULL);
}

/* timeline blob v1 (12B header + 20B entries):
 * ver u8 | flags u8 (bit0 loop) | repeat u16 (extra cycles; 0xFFFF infinite
 *   — only meaningful with loop) | delay u32 | count u16 | pad u16 |
 * count * entry: start u32 | prop u16 | curve u8 | pad u8 |
 *                from i32 | to i32 | dur u32
 */
#define TL_ENTRY_LEN 20

bool lvjb_anim_timeline_set(lv_obj_t *obj, uint32_t node_id,
                            const uint8_t *blob, uint32_t len)
{
    if (!obj || len < 12) return false;
    acur c = { blob, blob + len, false };
    uint8_t ver = a_u8(&c);
    uint8_t flags = a_u8(&c);
    uint16_t repeat = a_u16(&c);
    uint32_t delay = a_u32(&c);
    uint16_t count = a_u16(&c);
    (void)a_u16(&c);                            /* pad */
    if (c.bad || ver != 1) return false;
    if (count == 0 || count > TL_TRACK_CAP) return false;
    if (len != (uint32_t)(12 + TL_ENTRY_LEN * count)) return false;
    if (flags & ~1u) return false;   /* bit0 loop only; asymmetric playback
                                      * belongs in TRANSITION v2 (oscillate) */

    anim_node *n = node_slot(node_id, true);
    if (!n) return false;

    bool was_playing = (n->play_state == 1);
    tl_destroy(n, was_playing);                 /* rebuild = cancel old */

    lv_anim_timeline_t *tl = lv_anim_timeline_create();
    if (!tl) return false;

    uint32_t playtime = 0;
    for (uint16_t i = 0; i < count; i++) {
        uint32_t start = a_u32(&c);
        uint16_t prop = a_u16(&c);
        uint8_t curve = a_u8(&c);
        (void)a_u8(&c);                         /* pad */
        int32_t from = (int32_t)a_u32(&c);
        int32_t to = (int32_t)a_u32(&c);
        uint32_t dur = a_u32(&c);
        if (c.bad || !lvjb_anim_prop_animatable(prop) || curve > CURVE_MAX || dur == 0) {
            lv_anim_timeline_delete(tl);
            return false;
        }
        lv_anim_t a;
        lv_anim_init(&a);
        lv_anim_set_var(&a, obj);
        lv_anim_set_exec_cb(&a, g_anim_props[prop].exec);
        lv_anim_set_values(&a, from, to);
        lv_anim_set_duration(&a, dur);
        lv_anim_set_path_cb(&a, curve_path(curve));
        lv_anim_set_repeat_count(&a, 0);
        lv_anim_set_early_apply(&a, false);     /* no pre-pose: scrub/stop poses
                                                 * must not be clobbered by a
                                                 * driver start exec (LVGL poses
                                                 * paused entries as "not
                                                 * started", then the next
                                                 * start's early_apply writes
                                                 * the driver start value) */
        lv_anim_timeline_add(tl, start, &a);
        n->track[i].prop = prop;
        n->track[i].end_time = start + dur;
        n->track[i].fired = false;
        n->track[i].start_time = start;
        n->track[i].from = from;
        if (start + dur > playtime) playtime = start + dur;
    }
    n->track_count = (uint8_t)count;
    n->tl = tl;
    lv_anim_timeline_set_delay(tl, delay);
    if (flags & 1u)
        lv_anim_timeline_set_repeat_count(tl, repeat == 0xFFFF
                                          ? LV_ANIM_REPEAT_INFINITE : repeat);
    n->playtime = lv_anim_timeline_get_playtime(tl);
    if (n->playtime == LV_ANIM_PLAYTIME_INFINITE) n->playtime = 0; /* poller skips */

    /* initial pose: apply scrub position (or start pose) */
    lv_anim_timeline_set_progress(tl, n->seek);
    if (was_playing) {
        n->seek = 0;
        lv_anim_timeline_set_progress(tl, 0);
        lv_anim_timeline_start(tl);
        n->play_state = 1;
        tl_timer_ensure();
    }
    return true;
}

bool lvjb_anim_play_set(lv_obj_t *obj, uint32_t node_id, int32_t state)
{
    if (!obj || state < 0 || state > 2) return false;
    anim_node *n = node_slot(node_id, false);
    if (!n || !n->tl) return false;
    if ((uint8_t)state == n->play_state) return true;

    switch (state) {
        case 0:                                 /* stopped: reset to pose 0.
                                                 * No-op when settled-at-end
                                                 * (poller already set 0):
                                                 * end pose is valid state —
                                                 * only an explicit seek or a
                                                 * new PLAY changes it. */
            if (n->play_state == 1 || n->play_state == 2) {
                lv_anim_timeline_pause(n->tl);
                n->seek = 0;
                lv_anim_timeline_set_progress(n->tl, 0);
                /* LVGL poses not-yet-started entries only with early_apply;
                 * ours is off, so restore from-values explicitly. */
                for (uint8_t k = 0; k < n->track_count; k++)
                    lvjb_anim_exec(n->track[k].prop, obj, n->track[k].from);
                n->tl_ready_fired = false;
                for (uint8_t k = 0; k < n->track_count; k++) n->track[k].fired = false;
            }
            break;
        case 1:                                 /* playing (restart or resume) */
            if (n->seek == 0) {
                lv_anim_timeline_restart(n->tl);
                n->tl_ready_fired = false;
                for (uint8_t k = 0; k < n->track_count; k++) n->track[k].fired = false;
            } else {
                lv_anim_timeline_start(n->tl);  /* resumes from scrub pos */
            }
            /* LVGL quirk: the driver's early_apply exec re-poses entries
             * through anim_timeline_set_act_time BEFORE it registers as
             * running, so entries posed while paused get overwritten by
             * the driver's own start value. Re-pose after start. */
            lv_anim_timeline_set_progress(n->tl, n->seek);
            tl_timer_ensure();
            break;
        case 2:                                 /* paused: freeze pose */
            lv_anim_timeline_pause(n->tl);
            n->seek = lv_anim_timeline_get_progress(n->tl);
            /* Exit-interrupts-enter (Compose/SwiftUI): a paused timeline keeps
             * its driver anim registered, and that driver re-poses the tracks
             * every tick — fighting any exit transition retargeting the same
             * prop (OPA), so the exit never converges and ANIM_READY never
             * fires. Drop the driver + spawned entry anims now; the obj keeps
             * its current (frozen) style pose, and a subsequent exit transition
             * owns the prop alone. The timeline object stays valid for a later
             * PLAYING resume. */
            lv_anim_delete(obj, NULL);
            break;
    }
    n->play_state = (uint8_t)state;
    return true;
}

bool lvjb_anim_seek(lv_obj_t *obj, uint32_t node_id, int32_t progress)
{
    if (!obj || progress < 0 || progress > 0xFFFF) return false;
    anim_node *n = node_slot(node_id, false);
    if (!n || !n->tl) return false;
    n->seek = (uint16_t)progress;
    lv_anim_timeline_set_progress(n->tl, (uint16_t)progress);
    return true;
}

/* --- teardown ------------------------------------------------------------------- */

void lvjb_anim_forget(uint32_t node_id)
{
    anim_node *n = node_slot(node_id, false);
    lv_obj_t *obj = lvjb_registry_get(node_id);
    if (obj) {
        /* Delete ONLY transition anims (per-prop exec identity), never
         * exec_cb=NULL: timeline entry copies share our execs but their
         * var is the obj too — however timeline entries are driven by the
         * timeline's own anim (var = tl), and lv_anim_delete(obj, exec)
         * would ALSO match spawned entry copies. To keep forget surgical:
         * first drop the timeline driver via its own var, then transitions. */
        if (n && n->tl) lv_anim_delete(n->tl, NULL);
        for (uint16_t p = 1; p <= ANIM_PROP_MAX; p++) {
            if (!lvjb_anim_prop_animatable(p)) continue;
            lv_anim_delete(obj, g_anim_props[p].trans_exec);
        }
    }
    for (int i = 0; i < TRANS_CTX_CAP; i++)
        if (g_ctx[i].node_id == node_id) {
            g_ctx[i].node_id = 0; g_ctx[i].prop = 0; g_ctx[i].cancelled = false;
        }
    if (!n) return;
    if (n->tl) lv_anim_timeline_delete(n->tl);
    memset(n, 0, sizeof *n);
}