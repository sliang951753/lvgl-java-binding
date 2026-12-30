package io.lvjb.demo.editor;

import io.lvjb.demo.editor.EditorState.Doc;
import io.lvjb.syntax.DarkPlus;
import io.lvjb.ui.El;
import io.lvjb.ui.FontSpec;
import io.lvjb.ui.KeyCode;
import io.lvjb.ui.RichEditView;
import io.lvjb.generated.LvAlign;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Lesson 158: pure, stateless View for the VSCode editor (MVI). Computes layout and
 * styling only from {@code (EditorState, Consumer<EditorIntent>, W, H)} — no
 * {@code State.set}, no revision bumps, no I/O (guideline Rule 2). Every interaction
 * dispatches a named intent. Menus, multi-tab bar, activity bar, window controls and
 * status-bar toggles are all functional.
 */
public final class EditorView {
    private EditorView() {}

    private static final int SIZE = 16, GUTTER = 56;
    private static final int TITLE_H = 30, ACT_W = 48, SIDE_W = 210, TAB_H = 36, STATUS_H = 22, KB_H = 200;

    // FontAwesome 6 Solid codepoints (family "fa").
    private static final String IC_FILES = "\uF0C5", IC_SEARCH = "\uF002", IC_GIT = "\uF126",
            IC_RUN = "\uF04B", IC_EXT = "\uF12E", IC_CLOSE = "\uF00D", IC_CHEV_D = "\uF078",
            IC_ELLIPSIS = "\uF141", IC_FILE = "\uF1C9", IC_ERR = "\uF057", IC_WARN = "\uF071",
            IC_MIN = "\uF068", IC_MAX = "\uF2D0";

    private static final String[] MENUS = {"File", "Edit", "Selection", "View", "Go", "Run", "Terminal", "Help"};
    private static final int[] MENU_X = {12, 52, 92, 162, 207, 242, 282, 347};
    private static final int[] MENU_W = {40, 40, 70, 45, 35, 40, 65, 45};

    public static El render(EditorState s, Consumer<EditorIntent> dispatch, int W, int H,
                            EditorStore.FileEntry[] files) {
        boolean side = s.sidebarVisible;
        int editorX = ACT_W + (side ? SIDE_W : 0);
        int editorY = TITLE_H + TAB_H;
        int editorW = W - editorX, contentW = editorW - GUTTER;
        int baseVpH = H - editorY - STATUS_H;
        int vpH = s.keyboardVisible ? baseVpH - KB_H - 10 : baseVpH;
        Doc d = s.activeDoc();

        List<El> kids = new ArrayList<>();
        kids.add(titleBar(s, dispatch, W));
        kids.add(activityBar(s, dispatch, H));
        if (side) kids.add(sideBar(s, dispatch, H, files));
        kids.add(tabBar(s, dispatch, editorX, editorW));
        if (d != null) kids.add(editor(s, dispatch, d, editorX, editorY, contentW, vpH));
        else kids.add(welcome(editorX, editorY, editorW, baseVpH));
        kids.add(statusBar(s, dispatch, W, H));
        if (s.openMenu != null) kids.add(menuDropdown(s, dispatch));
        if (s.keyboardVisible && d != null && d.ctl.editorNode != null)
            kids.add(keyboard(d, editorW));
        return El.box().width(W).height(H).bgColor(DarkPlus.EDITOR_BG).padAll(0)
                .borderWidth(0).scrollable(false).children(kids.toArray(new El[0]));
    }

    // --- title bar (functional menus + window controls) ----------------------
    private static El titleBar(EditorState s, Consumer<EditorIntent> dispatch, int W) {
        List<El> kids = new ArrayList<>();
        for (int i = 0; i < MENUS.length; i++) {
            final String name = MENUS[i];
            boolean open = name.equals(s.openMenu);
            kids.add(El.button().x(MENU_X[i]).y(0).width(MENU_W[i]).height(TITLE_H)
                    .bgColor(open ? 0xFF505050 : DarkPlus.TITLEBAR_BG).borderWidth(0).radius(0).padAll(0)
                    .onClicked(() -> dispatch.accept(new EditorIntent.ToggleMenu(name)))
                    .children(El.label().text(name).textColor(0xFFCCCCCC).fontSize(12)
                            .align(LvAlign.CENTER)));
        }
        String title = (s.activeDoc() != null ? s.activeDoc().name : "Welcome")
                + " - lvjb-editor - Visual Studio Code";
        kids.add(El.label().text(title).textColor(0xFFCCCCCC).fontSize(12).align(LvAlign.CENTER));
        kids.add(El.box().x(W - 96).y(0).width(96).height(TITLE_H).borderWidth(0).padAll(0).children(
                iconBtn(IC_MIN, dispatch, new EditorIntent.MenuAction("minimize"), 12),
                iconBtn(IC_MAX, dispatch, new EditorIntent.MenuAction("maximize"), 42),
                iconBtn(IC_CLOSE, dispatch, new EditorIntent.MenuAction("closeApp"), 72)));
        return El.box().x(0).y(0).width(W).height(TITLE_H).bgColor(DarkPlus.TITLEBAR_BG)
                .borderWidth(0).padAll(0).scrollable(false).children(kids.toArray(new El[0]));
    }

    private static El iconBtn(String glyph, Consumer<EditorIntent> dispatch, EditorIntent intent, int x) {
        return El.button().x(x).y(0).width(30).height(TITLE_H).bgColor(DarkPlus.TITLEBAR_BG)
                .borderWidth(0).radius(0).padAll(0).onClicked(() -> dispatch.accept(intent))
                .children(icon(glyph, 12, 0xFFCCCCCC).align(LvAlign.CENTER));
    }

    // --- activity bar (functional view switching) ----------------------------
    private static El activityBar(EditorState s, Consumer<EditorIntent> dispatch, int H) {
        String[] glyphs = {IC_FILES, IC_SEARCH, IC_GIT, IC_RUN, IC_EXT};
        List<El> col = new ArrayList<>();
        for (int i = 0; i < glyphs.length; i++) {
            final int idx = i;
            boolean sel = s.activity == i;
            col.add(El.button().x(0).y(i * 48).width(ACT_W).height(48)
                    .bgColor(DarkPlus.ACTIVITY_BG).borderWidth(0).radius(0).padAll(0)
                    .onClicked(() -> dispatch.accept(new EditorIntent.SetActivity(idx)))
                    .children(icon(glyphs[i], 18, sel ? 0xFFFFFFFF : 0xFF858585).align(LvAlign.CENTER)));
            if (sel) col.add(El.box().x(0).y(i * 48).width(2).height(48).bgColor(0xFFFFFFFF).borderWidth(0).padAll(0));
        }
        return El.box().x(0).y(TITLE_H).width(ACT_W).height(H - TITLE_H - STATUS_H)
                .bgColor(DarkPlus.ACTIVITY_BG).borderWidth(0).padAll(0).scrollable(false)
                .children(col.toArray(new El[0]));
    }

    // --- side bar (explorer / search / git / run / ext) -----------------------
    private static El sideBar(EditorState s, Consumer<EditorIntent> dispatch, int H,
                              EditorStore.FileEntry[] files) {
        String[] headers = {"EXPLORER", "SEARCH", "SOURCE CONTROL", "RUN AND DEBUG", "EXTENSIONS"};
        List<El> col = new ArrayList<>();
        col.add(El.label().x(14).y(10).text(headers[s.activity]).textColor(0xFFBBBBBB).fontSize(12));
        col.add(icon(IC_ELLIPSIS, 12, 0xFFBBBBBB).x(SIDE_W - 26).y(10));
        if (s.activity == 0) {
            col.add(icon(IC_CHEV_D, 10, 0xFFCCCCCC).x(8).y(34));
            col.add(El.label().x(22).y(32).text("LVJB-EDITOR").textColor(0xFFCCCCCC).fontSize(12)
                    .font(FontSpec.of("mono-bold", 12, FontSpec.NORMAL)));
            EditorStore.FileEntry[] filesLocal = files;
            for (int i = 0; i < filesLocal.length; i++) {
                final int idx = i;
                boolean open = isOpen(s, filesLocal[i].name);
                boolean active = s.activeDoc() != null && s.activeDoc().name.equals(filesLocal[i].name);
                int ry = 54 + i * 24;
                col.add(El.button().x(0).y(ry).width(SIDE_W).height(24)
                        .bgColor(active ? 0xFF37373D : DarkPlus.SIDEBAR_BG).borderWidth(0).radius(0).padAll(0)
                        .onClicked(() -> dispatch.accept(new EditorIntent.OpenFile(idx)))
                        .children(
                                icon(IC_FILE, 12, active ? 0xFFFFFFFF : 0xFF858585).x(20).y(0).align(LvAlign.LEFT_MID),
                                El.label().x(38).y(0).text(filesLocal[i].name)
                                        .textColor(open ? 0xFFFFFFFF : 0xFFCCCCCC).fontSize(12).align(LvAlign.LEFT_MID)));
            }
        } else {
            col.add(El.label().x(14).y(40).text("(panel placeholder)").textColor(0xFF858585).fontSize(12));
        }
        return El.box().x(ACT_W).y(TITLE_H).width(SIDE_W).height(H - TITLE_H - STATUS_H)
                .bgColor(DarkPlus.SIDEBAR_BG).borderWidth(0).padAll(0).scrollable(false)
                .children(col.toArray(new El[0]));
    }

    // --- multi-document tab bar ----------------------------------------------
    private static El tabBar(EditorState s, Consumer<EditorIntent> dispatch, int editorX, int editorW) {
        List<El> tabs = new ArrayList<>();
        int x = 0, tabW = 160;
        for (int i = 0; i < s.docs.size(); i++) {
            final int idx = i;
            Doc doc = s.docs.get(i);
            boolean active = i == s.active;
            tabs.add(El.box().x(x).y(0).width(tabW).height(TAB_H)
                    .bgColor(active ? DarkPlus.TAB_ACTIVE_BG : DarkPlus.TAB_IDLE_BG).borderWidth(0).padAll(0)
                    .children(
                            El.button().x(0).y(0).width(tabW - 24).height(TAB_H)
                                    .bgColor(active ? DarkPlus.TAB_ACTIVE_BG : DarkPlus.TAB_IDLE_BG)
                                    .borderWidth(0).radius(0).padAll(0)
                                    .onClicked(() -> dispatch.accept(new EditorIntent.ActivateTab(idx)))
                                    .children(
                                            icon(IC_FILE, 13, 0xFF519ABA).x(10).y(0).align(LvAlign.LEFT_MID),
                                            El.label().x(28).y(0).text(doc.name)
                                                    .textColor(active ? 0xFFFFFFFF : 0xFF969696).fontSize(12)
                                                    .align(LvAlign.LEFT_MID)),
                            El.button().x(tabW - 24).y(0).width(24).height(TAB_H)
                                    .bgColor(active ? DarkPlus.TAB_ACTIVE_BG : DarkPlus.TAB_IDLE_BG)
                                    .borderWidth(0).radius(0).padAll(0)
                                    .onClicked(() -> dispatch.accept(new EditorIntent.CloseTab(idx)))
                                    .children(icon(IC_CLOSE, 11, 0xFF858585).align(LvAlign.CENTER))));
            if (active) tabs.add(El.box().x(x).y(0).width(tabW).height(2).bgColor(DarkPlus.STATUSBAR_BG).borderWidth(0).padAll(0));
            x += tabW;
        }
        return El.box().x(editorX).y(TITLE_H).width(editorW).height(TAB_H)
                .bgColor(DarkPlus.SIDEBAR_BG).borderWidth(0).padAll(0).scrollable(false)
                .children(tabs.toArray(new El[0]));
    }

    // --- editor (RichEditView wired to dispatch) ------------------------------
    private static El editor(EditorState s, Consumer<EditorIntent> dispatch, Doc d,
                             int editorX, int editorY, int contentW, int vpH) {
        final int vh = vpH;
        d.ctl.onTap = (x, y) -> {
            int[] p = RichEditView.pointerToPosition(d.ctl, d.model, vh, x, y);
            dispatch.accept(new EditorIntent.SetCursor(p[0], p[1], false));
        };
        d.ctl.onLongPress = (x, y) -> {
            int[] p = RichEditView.pointerToPosition(d.ctl, d.model, vh, x, y);
            dispatch.accept(new EditorIntent.SetCursor(p[0], p[1], false));
            dispatch.accept(new EditorIntent.StartSelect());
        };
        d.ctl.onPressing = (x, y) -> {
            if (!s.selecting) return;
            int[] p = RichEditView.pointerToPosition(d.ctl, d.model, vh, x, y);
            dispatch.accept(new EditorIntent.SetCursor(p[0], p[1], true));
        };
        d.ctl.onReleased = (x, y) -> dispatch.accept(new EditorIntent.EndSelect());
        int metricsPull = d.ctl.lineHeight <= 1 ? SIZE : 0;
        return RichEditView.render(d.ctl, d.model, SIZE, vpH, GUTTER, contentW, metricsPull,
                k -> dispatch.accept(new EditorIntent.Key(k))).x(editorX).y(editorY);
    }

    private static El welcome(int editorX, int editorY, int editorW, int vpH) {
        return El.box().x(editorX).y(editorY).width(editorW).height(vpH).bgColor(DarkPlus.EDITOR_BG)
                .borderWidth(0).padAll(0).scrollable(false)
                .children(El.label().text("Select a file in the explorer to start editing")
                        .textColor(0xFF858585).fontSize(16).align(LvAlign.CENTER));
    }

    // --- status bar (functional toggles) -------------------------------------
    private static El statusBar(EditorState s, Consumer<EditorIntent> dispatch, int W, int H) {
        int y = H - STATUS_H;
        Doc d = s.activeDoc();
        String lnCol = d != null ? "Ln " + (d.cursorLine + 1) + ", Col " + (d.cursorCol + 1) : "Ln -, Col -";
        String lang = d != null ? d.lang : "Plain Text";
        return El.box().x(0).y(y).width(W).height(STATUS_H).bgColor(DarkPlus.STATUSBAR_BG)
                .borderWidth(0).padAll(0).scrollable(false)
                .children(
                        icon(IC_GIT, 11, 0xFFFFFFFF).x(12).y(0).align(LvAlign.LEFT_MID),
                        El.label().x(28).y(0).text("main").textColor(0xFFFFFFFF).fontSize(12).align(LvAlign.LEFT_MID),
                        icon(IC_ERR, 11, 0xFFFFFFFF).x(80).y(0).align(LvAlign.LEFT_MID),
                        El.label().x(95).y(0).text("0").textColor(0xFFFFFFFF).fontSize(12).align(LvAlign.LEFT_MID),
                        icon(IC_WARN, 11, 0xFFFFFFFF).x(112).y(0).align(LvAlign.LEFT_MID),
                        El.label().x(127).y(0).text("0").textColor(0xFFFFFFFF).fontSize(12).align(LvAlign.LEFT_MID),
                        El.label().x(W - 560).y(0).text(lnCol).textColor(0xFFFFFFFF).fontSize(12).align(LvAlign.LEFT_MID),
                        El.label().x(W - 450).y(0).text("Spaces: 4").textColor(0xFFFFFFFF).fontSize(12).align(LvAlign.LEFT_MID),
                        El.label().x(W - 370).y(0).text("UTF-8").textColor(0xFFFFFFFF).fontSize(12).align(LvAlign.LEFT_MID),
                        El.label().x(W - 300).y(0).text(lang).textColor(0xFFFFFFFF).fontSize(12).align(LvAlign.LEFT_MID),
                        statusBtn("Keyboard", W - 220, 80, () -> dispatch.accept(new EditorIntent.ToggleKeyboard())),
                        statusBtn(s.readOnly ? "Read-only: ON" : "Read-only: OFF", W - 130, 120,
                                () -> dispatch.accept(new EditorIntent.ToggleReadOnly())));
    }

    private static El statusBtn(String label, int x, int w, El.Handler onClick) {
        return El.button().x(x).y(0).width(w).height(STATUS_H).bgColor(DarkPlus.STATUSBAR_BG)
                .borderWidth(0).radius(0).padAll(0).onClicked(onClick)
                .children(El.label().text(label).textColor(0xFFFFFFFF).fontSize(12).align(LvAlign.CENTER));
    }

    // --- dropdown menu --------------------------------------------------------
    private static El menuDropdown(EditorState s, Consumer<EditorIntent> dispatch) {
        int mi = 0;
        for (int i = 0; i < MENUS.length; i++) if (MENUS[i].equals(s.openMenu)) mi = i;
        String[][] items = menuItems(s.openMenu);
        List<El> rows = new ArrayList<>();
        int y = 0;
        for (String[] it : items) {
            final String action = it[1];
            rows.add(El.button().x(0).y(y).width(190).height(26).bgColor(0xFF252526)
                    .borderWidth(0).radius(0).padAll(0)
                    .onClicked(() -> dispatch.accept(new EditorIntent.MenuAction(action)))
                    .children(El.label().x(14).y(0).text(it[0]).textColor(0xFFCCCCCC).fontSize(12)
                            .align(LvAlign.LEFT_MID)));
            y += 26;
        }
        return El.box().x(MENU_X[mi]).y(TITLE_H).width(190).height(Math.max(26, y))
                .bgColor(0xFF252526).borderWidth(1).borderColor(0xFF454545).padAll(0).scrollable(false)
                .children(rows.toArray(new El[0]));
    }

    private static String[][] menuItems(String menu) {
        switch (menu) {
            case "File": return new String[][]{{"New File", "newFile"}, {"Save", "save"},
                    {"Close Tab", "closeTab"}, {"Close All", "closeAll"}};
            case "Edit": return new String[][]{{"Undo", "undo"}, {"Redo", "redo"}};
            case "Selection": return new String[][]{{"Select All", "selectAll"}};
            case "View": return new String[][]{{"Toggle Sidebar", "toggleSidebar"},
                    {"Toggle Keyboard", "toggleKeyboard"}, {"Toggle Read-only", "toggleReadOnly"}};
            case "Go": return new String[][]{{"Go to Line...", "gotoLine"}};
            case "Run": return new String[][]{{"Start Debugging", "run"}};
            case "Terminal": return new String[][]{{"New Terminal", "terminal"}};
            case "Help": return new String[][]{{"About", "about"}};
            default: return new String[][]{};
        }
    }

    // --- keyboard -------------------------------------------------------------
    private static El keyboard(Doc d, int editorW) {
        return El.keyboard().width(editorW).height(KB_H).fontSize(16)
                .floating(true).align(LvAlign.BOTTOM_MID)
                .kbTarget(d.ctl.editorNode.id()).kbMode(io.lvjb.generated.LvKeyboardMode.MODE_TEXT_LOWER);
    }

    // --- helpers --------------------------------------------------------------
    private static El icon(String glyph, int px, int color) {
        return El.label().text(glyph).textColor(color).font(FontSpec.of("fa", px, FontSpec.NORMAL));
    }
    private static boolean isOpen(EditorState s, String name) {
        for (Doc d : s.docs) if (d.name.equals(name)) return true;
        return false;
    }
}