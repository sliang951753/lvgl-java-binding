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
import io.lvjb.runtime.StyleDescriptor;
import io.lvjb.runtime.Transition;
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
 *
 * <p>Small-screen support (480x272 embedded): each builder takes a
 * {@code compact} flag (derived from the viewport in Win11ExplorerApp).
 * Compact shrinks bar heights, button/pill sizes and fonts, shortens the
 * breadcrumb, and reduces the selection bar to the essential actions (the
 * full set stays reachable via the per-row Action Sheet). With
 * {@code compact == false} every dimension is exactly the original desktop
 * value, so larger resolutions are byte-identical.
 */
public final class ExplorerChrome {

    private ExplorerChrome() {}

    /** Top Windows 11 multi-tab strip (desktop dimensions). */
    public static El tabStrip(ExplorerState state, int accent) {
        return tabStrip(state, accent, false);
    }

    public static El tabStrip(ExplorerState state, int accent, boolean compact) {
        Theme t = ThemeScope.current();
        List<ExplorerTab> tabs = state.tabs.get();
        int activeId = state.activeTabId.get();
        boolean canClose = tabs.size() > 1;
        int tabW = compact ? 150 : 204;
        int tabH = compact ? 28 : 36;
        int btn = compact ? 28 : 36;
        int closeSz = compact ? 22 : 26;

        List<El> items = new ArrayList<>();
        for (ExplorerTab tab : tabs) {
            boolean active = tab.id == activeId;
            List<El> tabChildren = new ArrayList<>();
            tabChildren.add(El.label().text(DIR).textColor(0xFFE8B339));
            tabChildren.add(styledText(tab.title(), compact ? 12 : 13, active, t.text).flexGrow(1));
            if (canClose) {
                tabChildren.add(El.button().width(closeSz).height(closeSz).padAll(0).radius(4)
                        .bgColor(active ? tabActiveBg(t) : tabInactiveBg(t)).borderWidth(0)
                        .onClicked(() -> state.closeTab(tab.id))
                        .children(El.label().text(CLOSE).textColor(secondaryText(t)).align(LvAlign.CENTER)));
            }
            items.add(El.row(compact ? 5 : 8).key("exp-tab-" + tab.id)
                    .width(tabW).height(tabH).radius(6)
                    .padAll(compact ? 4 : 6)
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
        items.add(El.button().key("exp-tab-add").width(btn).height(btn).padAll(0).radius(6)
                .bgColor(chromeBg(t)).borderWidth(0)
                .onClicked(() -> state.openNewTab(null))
                .children(El.label().text(PLUS).textColor(t.text).align(LvAlign.CENTER)));

        // Spacer + Light/Dark theme toggle (vector moon/sun icon + label,
        // consistent with the compact side-rail toggle).
        items.add(El.spacer().key("exp-tab-sp").style(PLAIN_SLOT).height(1).flexGrow(1));
        boolean dark = state.darkMode.get();
        items.add(El.row(compact ? 4 : 6).key("exp-theme-btn")
                .width(Layout.contentSize()).height(compact ? 28 : 34).padAll(compact ? 5 : 8).radius(6)
                .bgColor(hoverBg(t)).borderWidth(0)
                .prop(PropId.CLICKABLE, 1)
                .mainAlign(LvFlexAlign.ALIGN_CENTER).crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .onClicked(() -> state.darkMode.set(!dark))
                .children(ExplorerIcons.themeIconCanvas(compact ? 16 : 18, dark, hoverBg(t)),
                        styledText(dark ? "Light mode" : "Dark mode", compact ? 11 : 12, false, t.text)));

        return El.row(6).key("exp-tabs")
                .width(Layout.pct(100)).height(compact ? 34 : 48)
                .padAll(compact ? 4 : 6).radius(0).borderWidth(0)
                .bgColor(chromeBg(t))
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(items.toArray(new El[0]));
    }

    /** Compact Edge-style vertical tabs: a narrow (40px) icon rail that is
     *  always visible (favicons + add + theme). The expand toggle slides out
     *  {@link #tabRailOverlay}, a named-tab panel that OVERLAYS the content
     *  with an animation. Desktop uses the horizontal {@link #tabStrip}. */
    public static El tabRail(ExplorerState state, int accent) {
        Theme t = ThemeScope.current();
        List<ExplorerTab> tabs = state.tabs.get();
        int activeId = state.activeTabId.get();

        List<El> items = new ArrayList<>();
        // expand toggle: slide the named panel out over the content
        items.add(El.button().key("exp-rail-toggle").width(32).height(26).padAll(0).radius(6)
                .bgColor(toolbarBg(t)).borderWidth(0)
                .onClicked(() -> state.tabRailExpanded.set(true))
                .children(El.label().text(RIGHT).textColor(t.text).align(LvAlign.CENTER)));
        for (ExplorerTab tab : tabs) {
            boolean active = tab.id == activeId;
            items.add(El.button().key("exp-rail-tab-" + tab.id).width(32).height(34).padAll(0).radius(6)
                    .bgColor(active ? selectedBg(t) : chromeBg(t))
                    .borderWidth(active ? 1 : 0)
                    .prop(PropId.BORDER_COLOR, Color.of(active ? accent : dividerColor(t)))
                    .prop(PropId.CLICKABLE, 1)
                    .transition(ANIM_BG)
                    .onClicked(() -> state.switchTab(tab.id))
                    .children(El.label().text(DIR).textColor(active ? accent : 0xFFE8B339).align(LvAlign.CENTER)));
        }
        // add tab
        items.add(El.button().key("exp-rail-add").width(32).height(30).padAll(0).radius(6)
                .bgColor(chromeBg(t)).borderWidth(0)
                .onClicked(() -> state.openNewTab(null))
                .children(El.label().text(PLUS).textColor(t.text).align(LvAlign.CENTER)));
        items.add(El.spacer().key("exp-rail-sp").style(PLAIN_SLOT).width(1).flexGrow(1));
        // theme toggle (D = switch to dark, L = switch to light)
        boolean dark = state.darkMode.get();
        items.add(El.button().key("exp-rail-theme").width(32).height(28).padAll(0).radius(6)
                .bgColor(hoverBg(t)).borderWidth(0)
                .onClicked(() -> state.darkMode.set(!dark))
                .children(ExplorerIcons.themeIconCanvas(20, dark, hoverBg(t)).prop(PropId.ALIGN, LvAlign.CENTER)));

        return El.column(4).key("exp-tab-rail")
                .width(40).height(Layout.pct(100))
                .padAll(3).radius(0).borderWidth(0)
                .bgColor(chromeBg(t))
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(true)
                .children(items.toArray(new El[0]));
    }

    /** Expanded Edge-style tab panel: slides out (ANIM_RAIL_ENTER width 40->180
     *  + fade) OVER the content with a dismiss scrim, listing each tab's icon
     *  + name. Shown only while {@code tabRailExpanded}; selecting a tab or
     *  tapping the scrim collapses it back to the icon rail. The panel is
     *  FLOATING so it overlays without resizing the content underneath. */
    public static El tabRailOverlay(ExplorerState state, int accent) {
        return El.when(state.tabRailExpanded.get(), () -> {
            Theme t = ThemeScope.current();
            List<ExplorerTab> tabs = state.tabs.get();
            int activeId = state.activeTabId.get();

            // Pinned collapse header (does NOT scroll with the tab list).
            El header = El.row(8).key("exp-rail-collapse").width(Layout.pct(100)).height(30).padAll(6).radius(6)
                    .bgColor(toolbarBg(t)).borderWidth(0).crossAlign(LvFlexAlign.ALIGN_CENTER)
                    .scrollable(false).scrollbarMode(0)
                    .onClicked(() -> state.tabRailExpanded.set(false))
                    .children(El.label().text(LEFT).textColor(t.text),
                            styledText("Tabs", 13, true, t.text).flexGrow(1));

            // Scrollable tab list (named tabs + New tab); only this region scrolls.
            List<El> tabRows = new ArrayList<>();
            for (ExplorerTab tab : tabs) {
                boolean active = tab.id == activeId;
                tabRows.add(El.row(8).key("exp-rail-name-" + tab.id).width(Layout.pct(100)).height(36).padAll(6).radius(6)
                        .bgColor(active ? selectedBg(t) : chromeBg(t))
                        .borderWidth(active ? 1 : 0)
                        .prop(PropId.BORDER_COLOR, Color.of(active ? accent : dividerColor(t)))
                        .prop(PropId.CLICKABLE, 1).crossAlign(LvFlexAlign.ALIGN_CENTER)
                        .transition(ANIM_BG)
                        .onClicked(() -> { state.switchTab(tab.id); state.tabRailExpanded.set(false); })
                        .children(El.label().text(DIR).textColor(active ? accent : 0xFFE8B339),
                                styledText(tab.title(), 13, active, t.text).flexGrow(1)));
            }
            tabRows.add(El.row(8).key("exp-rail-add-name").width(Layout.pct(100)).height(34).padAll(6).radius(6)
                    .bgColor(chromeBg(t)).borderWidth(0).crossAlign(LvFlexAlign.ALIGN_CENTER)
                    .onClicked(() -> { state.openNewTab(null); state.tabRailExpanded.set(false); })
                    .children(El.label().text(PLUS).textColor(t.text),
                            styledText("New tab", 13, false, t.text).flexGrow(1)));
            El list = El.column(4).key("exp-rail-list").style(PLAIN_SLOT)
                    .width(Layout.pct(100)).height(Layout.contentSize()).flexGrow(1)
                    .scrollable(true)
                    .children(tabRows.toArray(new El[0]));

            // Pinned theme footer (fixed position, vector moon/sun icon).
            boolean dark = state.darkMode.get();
            El footer = El.row(8).key("exp-rail-theme-name").width(Layout.pct(100)).height(34).padAll(6).radius(6)
                    .bgColor(hoverBg(t)).borderWidth(0).crossAlign(LvFlexAlign.ALIGN_CENTER)
                    .scrollable(false).scrollbarMode(0)
                    .onClicked(() -> state.darkMode.set(!dark))
                    .children(ExplorerIcons.themeIconCanvas(20, dark, hoverBg(t)),
                            styledText(dark ? "Light mode" : "Dark mode", 12, false, t.text).flexGrow(1));

            El panel = El.column(4).key("exp-rail-panel")
                    .width(180).height(Layout.pct(100)).padAll(6).radius(0)
                    .align(LvAlign.TOP_LEFT)
                    .bgColor(chromeBg(t))
                    .borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(dividerColor(t)))
                    .prop(PropId.FLOATING, 1)
                    .prop(PropId.SHADOW, StyleDescriptor.shadow(24, 4, 0, 0, Color.of(0xFF000000), 90))
                    .prop(PropId.ANIM_TIMELINE, ANIM_RAIL_ENTER)
                    .prop(PropId.ANIM_PLAY, Transition.PLAYING)
                    .scrollable(false).scrollbarMode(0)
                    .children(header, list, footer);

            El scrim = El.box().key("exp-rail-scrim")
                    .width(Layout.pct(100)).height(Layout.pct(100)).padAll(0).radius(0).borderWidth(0)
                    .bgColor(0x66000000).prop(PropId.CLICKABLE, 1)
                    .scrollable(false).scrollbarMode(0)
                    .onClicked(() -> state.tabRailExpanded.set(false));

            return El.stack().key("exp-rail-overlay")
                    .width(Layout.pct(100)).height(Layout.pct(100)).padAll(0)
                    .style(PLAIN_SLOT).scrollable(false).scrollbarMode(0)
                    .children(scrim, panel);
        });
    }

    /** Navigation buttons (Back / Forward / Up / Refresh) + Clickable Breadcrumb Address Bar. */
    public static El addressBar(ExplorerState state, ExplorerTab tab, int accent) {
        return addressBar(state, tab, accent, false);
    }

    public static El addressBar(ExplorerState state, ExplorerTab tab, int accent, boolean compact) {
        Theme t = ThemeScope.current();
        boolean canBack = !tab.backStack.isEmpty();
        boolean canFwd  = !tab.forwardStack.isEmpty();
        boolean canUp   = tab.currentDir.getParent() != null;

        List<Path> crumbs = FileOps.breadcrumbs(tab.currentDir);
        int start = Math.max(0, crumbs.size() - (compact ? 3 : 5));
        int crumbFont = compact ? 11 : 13;
        List<El> crumbEls = new ArrayList<>();
        if (start > 0) {
            crumbEls.add(styledText("...", crumbFont, false, secondaryText(t)));
            crumbEls.add(styledText(">", compact ? 10 : 12, false, secondaryText(t)));
        }
        for (int i = start; i < crumbs.size(); i++) {
            Path seg = crumbs.get(i);
            boolean isLast = (i == crumbs.size() - 1);
            if (i > start) {
                crumbEls.add(styledText(">", compact ? 10 : 12, false, secondaryText(t)));
            }
            crumbEls.add(El.row(0).width(Layout.contentSize()).height(compact ? 22 : 28).padAll(compact ? 4 : 6).radius(4)
                    .bgColor(isLast ? selectedBg(t) : surfaceBg(t)).borderWidth(0)
                    .prop(PropId.CLICKABLE, 1)
                    .mainAlign(LvFlexAlign.ALIGN_CENTER)
                    .crossAlign(LvFlexAlign.ALIGN_CENTER)
                    .scrollable(false).scrollbarMode(0)
                    .onClicked(() -> state.navigate(seg))
                    .children(styledText(FileOps.segmentLabel(seg), crumbFont, isLast, isLast ? accent : t.text)));
        }

        El breadcrumbBox = El.row(4).flexGrow(1).height(compact ? 28 : 36)
                .padAll(compact ? 3 : 4).radius(6)
                .bgColor(surfaceBg(t))
                .borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(dividerColor(t)))
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(true).scrollbarMode(0)
                .children(crumbEls.toArray(new El[0]));

        return El.row(6).key("exp-addr")
                .style(CHROME_BAR_SLOT)
                .width(Layout.pct(100)).height(compact ? 34 : 48)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(
                        navIconBtn(LEFT, canBack, state::goBack, t, compact),
                        navIconBtn(RIGHT, canFwd, state::goForward, t, compact),
                        navIconBtn(UP, canUp, state::goUp, t, compact),
                        navIconBtn(REFRESH, true, state::refresh, t, compact),
                        folderHeroCanvas(compact ? 20 : 26),
                        breadcrumbBox);
    }

    /**
     * Clean, grouped Primary Command Bar (always visible):
     * {@code + New Folder} | Clipboard ({@code Paste} + clear) | {@code Folder Info} | Segmented {@code Details / Tiles}.
     */
    public static El commandBar(ExplorerState state, ExplorerTab tab, int accent) {
        return commandBar(state, tab, accent, false);
    }

    public static El commandBar(ExplorerState state, ExplorerTab tab, int accent, boolean compact) {
        Theme t = ThemeScope.current();
        ClipboardMode cm = state.clipboardMode.get();
        boolean hasClip = cm != ClipboardMode.NONE && state.clipboardPath.get() != null;
        boolean isTiles = state.viewMode.get() == ViewMode.TILES;

        String pasteLabel = hasClip
                ? (cm == ClipboardMode.CUT ? "Paste (Move)" : "Paste copy")
                : "Paste";

        El viewSwitch = El.row(2).key("cmd-view-seg")
                .width(Layout.contentSize()).height(compact ? 28 : 36).padAll(compact ? 2 : 3).radius(6)
                .bgColor(chromeBg(t))
                .borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(dividerColor(t)))
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(
                        segBtn("seg-det", LIST, "Details", !isTiles, accent,
                                () -> state.viewMode.set(ViewMode.DETAILS), t, compact),
                        segBtn("seg-tiles", IMAGE, "Tiles", isTiles, accent,
                                () -> state.viewMode.set(ViewMode.TILES), t, compact));

        int divH = compact ? 18 : 22;
        List<El> items = new ArrayList<>();
        items.add(actionPill("cmd-new", PLUS, "New Folder", true,
                accent, 0xFFFFFFFF, 0xFFFFFFFF, 0, state::openNewFolderDialog, t, compact));
        items.add(vDivider(dividerColor(t), divH).key("cmd-v1"));
        items.add(actionPill("cmd-paste", PASTE, pasteLabel, hasClip,
                hasClip ? accent : toolbarBg(t),
                hasClip ? 0xFFFFFFFF : disabledText(t),
                hasClip ? 0xFFFFFFFF : disabledText(t),
                hasClip ? 0 : 1,
                state::pasteHere, t, compact));
        if (hasClip) {
            items.add(El.button().key("cmd-clip-clear").width(compact ? 28 : 32).height(compact ? 28 : 34).padAll(0).radius(6)
                    .bgColor(hoverBg(t)).borderWidth(0)
                    .onClicked(state::clearClipboard)
                    .children(El.label().text(CLOSE).textColor(secondaryText(t)).align(LvAlign.CENTER)));
        }
        items.add(vDivider(dividerColor(t), divH).key("cmd-v2"));
        items.add(actionPill("cmd-finfo", SETTINGS, "Folder info", true,
                toolbarBg(t), t.text, t.text, 1, state::openFolderProperties, t, compact));
        items.add(El.spacer().key("cmd-sp").style(PLAIN_SLOT).height(1).flexGrow(1));
        items.add(viewSwitch);

        return El.row(compact ? 5 : 8).key("exp-cmd")
                .style(CHROME_BAR_SLOT)
                .width(Layout.pct(100)).height(compact ? 38 : 50)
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
        return selectionBar(state, tab, accent, false);
    }

    public static El selectionBar(ExplorerState state, ExplorerTab tab, int accent, boolean compact) {
        Theme t = ThemeScope.current();
        FileEntry sel = tab.selectedEntry();
        if (sel == null) return null;

        int divH = compact ? 18 : 22;
        List<El> items = new ArrayList<>();
        items.add(fileBadge(sel, compact ? 20 : 24).key("sel-ico"));
        items.add(styledText(truncate(sel.name, compact ? 12 : 22), compact ? 12 : 13, true, accent).key("sel-name"));
        items.add(vDivider(dividerColor(t), divH).key("sel-v1"));

        if (sel.isDirectory) {
            items.add(actionPill("sel-open", DIR, "Open", true,
                    accent, 0xFFFFFFFF, 0xFFFFFFFF, 0, state::openSelected, t, compact));
        }
        items.add(actionPill("sel-cut", CUT, "Cut", true,
                surfaceBg(t), t.text, t.text, 1, state::cutSelected, t, compact));
        items.add(actionPill("sel-copy", COPY, "Copy", true,
                surfaceBg(t), t.text, t.text, 1, state::copySelected, t, compact));
        // Compact keeps the essentials; Move/Rename/Properties stay reachable
        // via the per-row Action Sheet so the bar fits a narrow viewport.
        if (!compact) {
            items.add(actionPill("sel-move", SHUFFLE, "Move to", true,
                    surfaceBg(t), t.text, t.text, 1, state::openMoveToDialog, t, false));
            items.add(actionPill("sel-rename", EDIT, "Rename", true,
                    surfaceBg(t), t.text, t.text, 1, state::openRenameDialog, t, false));
            items.add(actionPill("sel-props", SETTINGS, "Properties", true,
                    surfaceBg(t), t.text, t.text, 1, state::openProperties, t, false));
        }
        items.add(actionPill("sel-del", TRASH, "Delete", true,
                surfaceBg(t), 0xFFC42B1C, 0xFFC42B1C, 1, state::openDeleteDialog, t, compact));

        items.add(El.spacer().key("sel-sp").style(PLAIN_SLOT).height(1).flexGrow(1));
        items.add(El.button().key("sel-clear").width(compact ? 28 : 32).height(compact ? 28 : 32).padAll(0).radius(6)
                .bgColor(surfaceBg(t)).borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(dividerColor(t)))
                .onClicked(state::clearSelection)
                .children(El.label().text(CLOSE).textColor(secondaryText(t)).align(LvAlign.CENTER)));

        return El.row(compact ? 5 : 8).key("exp-sel-bar")
                .width(Layout.pct(100)).height(compact ? 38 : 50)
                .padAll(compact ? 4 : 8).radius(0).borderWidth(0)
                .bgColor(selectedBg(t))
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(items.toArray(new El[0]));
    }

    /** Bottom Status Bar showing item counts, clipboard status, font info, and last action. */
    public static El statusBar(ExplorerState state, ExplorerTab tab, int accent) {
        return statusBar(state, tab, accent, false);
    }

    public static El statusBar(ExplorerState state, ExplorerTab tab, int accent, boolean compact) {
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

        int font = compact ? 10 : 12;
        List<El> kids = new ArrayList<>();
        kids.add(styledText(countText + selText, font, false, t.text));
        if (!clipText.isEmpty())
            kids.add(styledText("• " + clipText, font, true, accent));
        kids.add(El.spacer().style(PLAIN_SLOT).height(1).flexGrow(1));
        kids.add(styledText(state.statusMessage.get(), font, false, secondaryText(t)));
        if (!compact)   // font indicator is desktop-only chrome
            kids.add(styledText("• " + ExplorerTheme.loadedFontName(), 11, false, secondaryText(t)));

        return El.row(compact ? 6 : 12).key("exp-status")
                .width(Layout.pct(100)).height(compact ? 22 : 30)
                .padAll(compact ? 3 : 6).radius(0).borderWidth(0)
                .bgColor(chromeBg(t))
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(kids.toArray(new El[0]));
    }

    /** Centered square navigation icon button (36x34 desktop, 28x26 compact). */
    private static El navIconBtn(String sym, boolean enabled, El.Handler onClick, Theme t, boolean compact) {
        return El.button().width(compact ? 28 : 36).height(compact ? 26 : 34).padAll(0).radius(6)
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
                                 El.Handler onClick, Theme t, boolean compact) {
        List<El> kids = new ArrayList<>();
        if (sym != null) {
            kids.add(El.label().text(sym).textColor(iconColor));
        }
        kids.add(styledText(label, compact ? 11 : 12, bg != toolbarBg(t) && bg != surfaceBg(t) && bg != hoverBg(t), textColor));

        El row = El.row(compact ? 4 : 6).key(key)
                .width(Layout.contentSize()).height(compact ? 28 : 34).padAll(compact ? 5 : 8).radius(6)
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
                             int accent, El.Handler onClick, Theme t, boolean compact) {
        return El.row(compact ? 4 : 5).key(key)
                .width(Layout.contentSize()).height(compact ? 24 : 28).padAll(compact ? 4 : 6).radius(4)
                .bgColor(active ? surfaceBg(t) : chromeBg(t))
                .borderWidth(0)
                .prop(PropId.CLICKABLE, 1)
                .mainAlign(LvFlexAlign.ALIGN_CENTER)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(
                        El.label().text(sym).textColor(active ? accent : secondaryText(t)),
                        styledText(label, compact ? 11 : 12, active, active ? t.text : secondaryText(t)));
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 2) + "..";
    }
}
