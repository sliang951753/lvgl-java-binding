package io.lvjb.demo.editor;

import io.lvjb.demo.editor.EditorState.Doc;
import io.lvjb.generated.LvAlign;
import io.lvjb.runtime.EventMask;
import io.lvjb.ui.El;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Pure, stateless top-level View for the Fluent UI 2 CodeEditorApp (MVI).
 * Composes Base (#202020 / #F3F3F3) -> Card (#1C1C1C / #FFFFFF, 8px radius, 6px gaps)
 * -> Flyout (#2B2B2B / #F9F9F9) layers from {@link EditorState} with zero direct state
 * mutation and zero I/O (guideline Rule 2).
 */
public final class EditorView {
    private EditorView() {}

    private static final java.util.concurrent.atomic.AtomicInteger ROOT_NODE_ID =
            new java.util.concurrent.atomic.AtomicInteger(0);

    public static El render(EditorState s, Consumer<EditorIntent> dispatch, int W, int H,
                            EditorStore.FileEntry[] files) {
        return io.lvjb.ui.FocusGroupScope.provide(1, () -> {
            FluentTokens t = FluentTokens.of(s.darkMode);
            int gap = FluentTokens.GAP;
            int topY = FluentTokens.TITLE_H;
            int bodyH = H - FluentTokens.TITLE_H - FluentTokens.STATUS_H - gap;

            boolean side = s.sidebarVisible;
            int sideW = s.sidebarWidth;
            int sideX = FluentTokens.ACT_W + gap / 2;
            int editorX = side ? (sideX + sideW + gap) : (FluentTokens.ACT_W + gap / 2);
            int editorW = Math.max(240, W - editorX - gap);

            int panelH = 0;
            if (s.bottomPanel != null) {
                panelH = s.panelMaximized ? Math.max(240, bodyH - 96) : Math.min(s.panelHeight, bodyH - 120);
            }
            // Virtual keyboard floats cleanly over the bottom without shrinking the editor!
            int editorH = Math.max(100, bodyH - (panelH > 0 ? panelH + gap : 0));

            List<El> kids = new ArrayList<>();
            kids.add(TitleBarView.render(s, dispatch, W, t));
            kids.add(ActivityBarView.render(s, dispatch, H, t));
            if (side) {
                kids.add(SideBarView.render(s, dispatch, sideX, topY, sideW, bodyH, t));
            }
            kids.add(EditorPaneView.render(s, dispatch, editorX, topY, editorW, editorH, t));
            if (panelH > 0) {
                int panelY = topY + editorH + gap;
                kids.add(BottomPanelView.render(s, dispatch, editorX, panelY, editorW, panelH, t));
            }
            kids.add(StatusBarView.render(s, dispatch, W, H, t));

            // Mutually exclusive Flyouts & Modals
            OverlaysView.appendOverlays(s, dispatch, W, H, editorX, topY + FluentTokens.TAB_H, editorW, t, kids);

            // Optional draggable floating native virtual keyboard (ALWAYS top Z-order so it works over Find/Modals/Search!)
            Doc activeDoc = s.activeDoc();
            int kbTargetId = ROOT_NODE_ID.get();
            if (kbTargetId <= 0 && activeDoc != null && activeDoc.ctl.editorNode != null) {
                kbTargetId = activeDoc.ctl.editorNode.id();
            }
            if (s.keyboardVisible && kbTargetId > 0) {
                int kbW = Math.min(760, Math.max(460, editorW - 24));
                int kbHeaderH = 30;
                int kbTotalH = kbHeaderH + FluentTokens.KB_H + 2;
                int defaultKbX = editorX + Math.max(0, (editorW - kbW) / 2);
                int defaultKbY = H - FluentTokens.STATUS_H - kbTotalH - 8;
                int maxKbX = Math.max(4, W - kbW - 4);
                int maxKbY = Math.max(FluentTokens.TITLE_H + 4, H - FluentTokens.STATUS_H - kbTotalH - 4);
                final int kbX = Math.max(4, Math.min(maxKbX, s.kbX < 0 ? defaultKbX : s.kbX));
                final int kbY = Math.max(FluentTokens.TITLE_H + 4, Math.min(maxKbY, s.kbY < 0 ? defaultKbY : s.kbY));

                // Top drag handle bar (absolute screen coords -> zero jitter while dragging!)
                El dragHandle = El.box().x(0).y(0).width(kbW - 36).height(kbHeaderH)
                        .bgColor(t.surfaceCardAlt).borderWidth(0).radius(0).padAll(0)
                        .clickable(true).scrollable(false)
                        .onValue(EventMask.PRESSED, (sx, sy) -> {
                            if (sx >= 0 && sy >= 0) dispatch.accept(new EditorIntent.StartDragKeyboard(sx, sy, kbX, kbY));
                        })
                        .onValue(EventMask.PRESSING, (sx, sy) -> {
                            if (sx >= 0 && sy >= 0) dispatch.accept(new EditorIntent.MoveKeyboard(sx, sy, maxKbX, maxKbY));
                        })
                        .onValue(EventMask.RELEASED, (sx, sy) -> dispatch.accept(new EditorIntent.EndDragKeyboard()))
                        .children(
                                El.box().x(12).y(13).width(28).height(4).bgColor(t.textDisabled)
                                        .borderWidth(0).radius(2).padAll(0).clickable(false),
                                FluentTokens.icon(FluentTokens.IC_KEYBOARD, 13, t.accentPrimary)
                                        .x(48).y(0).align(LvAlign.LEFT_MID),
                                FluentTokens.uiLabel("Virtual Keyboard  (Drag bar to move)", 12, t.textSecondary)
                                        .x(70).y(0).align(LvAlign.LEFT_MID));

                El closeBtn = FluentTokens.flatButton().x(kbW - 34).y(3).width(28).height(24)
                        .bgColor(t.surfaceCardAlt).borderWidth(0).radius(4).padAll(0)
                        .onClicked(() -> dispatch.accept(new EditorIntent.ToggleKeyboard()))
                        .children(FluentTokens.icon(FluentTokens.IC_CLOSE, 12, t.textSecondary).align(LvAlign.CENTER));

                El keyboard = El.keyboard().width(kbW - 2).height(FluentTokens.KB_H).fontSize(16)
                        .floating(true).align(LvAlign.BOTTOM_MID)
                        .kbTarget(kbTargetId)
                        .kbMode(io.lvjb.generated.LvKeyboardMode.MODE_TEXT_LOWER);

                kids.add(El.box().x(kbX).y(kbY).width(kbW).height(kbTotalH)
                        .bgColor(t.surfaceFlyout).borderWidth(1).borderColor(t.strokeFlyout)
                        .radius(FluentTokens.RADIUS_CARD).padAll(0).scrollable(false)
                        .children(dragHandle, closeBtn, keyboard));
            }

            return El.box().width(W).height(H).bgColor(t.surfaceBase).padAll(0)
                    .borderWidth(0).radius(0).scrollable(false)
                    .ref(n -> ROOT_NODE_ID.set(n == null ? 0 : n.id()))
                    .onKey(k -> dispatch.accept(new EditorIntent.VirtualKey(k)))
                    .children(kids.toArray(new El[0]));
        });
    }
}
