package io.lvjb.demo.editor;

import io.lvjb.demo.editor.EditorState.Doc;
import io.lvjb.generated.LvAlign;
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

            // Optional native virtual keyboard (status-bar toggle)
            Doc activeDoc = s.activeDoc();
            if (s.keyboardVisible && activeDoc != null && activeDoc.ctl.editorNode != null) {
                kids.add(El.keyboard().width(editorW).height(FluentTokens.KB_H).fontSize(16)
                        .floating(true).align(LvAlign.BOTTOM_MID)
                        .kbTarget(activeDoc.ctl.editorNode.id())
                        .kbMode(io.lvjb.generated.LvKeyboardMode.MODE_TEXT_LOWER));
            }

            // Mutually exclusive Flyouts & Modals (top Z-order)
            OverlaysView.appendOverlays(s, dispatch, W, H, editorX, topY + FluentTokens.TAB_H, editorW, t, kids);

            return El.box().width(W).height(H).bgColor(t.surfaceBase).padAll(0)
                    .borderWidth(0).radius(0).scrollable(false)
                    .children(kids.toArray(new El[0]));
        });
    }
}
