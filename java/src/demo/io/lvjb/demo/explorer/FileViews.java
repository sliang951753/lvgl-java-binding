package io.lvjb.demo.explorer;

import io.lvjb.demo.explorer.ExplorerState.ClipboardMode;
import io.lvjb.demo.explorer.ExplorerState.ExplorerTab;
import io.lvjb.demo.explorer.ExplorerState.ViewMode;
import io.lvjb.demo.explorer.FileOps.FileEntry;
import io.lvjb.demo.explorer.FileOps.SortBy;
import io.lvjb.generated.LvAlign;
import io.lvjb.generated.LvFlexAlign;
import io.lvjb.runtime.Color;
import io.lvjb.runtime.Layout;
import io.lvjb.runtime.PropId;
import io.lvjb.ui.El;
import io.lvjb.ui.LazyList;
import io.lvjb.ui.LazyListController;
import io.lvjb.ui.Remember;
import io.lvjb.ui.Theme;
import io.lvjb.ui.ThemeScope;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static io.lvjb.demo.explorer.ExplorerIcons.*;
import static io.lvjb.demo.explorer.ExplorerTheme.*;

/**
 * Left Navigation Pane (Quick Access + Drives) and Right File Pane
 * (Details view with sticky column headers + per-row touch Action Sheet button,
 * and Large Tiles touch grid view).
 *
 * <p>Small-screen support (480x272 embedded): the {@code compact} flag —
 * derived from the viewport in Win11ExplorerApp — trims pane padding, drops
 * the secondary Details columns (Date / Type / Size) down to Name + Menu,
 * and shrinks row height / badges / tiles. The sidebar collapse is handled
 * by the caller. With {@code compact == false} every dimension is exactly
 * the original desktop value, so larger resolutions are byte-identical.
 */
public final class FileViews {

    private FileViews() {}

    /** Independently scrollable left navigation pane (Quick Access + This PC drives). */
    public static El sidebar(ExplorerState state, ExplorerTab tab, int accent) {
        Theme t = ThemeScope.current();
        List<El> items = new ArrayList<>();

        items.add(styledText("Quick access", 12, true, secondaryText(t)).key("nav-hdr-qa"));
        for (Map.Entry<String, Path> e : state.quickAccess.entrySet()) {
            String label = e.getKey();
            Path path = e.getValue();
            boolean active = path.equals(tab.currentDir);
            String sym = "Home".equals(label) ? HOME
                    : ("Downloads".equals(label) ? DOWNLOAD : DIR);
            int iconCol = "Home".equals(label) || "Downloads".equals(label) ? accent : 0xFFE8B339;
            items.add(sidebarItem("qa-" + label, sym, iconCol, label, active, accent,
                    () -> state.navigate(path), t));
        }

        items.add(hDivider(dividerColor(t)).key("nav-div"));
        items.add(styledText("This PC", 12, true, secondaryText(t)).key("nav-hdr-pc"));
        for (int i = 0; i < state.drives.size(); i++) {
            Path root = state.drives.get(i);
            boolean active = root.equals(tab.currentDir);
            String label = "Local Disk (" + root.toString().replace("\\", "") + ")";
            items.add(sidebarItem("drv-" + i, DRIVE, accent, label, active, accent,
                    () -> state.navigate(root), t));
        }

        return El.column(4).key("exp-sidebar")
                .width(210).height(Layout.pct(100))
                .padAll(10).radius(0).borderWidth(0)
                .bgColor(chromeBg(t))
                .scrollable(true)
                .children(items.toArray(new El[0]));
    }

    /** Clickable flex-row sidebar item: non-clickable children so the entire 38px row responds. */
    private static El sidebarItem(String key, String sym, int iconCol, String label,
                                  boolean active, int accent, El.Handler onClick, Theme t) {
        return El.row(10).key(key)
                .width(Layout.pct(100)).height(38).padAll(8).radius(6)
                .bgColor(active ? selectedBg(t) : chromeBg(t))
                .borderWidth(0)
                .prop(PropId.CLICKABLE, 1)
                .transition(ANIM_BG)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(
                        El.box().width(3).height(16).radius(2).borderWidth(0)
                                .prop(PropId.CLICKABLE, 0)
                                .bgColor(active ? accent : (chromeBg(t) & 0x00FFFFFF)),
                        El.label().text(sym).textColor(iconCol),
                        styledText(label, 13, active, t.text).flexGrow(1));
    }

    /** Right main file pane (desktop dimensions). */
    public static El mainPane(ExplorerState state, ExplorerTab tab, int accent) {
        return mainPane(state, tab, accent, false);
    }

    /** Right main file pane: sticky header + scrollable Details list OR touch
     *  Tiles grid. {@code compact} trims padding for small screens. */
    public static El mainPane(ExplorerState state, ExplorerTab tab, int accent, boolean compact) {
        return mainPane(state, tab, accent, compact, compact ? 0 : Integer.MAX_VALUE);
    }

    /** As above with an explicit pane content width so a narrow desktop pane
     *  can drop the secondary Details columns (Name + Menu only). */
    public static El mainPane(ExplorerState state, ExplorerTab tab, int accent, boolean compact, int contentW) {
        Theme t = ThemeScope.current();
        int pad = compact ? 8 : 28;
        if (tab.loading) {
            return El.column(12).key("exp-main-loading")
                    .style(SURFACE_SLOT).flexGrow(1).fillMaxHeight().padAll(pad)
                    .mainAlign(LvFlexAlign.ALIGN_CENTER)
                    .crossAlign(LvFlexAlign.ALIGN_CENTER)
                    .scrollable(false).scrollbarMode(0)
                    .children(
                            El.spinner().size(compact ? 28 : 36),
                            styledText("Loading " + tab.title() + "...", compact ? 13 : 15, true, secondaryText(t)));
        }
        if (tab.error != null) {
            El err = El.column(12).key("exp-main-err")
                    .style(SURFACE_SLOT).flexGrow(1).height(Layout.pct(100)).padAll(pad)
                    .scrollable(false).scrollbarMode(0)
                    .children(
                            El.label().text(WARNING).textColor(0xFFC42B1C),
                            styledText(tab.error, 15, true, t.text),
                            El.button().height(36).padAll(10).bgColor(accent).radius(6)
                                    .onClicked(state::goUp)
                                    .children(styledText("Go to parent folder", 13, true, 0xFFFFFFFF).align(LvAlign.CENTER)));
            return err;
        }
        if (state.viewMode.get() == ViewMode.TILES) {
            return tilesPane(state, tab, accent, t, compact);
        }
        return detailsPane(state, tab, accent, t, compact, contentW);
    }

    /** Details view: sticky sortable column header + independently scrolling file list with per-row action button. */
    private static El detailsPane(ExplorerState state, ExplorerTab tab, int accent, Theme t, boolean compact, int contentW) {
        SortBy sort = state.sortBy.get();
        boolean asc = state.sortAsc.get();
        String arrow = asc ? " ^" : " v";

        // Compact drops Date / Type / Size columns (Name + Menu only) so the
        // name never gets squeezed off a narrow viewport. A narrow DESKTOP
        // viewport (sidebar still present, e.g. 640x480) likewise drops the
        // secondary columns once the pane is too slim to fit them plus a
        // usable Name column — otherwise Name collapses to a single letter.
        boolean showCols = !compact && contentW >= 560;
        List<El> hdrCells = new ArrayList<>();
        hdrCells.add(sortHdrBtn("Name" + (sort == SortBy.NAME ? arrow : ""),
                () -> state.toggleSort(SortBy.NAME), t, compact).key("exp-det-name-hdr").flexGrow(1));
        if (showCols) {
            hdrCells.add(sortHdrBtn("Date modified" + (sort == SortBy.MODIFIED ? arrow : ""),
                    () -> state.toggleSort(SortBy.MODIFIED), t, false).key("exp-det-date-hdr").width(142));
            hdrCells.add(styledText("Type", 12, true, secondaryText(t)).key("exp-det-type-hdr").width(106));
            hdrCells.add(sortHdrBtn("Size" + (sort == SortBy.SIZE ? arrow : ""),
                    () -> state.toggleSort(SortBy.SIZE), t, false).key("exp-det-size-hdr").width(80));
        }
        hdrCells.add(styledText("Menu", compact ? 10 : 11, true, secondaryText(t)).key("exp-det-menu-hdr").width(compact ? 34 : 40));

        El colHeader = El.row(compact ? 4 : 8).key("exp-det-hdr")
                .width(Layout.pct(100)).height(compact ? 28 : 36)
                .padAll(compact ? 4 : 8).radius(0).borderWidth(0)
                .bgColor(surfaceBg(t))
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(hdrCells.toArray(new El[0]));

        Path cutTarget = state.clipboardMode.get() == ClipboardMode.CUT ? state.clipboardPath.get() : null;
        El body;
        if (tab.entries.isEmpty()) {
            body = El.column(8).key("exp-empty").style(PLAIN_SLOT)
                    .width(Layout.pct(100)).flexGrow(1).height(Layout.pct(100)).padAll(compact ? 16 : 36)
                    .crossAlign(LvFlexAlign.ALIGN_CENTER)
                    .scrollable(false).scrollbarMode(0)
                    .children(
                            folderHeroCanvas(compact ? 40 : 54),
                            styledText("This folder is empty", compact ? 13 : 15, true, secondaryText(t)),
                            styledText("Tap '+ New Folder' to create one or 'Paste' to drop files here.",
                                    12, false, secondaryText(t)));
        } else {
            // Virtualized file list (Plan v2 LazyColumn): a directory with
            // thousands of entries mounts only the visible window + overscan,
            // so open/scroll cost is O(viewport), not O(entry count). Rows are
            // fixed height; the memo dep carries selection + cut state so the
            // highlight stays reactive while pure scrolling memo-skips.
            int rowH = compact ? 34 : 44;
            int stride = rowH + 3;                 // preserve the 3px row gap
            int badge = compact ? 22 : 28;
            int nameFont = compact ? 12 : 13;
            List<FileEntry> entries = tab.entries;
            // One shared controller per Details viewport: viewportH persists across
            // tab/dir changes (the reused viewport's size is unchanged, so no fresh
            // SIZE_CHANGED fires); bindView resets scroll to top on tab/dir change.
            LazyListController ctl = Remember.rememberValue(
                    "explorer-details-list", LazyListController::new);
            ctl.bindView(tab.id + "|" + tab.currentDir);
            El lazy = LazyList.column(ctl, entries.size(), stride, 2,
                    i -> entries.get(i).path.toString(),
                    i -> {
                        FileEntry e = entries.get(i);
                        return e.path.toString() + "|" + e.metadataLoaded + "|" + tab.selectedPath + "|" + cutTarget;
                    },
                    i -> {
                        FileEntry e = entries.get(i);
                        if (!e.metadataLoaded) state.ensureRangeLoaded(tab.id, i);
                        return El.column(0).height(stride).width(Layout.pct(100))
                                .bgColor(0x00000000).borderWidth(0).padAll(0).radius(0)
                                .scrollable(false)
                                .children(detailsRow(state, e, tab, t, compact,
                                        showCols, cutTarget, accent, rowH, badge, nameFont));
                    });
            body = El.box().key("exp-det-body").style(SURFACE_SLOT)
                    .flexGrow(1).width(Layout.pct(100))
                    .padAll(compact ? 4 : 8)
                    .scrollable(false).scrollbarMode(0)
                    .children(lazy);
        }

        El main = El.column(0).key("exp-main-det")
                .style(SURFACE_SLOT)
                .flexGrow(1).height(Layout.pct(100))
                .scrollable(false).scrollbarMode(0)
                .children(colHeader, hDivider(dividerColor(t)).key("exp-det-div"), body);
        // compact: the pane sits in the workspace ROW beside the tab rail, so
        // flexGrow(1) gives it the remaining width (no explicit width needed).
        return main;
    }

    /** One fixed-height Details row (badge + name + optional columns + action). */
    private static El detailsRow(ExplorerState state, FileEntry e, ExplorerTab tab, Theme t,
                                 boolean compact, boolean showCols, Path cutTarget, int accent,
                                 int rowH, int badge, int nameFont) {
        boolean selected = e.path.equals(tab.selectedPath);
        boolean isCut = e.path.equals(cutTarget);
        int nameCol = isCut ? secondaryText(t) : t.text;
        String displayName = isCut ? e.name + " (cut)" : e.name;

        El moreBtn = El.button().width(compact ? 30 : 36).height(compact ? 26 : 30).padAll(0).radius(6)
                .bgColor(selected ? surfaceBg(t) : hoverBg(t))
                .borderWidth(selected ? 1 : 0)
                .prop(PropId.BORDER_COLOR, Color.of(dividerColor(t)))
                .onClicked(() -> state.openActionSheet(e))
                .children(El.label().text(BARS).textColor(selected ? accent : secondaryText(t))
                        .align(LvAlign.CENTER));

        List<El> cells = new ArrayList<>();
        cells.add(fileBadge(e, badge));
        cells.add(styledText(displayName, nameFont, selected, nameCol).flexGrow(1));
        if (showCols) {
            String dateStr = e.metadataLoaded ? FileOps.formatDate(e.lastModifiedMs) : "...";
            String typeStr = e.metadataLoaded ? e.typeLabel : "";
            String sizeStr = !e.metadataLoaded ? "..." : (e.isDirectory ? "" : FileOps.formatSize(e.size));
            cells.add(styledText(dateStr, 12, false, secondaryText(t)).width(142));
            cells.add(styledText(typeStr, 12, false, secondaryText(t)).width(106));
            cells.add(styledText(sizeStr, 12, false, secondaryText(t)).width(80));
        }
        cells.add(moreBtn);

        return El.row(compact ? 6 : 10).key("row-" + e.path.toString())
                .style(selected ? ROW_SELECTED_SLOT : ROW_SLOT)
                .width(Layout.pct(100)).height(rowH)
                .prop(PropId.CLICKABLE, 1)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .onClicked(() -> state.tapEntry(e))
                .children(cells.toArray(new El[0]));
    }

    /** Touch-friendly Large Tiles grid view (virtualized via LazyList.grid: 4 cols desktop, 3 compact). */
    private static El tilesPane(ExplorerState state, ExplorerTab tab, int accent, Theme t, boolean compact) {
        Path cutTarget = state.clipboardMode.get() == ClipboardMode.CUT ? state.clipboardPath.get() : null;
        int tileH = compact ? 86 : 118;
        int badge = compact ? 34 : 46;

        if (tab.entries.isEmpty()) {
            return El.column(8).key("exp-main-tiles")
                    .style(SURFACE_SLOT)
                    .flexGrow(1).fillMaxHeight().padAll(compact ? 16 : 36)
                    .crossAlign(LvFlexAlign.ALIGN_CENTER)
                    .scrollable(false).scrollbarMode(0)
                    .children(
                            folderHeroCanvas(compact ? 40 : 54),
                            styledText("This folder is empty", compact ? 13 : 15, true, secondaryText(t)));
        }

        final int cols = compact ? 3 : 4;
        final List<FileEntry> entries = tab.entries;
        LazyListController ctl = Remember.rememberValue(
                "explorer-tiles-grid", LazyListController::new);
        ctl.bindView(tab.id + "|" + tab.currentDir + "|" + cols);
        El lazyGrid = LazyList.grid(ctl, entries.size(), cols, tileH, 10, 2,
                i -> entries.get(i).path.toString(),
                i -> {
                    FileEntry e = entries.get(i);
                    return e.path.toString() + "|" + e.metadataLoaded + "|" + tab.selectedPath + "|" + cutTarget;
                },
                i -> {
                    FileEntry e = entries.get(i);
                    if (!e.metadataLoaded) state.ensureRangeLoaded(tab.id, i);
                    boolean selected = e.path.equals(tab.selectedPath);
                    boolean isCut = e.path.equals(cutTarget);
                    String sub = !e.metadataLoaded ? "..." : (e.isDirectory ? "Folder" : FileOps.formatSize(e.size));
                    return El.column(6).key("tile-" + e.path.toString())
                            .style(selected ? TILE_SELECTED_SLOT : TILE_SLOT)
                            .fillMaxWidth().height(tileH)
                            .clickable(true).pressedOpa(200)
                            .mainAlign(LvFlexAlign.ALIGN_CENTER)
                            .crossAlign(LvFlexAlign.ALIGN_CENTER)
                            .scrollable(false).scrollbarMode(0)
                            .onClicked(() -> state.tapEntry(e))
                            .children(
                                    fileBadge(e, badge),
                                    styledText(truncate(e.name, compact ? 12 : 18), 12, selected, isCut ? secondaryText(t) : t.text),
                                    styledText(sub, 11, false, secondaryText(t)));
                });

        return El.box().key("exp-main-tiles")
                .style(SURFACE_SLOT)
                .flexGrow(1).fillMaxHeight()
                .padAll(compact ? 8 : 14)
                .scrollable(false).scrollbarMode(0)
                .children(lazyGrid);
    }

    private static El sortHdrBtn(String label, El.Handler onClick, Theme t, boolean compact) {
        return El.row(0).height(compact ? 22 : 26).padAll(4).radius(4)
                .bgColor(surfaceBg(t)).borderWidth(0)
                .prop(PropId.CLICKABLE, 1)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(styledText(label, compact ? 11 : 12, true, secondaryText(t)));
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 2) + "..";
    }
}
