package io.lvjb.demo;

import io.lvjb.demo.paint.PaintOverlays;
import io.lvjb.demo.paint.PaintOverlays.Anchors;
import io.lvjb.demo.paint.PaintStore;
import io.lvjb.demo.paint.PaintTheme;
import io.lvjb.demo.paint.PaintStore.UiState;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.ui.El;
import io.lvjb.ui.Host;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Pixel probe for the colour-picker flyout, which the GL path was reported not
 * to show. Mounts the REAL PaintOverlays.render() output (svField stacked alpha
 * gradients, hueBar multi-stop gradients inside a rounded withClip, alphaBar and
 * preview swatch) so the SW and GL headless ports can be diffed.
 *
 * Run on both ports with LVJB_HEADLESS_DUMP=<path> LVJB_HEADLESS_DUMP_AT=0.
 */
public final class PaintPickerProbe {

    private static final int W = 420, H = 420;

    private static void submit(ByteBuffer b) {
        if (b != null) RuntimePump.submit(b);
    }

    public static void main(String[] args) throws Exception {
        PaintStore store = new PaintStore();
        store.openColorPicker(false);

        NativeBridge.loadLibrary();
        NativeBridge.start(W, H, "paint-picker-probe");

        StateStore renderStore = new StateStore();
        EventDispatcher dispatcher = new EventDispatcher();
        Anchors anchors = new Anchors();
        Host host = new Host(renderStore, dispatcher, () -> {
            UiState s = store.ui().get();
            return El.box().width(W).height(H)
                    .children(PaintOverlays.render(s, store, PaintTheme.LIGHT, anchors));
        });
        ByteBuffer eventBuf = ByteBuffer.allocateDirect(16 * EventRecord.SIZE)
                .order(ByteOrder.LITTLE_ENDIAN);
        submit(host.frame(null));
        for (int i = 0; i < 40; i++) {
            int n = NativeBridge.pollEvents(eventBuf);
            EventRecord[] rs = n > 0 ? EventRecord.decode(eventBuf, n) : null;
            submit(host.frame(rs));
            Thread.sleep(4);
        }
        System.out.println("PICKER PROBE OK popover=" + store.ui().get().popover);
        NativeBridge.stop();
    }
}