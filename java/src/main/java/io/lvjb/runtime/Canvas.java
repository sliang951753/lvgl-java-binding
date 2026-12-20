package io.lvjb.runtime;

/**
 * D2: CANVAS helper — a buffered draw target that reuses the display-list
 * engine. Java owns state; C owns the ARGB8888 buffer and renders the list
 * into it ONCE per change (later refreshes are a plain image blit).
 *
 * Recipe:
 * <pre>
 *   Node cv = store.create(WidgetType.CANVAS, null);
 *   Canvas.buffer(cv, 120, 80);              // MUST precede the list
 *   cv.set(PropId.DISPLAY_LIST, list.bytes());
 *   Canvas.export(cv, "thumb");              // publish as "C:thumb"
 *   Node img = store.create(WidgetType.IMAGE, null);
 *   img.set(PropId.IMG_SRC, Canvas.src("thumb"));
 * </pre>
 *
 * The export is a SNAPSHOT: after changing the buffer contents, re-export
 * and re-set IMG_SRC to publish the new pixels (old in-flight users keep
 * the old pixels alive via refcounting — no use-after-free).
 *
 * Clip regions (CLIP_BEGIN/END) work on canvas unchanged: the C renderer
 * replays at buffer origin (0,0) and lv_canvas_finish_layer dispatches the
 * clip sub-layers. Cost is one-shot, paid only when the list changes.
 */
public final class Canvas {
    private Canvas() {}

    /** Allocate the draw buffer (ARGB8888). Must precede DISPLAY_LIST. */
    public static Node buffer(Node canvas, int w, int h) {
        requireCanvas(canvas);
        return canvas.set(PropId.CANVAS_BUFFER, PropId.canvasBuffer(w, h));
    }

    /** Fill the buffer with a color and drop the retained display list. */
    public static Node clear(Node canvas, Color argb) {
        requireCanvas(canvas);
        return canvas.set(PropId.CANVAS_CLEAR, (Object) argb);
    }

    /** Publish the buffer as image source "C:name". */
    public static Node export(Node canvas, String name) {
        requireCanvas(canvas);
        if (name == null || name.isEmpty())
            throw new IllegalArgumentException("name (use unexport to remove)");
        checkName(name);
        return canvas.set(PropId.CANVAS_EXPORT, name);
    }

    /** Unregister a previously exported name. */
    public static Node unexport(Node canvas) {
        requireCanvas(canvas);
        return canvas.set(PropId.CANVAS_EXPORT, "");
    }

    /** The IMG_SRC value for an exported canvas buffer. */
    public static String src(String name) {
        checkName(name);
        return "C:" + name;
    }

    private static void requireCanvas(Node n) {
        if (n.type() != WidgetType.CANVAS)
            throw new IllegalArgumentException("not a CANVAS node: " + n.type());
    }

    private static void checkName(String name) {
        if (name == null || name.isEmpty() || name.length() > 63)
            throw new IllegalArgumentException("name 1..63 chars");
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c == ':' || c == '/' || c < 0x20)
                throw new IllegalArgumentException("name: no ':' '/' or control chars");
        }
    }
}