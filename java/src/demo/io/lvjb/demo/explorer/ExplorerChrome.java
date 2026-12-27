package io.lvjb.demo.explorer;

import io.lvjb.demo.explorer.ExplorerState.ClipboardMode;
import io.lvjb.demo.explorer.ExplorerState.ExplorerTab;
import io.lvjb.demo.explorer.ExplorerState.ViewMode;
import io.lvjb.demo.explorer.FileOps.FileEntry;
import io.lvjb.generated.LvAlign;
import io.lvjb.generated.LvFlexAlign;
import io.lvjb.runtime.Color;
import io.lvjb.runtime.Layout;
import io.lvjb.runtime.PropId;
import io.lvjb.ui.El;
import io.lvjb.ui.Theme;
import io.lvjb.ui.ThemeScope;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static io.lvjb.demo.explorer.ExplorerIcons.*;
import static io.lvjb.demo.explorer.ExplorerTheme.*;

/**
 * Windows 11 File Explorer top chrome and bottom status bar:
 * <ul>
 *   <li><b>Tab Strip</b> — multi-tab bar with centered folder icon, close button, {@code +} new tab, and Light/Dark toggle.</li>
 *   <li><b>Navigation &amp; Breadcrumb Bar</b> — centered touch-sized Back / Forward / Up / Refresh + clickable path segments.</li>
 *   <li><b>Grouped Primary Command Bar</b> — clean Win11 toolbar: {@code + New Folder} | Clipboard ({@code Paste} + clear) | {@code Folder Info} | Segmented {@code Details / Tiles} toggle.</li>
 *   <li><b>Contextual Selection Bar</b> — appears cleanly when an item is selected, putting all item actions ({@code Open}, {@code Cut}, {@code Copy}, {@code Move to}, {@code Rename}, {@code Properties}, {@code Delete}) one tap away.</li>
 *   <li><b>Status Bar</b> — item count, selected item summary, clipboard badge, TTF font indicator, and action feedback.</li>
 * </ul>
 */
public final class ExplorerChrome {

    private ExplorerChrome() {}

    /** Top Windows 11 multi-tab strip. */
    public static El tabStrip(ExplorerState state, int accent) {
        Theme t = ThemeScope.current();
        List<ExplorerTab> tabs = state.tabs.get();
        int activeId = state.activeTabId.get();
        boolean canClose = tabs.size() > 1;

        List<El> items = new ArrayList<>();
        for (ExplorerTab tab : tabs) {
            boolean active = tab.id == activeId;
            List<El> tabChildren = new ArrayList<>();
            tabChildren.add(El.label().text(DIR).textColor(0xFFE8B339));
            tabChildren.add(styledText(tab.title(), 13, active, t.text).flexGrow(1));
            if (canClose) {
                tabChildren.add(El.button().width(26).height(26).padAll(0).radius(4)
                        .bgColor(active ? tabActiveBg(t) : tabInactiveBg(t)).borderWidth(0)
                        .onClicked(() -> state.closeTab(tab.id))
                        .children(El.label().text(CLOSE).textColor(secondaryText(t)).align(LvAlign.CENTER)));
            }
            items.add(El.row(8).key("exp-tab-" + tab.id)
                    .width(204).height(36).radius(6)
                    .padAll(6)
                    .bgColor(active ? tabActiveBg(t) : tabInactiveBg(t))
                    .borderWidth(active ? 1 : 0)
                    .prop(PropId.BORDER_COLOR, Color.of(dividerColor(t)))
                    .prop(PropId.CLICKABLE, 1)
                    .transition(ANIM_BG)
                    .crossAlign(LvFlexAlign.ALIGN_CENTER)
                    .scrollable(false).scrollbarMode(0)
                    .onClicked(() -> state.switchTab(tab.id))
                    .children(tabChildren.toArray(new El[0])));
        }

        // "+" Add Tab button (centered symbol)
        items.add(El.button().key("exp-tab-add").width(36).height(36).padAll(0).radius(6)
                .bgColor(chromeBg(t)).borderWidth(0)
                .onClicked(() -> state.openNewTab(null))
                .children(El.label().text(PLUS).textColor(t.text).align(LvAlign.CENTER)));

        // Spacer + Light/Dark theme toggle
        items.add(El.spacer().key("exp-tab-sp").style(PLAIN_SLOT).height(1).flexGrow(1));
        boolean dark = state.darkMode.get();
        items.add(actionPill("exp-theme-btn", null, dark ? "Light mode" : "Dark mode",
                true, hoverBg(t), t.text, t.text, 0, () -> state.darkMode.set(!dark), t));

        return El.row(6).key("exp-tabs")
                .width(Layout.pct(100)).height(48)
                .padAll(6).radius(0).borderWidth(0)
                .bgColor(chromeBg(t))
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(items.toArray(new El[0]));
    }

    /** Navigation buttons (Back / Forward / Up / Refresh) + Clickable Breadcrumb Address Bar. */
    public static El addressBar(ExplorerState state, ExplorerTab tab, int accent) {
        Theme t = ThemeScope.current();
        boolean canBack = !tab.backStack.isEmpty();
        boolean canFwd  = !tab.forwardStack.isEmpty();
        boolean canUp   = tab.currentDir.getParent() != null;

        List<Path> crumbs = FileOps.breadcrumbs(tab.currentDir);
        int start = Math.max(0, crumbs.size() - 5);
        List<El> crumbEls = new ArrayList<>();
        if (start > 0) {
            crumbEls.add(styledText("...", 13, false, secondaryText(t)));
            crumbEls.add(styledText(">", 12, false, secondaryText(t)));
        }
        for (int i = start; i < crumbs.size(); i++) {
            Path seg = crumbs.get(i);
            boolean isLast = (i == crumbs.size() - 1);
            if (i > start) {
                crumbEls.add(styledText(">", 12, false, secondaryText(t)));
            }
            crumbEls.add(El.row(0).width(Layout.contentSize()).height(28).padAll(6).radius(4)
                    .bgColor(isLast ? selectedBg(t) : surfaceBg(t)).borderWidth(0)
                    .prop(PropId.CLICKABLE, 1)
                    .mainAlign(LvFlexAlign.ALIGN_CENTER)
                    .crossAlign(LvFlexAlign.ALIGN_CENTER)
                    .scrollable(false).scrollbarMode(0)
                    .onClicked(() -> state.navigate(seg))
                    .children(styledText(FileOps.segmentLabel(seg), 13, isLast, isLast ? accent : t.text)));
        }

        El breadcrumbBox = El.row(4).flexGrow(1).height(36)
                .padAll(4).radius(6)
                .bgColor(surfaceBg(t))
                .borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(dividerColor(t)))
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(true).scrollbarMode(0)
                .children(crumbEls.toArray(new El[0]));

        return El.row(6).key("exp-addr")
                .style(CHROME_BAR_SLOT)
                .width(Layout.pct(100)).height(48)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(
                        navIconBtn(LEFT, canBack, state::goBack, t),
                        navIconBtn(RIGHT, canFwd, state::goForward, t),
                        navIconBtn(UP, canUp, state::goUp, t),
                        navIconBtn(REFRESH, true, state::refresh, t),
                        folderHeroCanvas(26),
                        breadcrumbBox);
    }

    /**
     * Clean, grouped Primary Command Bar (always visible):
     * {@code + New Folder} | Clipboard ({@code Paste} + clear) | {@code Folder Info} | Segmented {@code Details / Tiles}.
     */
    public static El commandBar(ExplorerState state, ExplorerTab tab, int accent) {
        Theme t = ThemeScope.current();
        ClipboardMode cm = state.clipboardMode.get();
        boolean hasClip = cm != ClipboardMode.NONE && state.clipboardPath.get() != null;
        boolean isTiles = state.viewMode.get() == ViewMode.TILES;

        String pasteLabel = hasClip
                ? (cm == ClipboardMode.CUT ? "Paste (Move)" : "Paste copy")
                : "Paste";

        El viewSwitch = El.row(2).key("cmd-view-seg")
                .width(Layout.contentSize()).height(36).padAll(3).radius(6)
                .bgColor(chromeBg(t))
                .borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(dividerColor(t)))
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(
                        segBtn("seg-det", LIST, "Details", !isTiles, accent,
                                () -> state.viewMode.set(ViewMode.DETAILS), t),
                        segBtn("seg-tiles", IMAGE, "Tiles", isTiles, accent,
                                () -> state.viewMode.set(ViewMode.TILES), t));

        List<El> items = new ArrayList<>();
        items.add(actionPill("cmd-new", PLUS, "New Folder", true,
                accent, 0xFFFFFFFF, 0xFFFFFFFF, 0, state::openNewFolderDialog, t));
        items.add(vDivider(dividerColor(t), 22).key("cmd-v1"));
        items.add(actionPill("cmd-paste", PASTE, pasteLabel, hasClip,
                hasClip ? accent : toolbarBg(t),
                hasClip ? 0xFFFFFFFF : disabledText(t),
                hasClip ? 0xFFFFFFFF : disabledText(t),
                hasClip ? 0 : 1,
                state::pasteHere, t));
        if (hasClip) {
            items.add(El.button().key("cmd-clip-clear").width(32).height(34).padAll(0).radius(6)
                    .bgColor(hoverBg(t)).borderWidth(0)
                    .onClicked(state::clearClipboard)
                    .children(El.label().text(CLOSE).textColor(secondaryText(t)).align(LvAlign.CENTER)));
        }
        items.add(vDivider(dividerColor(t), 22).key("cmd-v2"));
        items.add(actionPill("cmd-finfo", SETTINGS, "Folder info", true,
                toolbarBg(t), t.text, t.text, 1, state::openFolderProperties, t));
        items.add(El.spacer().key("cmd-sp").style(PLAIN_SLOT).height(1).flexGrow(1));
        items.add(viewSwitch);

        return El.row(8).key("exp-cmd")
                .style(CHROME_BAR_SLOT)
                .width(Layout.pct(100)).height(50)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(items.toArray(new El[0]));
    }

    /**
     * Touch-friendly Contextual Selection Bar — appears cleanly only when an
     * item is selected, replacing right-click context menus with spacious,
     * centered touch buttons scoped to the selected item.
     */
    public static El selectionBar(ExplorerState state, ExplorerTab tab, int accent) {
        Theme t = ThemeScope.current();
        FileEntry sel = tab.selectedEntry();
        if (sel == null) return null;

        List<El> items = new ArrayList<>();
        items.add(fileBadge(sel, 24).key("sel-ico"));
        items.add(styledText(truncate(sel.name, 22), 13, true, accent).key("sel-name"));
        items.add(vDivider(dividerColor(t), 22).key("sel-v1"));

        if (sel.isDirectory) {
            items.add(actionPill("sel-open", DIR, "Open", true,
                    accent, 0xFFFFFFFF, 0xFFFFFFFF, 0, state::openSelected, t));
        }
        items.add(actionPill("sel-cut", CUT, "Cut", true,
                surfaceBg(t), t.text, t.text, 1, state::cutSelected, t));
        items.add(actionPill("sel-copy", COPY, "Copy", true,
                surfaceBg(t), t.text, t.text, 1, state::copySelected, t));
        items.add(actionPill("sel-move", SHUFFLE, "Move to", true,
                surfaceBg(t), t.text, t.text, 1, state::openMoveToDialog, t));
        items.add(actionPill("sel-rename", EDIT, "Rename", true,
                surfaceBg(t), t.text, t.text, 1, state::openRenameDialog, t));
        items.add(actionPill("sel-props", SETTINGS, "Properties", true,
                surfaceBg(t), t.text, t.text, 1, state::openProperties, t));
        items.add(actionPill("sel-del", TRASH, "Delete", true,
                surfaceBg(t), 0xFFC42B1C, 0xFFC42B1C, 1, state::openDeleteDialog, t));

        items.add(El.spacer().key("sel-sp").style(PLAIN_SLOT).height(1).flexGrow(1));
        items.add(El.button().key("sel-clear").width(32).height(32).padAll(0).radius(6)
                .bgColor(surfaceBg(t)).borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(dividerColor(t)))
                .onClicked(state::clearSelection)
                .children(El.label().text(CLOSE).textColor(secondaryText(t)).align(LvAlign.CENTER)));

        return El.row(8).key("exp-sel-bar")
                .width(Layout.pct(100)).height(50)
                .padAll(8).radius(0).borderWidth(0)
                .bgColor(selectedBg(t))
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(items.toArray(new El[0]));
    }

    /** Bottom Status Bar showing item counts, clipboard status, font info, and last action. */
    public static El statusBar(ExplorerState state, ExplorerTab tab, int accent) {
        Theme t = ThemeScope.current();
        FileEntry sel = tab.selectedEntry();
        String countText = tab.totalEntries + (tab.totalEntries == 1 ? " item" : " items")
                + (tab.totalEntries > tab.entries.size() ? " (showing " + tab.entries.size() + ")" : "");
        String selText = sel == null ? ""
                : "  |  " + sel.name + (sel.isDirectory ? " (Folder)" : " (" + FileOps.formatSize(sel.size) + ")");

        ClipboardMode cm = state.clipboardMode.get();
        String clipText = cm == ClipboardMode.NONE || state.clipboardPath.get() == null ? ""
                : (cm == ClipboardMode.COPY ? "Clipboard: Copy " : "Clipboard: Cut ")
                  + FileOps.segmentLabel(state.clipboardPath.get());

        return El.row(12).key("exp-status")
                .width(Layout.pct(100)).height(30)
                .padAll(6).radius(0).borderWidth(0)
                .bgColor(chromeBg(t))
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(
                        styledText(countText + selText, 12, false, t.text),
                        El.when(!clipText.isEmpty(), () -> styledText("• " + clipText, 12, true, accent)),
                        El.spacer().style(PLAIN_SLOT).height(1).flexGrow(1),
                        styledText(state.statusMessage.get(), 12, false, secondaryText(t)),
                        styledText("• " + ExplorerTheme.loadedFontName(), 11, false, secondaryText(t)));
    }

    /** Centered square navigation icon button (36x34). */
    private static El navIconBtn(String sym, boolean enabled, El.Handler onClick, Theme t) {
        return El.button().width(36).height(34).padAll(0).radius(6)
                .bgColor(toolbarBg(t)).borderWidth(0)
                .onClicked(enabled ? onClick : () -> {})
                .children(El.label().text(sym)
                        .textColor(enabled ? t.text : disabledText(t))
                        .align(LvAlign.CENTER));
    }

    /**
     * Clickable flex-row pill button: icon + label are direct non-clickable
     * children centered via flex mainAlign/crossAlign — zero click swallowing
     * and pixel-accurate alignment.
     */
    private static El actionPill(String key, String sym, String label, boolean enabled,
                                 int bg, int iconColor, int textColor, int borderW,
                                 El.Handler onClick, Theme t) {
        List<El> kids = new ArrayList<>();
        if (sym != null) {
            kids.add(El.label().text(sym).textColor(iconColor));
        }
        kids.add(styledText(label, 12, bg != toolbarBg(t) && bg != surfaceBg(t) && bg != hoverBg(t), textColor));

        El row = El.row(6).key(key)
                .width(Layout.contentSize()).height(34).padAll(8).radius(6)
                .bgColor(bg)
                .borderWidth(borderW)
                .prop(PropId.BORDER_COLOR, Color.of(enabled ? dividerColor(t) : (dividerColor(t) & 0x00FFFFFF) | 0x44000000))
                .prop(PropId.CLICKABLE, enabled ? 1 : 0)
                .mainAlign(LvFlexAlign.ALIGN_CENTER)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(kids.toArray(new El[0]));
        return enabled ? row.onClicked(onClick) : row;
    }

    /** Segmented view-mode button (Details | Tiles). */
    private static El segBtn(String key, String sym, String label, boolean active,
                             int accent, El.Handler onClick, Theme t) {
        return El.row(5).key(key)
                .width(Layout.contentSize()).height(28).padAll(6).radius(4)
                .bgColor(active ? surfaceBg(t) : chromeBg(t))
                .borderWidth(0)
                .prop(PropId.CLICKABLE, 1)
                .mainAlign(LvFlexAlign.ALIGN_CENTER)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(
                        El.label().text(sym).textColor(active ? accent : secondaryText(t)),
                        styledText(label, 12, active, active ? t.text : secondaryText(t)));
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 2) + "..";
    }
}
