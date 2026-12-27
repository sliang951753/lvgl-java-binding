package io.lvjb.demo.explorer;

import io.lvjb.demo.explorer.ExplorerState.ExplorerTab;
import io.lvjb.demo.explorer.ExplorerState.ModalDialog;
import io.lvjb.demo.explorer.FileOps.FileEntry;
import io.lvjb.demo.explorer.FileOps.FolderStats;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static io.lvjb.demo.explorer.ExplorerIcons.*;
import static io.lvjb.demo.explorer.ExplorerTheme.*;

/**
 * Declarative Fluent 2 modal dialogs for {@code Win11ExplorerApp}
 * (Jetpack Compose {@code AlertDialog} / {@code ModalBottomSheet} &amp; SwiftUI
 * {@code .confirmationDialog} / {@code .sheet} pattern):
 * <ul>
 *   <li><b>Touch Action Sheet</b> — direct touchscreen replacement for right-click context menus (44px touch rows).</li>
 *   <li><b>Properties</b> — vector file/folder hero icon, Name, Type, Location, Size + bytes,
 *       Contains stats (for folders), Modified date, and Read-only / Hidden attribute pills.</li>
 *   <li><b>New Folder</b> — touch-friendly preset chips + live target name preview.</li>
 *   <li><b>Rename</b> — quick rename suggestions + suffix toggles.</li>
 *   <li><b>Move to...</b> — one-tap destination picker (other open tabs, subfolders, parent, Quick Access).</li>
 *   <li><b>Delete Confirmation</b> — destructive red confirmation dialog.</li>
 * </ul>
 */
public final class ExplorerDialogs {

    private ExplorerDialogs() {}

    public static El render(ExplorerState state, ModalDialog dlg, int accent, int vw, int vh) {
        Theme t = ThemeScope.current();
        boolean compact = vw < 600 || vh < 380;
        switch (dlg.kind) {
            case ACTION_SHEET:   return actionSheetDialog(state, dlg.target, accent, vw, vh, t, compact);
            case PROPERTIES:     return propertiesDialog(state, dlg.target, dlg.folderStats, accent, vw, vh, t);
            case NEW_FOLDER:     return newFolderDialog(state, accent, vw, vh, t);
            case RENAME:         return renameDialog(state, dlg.target, accent, vw, vh, t);
            case MOVE_TO:        return moveToDialog(state, dlg.target, accent, vw, vh, t, compact);
            case CONFIRM_DELETE:
            default:             return deleteDialog(state, dlg.target, vw, vh, t);
        }
    }

    /**
     * Touch-friendly Action Sheet (SwiftUI {@code .confirmationDialog} / Compose
     * {@code ModalBottomSheet} style) — direct replacement for right-click context menus.
     */
    private static El actionSheetDialog(ExplorerState state, FileEntry e, int accent, int vw, int vh, Theme t, boolean compact) {
        List<El> rows = new ArrayList<>();
        rows.add(hstack(12).width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                fileHeroCanvas(e, compact ? 32 : 42),
                vstack(2).flexGrow(1).children(
                        styledText(e.name, compact ? 13 : 15, true, t.text),
                        styledText(e.isDirectory ? "File folder" : e.typeLabel + " • " + FileOps.formatSize(e.size),
                                12, false, secondaryText(t)))));
        rows.add(hDivider(dividerColor(t)));

        if (e.isDirectory) {
            rows.add(sheetRow(DIR, "Open folder", accent, () -> {
                state.dismissDialog();
                state.navigate(e.path);
            }, t, compact));
        }
        rows.add(sheetRow(CUT, "Cut", t.text, () -> {
            state.cutSelected();
            state.dismissDialog();
        }, t, compact));
        rows.add(sheetRow(COPY, "Copy", t.text, () -> {
            state.copySelected();
            state.dismissDialog();
        }, t, compact));
        rows.add(sheetRow(SHUFFLE, "Move to folder...", t.text, state::openMoveToDialog, t, compact));
        rows.add(sheetRow(EDIT, "Rename", t.text, state::openRenameDialog, t, compact));
        rows.add(sheetRow(SETTINGS, "Properties", t.text, state::openProperties, t, compact));
        rows.add(hDivider(dividerColor(t)));
        rows.add(sheetRow(TRASH, "Delete", 0xFFC42B1C, state::openDeleteDialog, t, compact));

        El body = vstack(compact ? 4 : 6).width(Layout.pct(100)).children(rows.toArray(new El[0]));
        return modalShell("exp-modal", "Actions", 400, body,
                null, accent, null, "Cancel", state::dismissDialog, vw, vh, t);
    }

    private static El sheetRow(String sym, String label, int tint, El.Handler onClick, Theme t, boolean compact) {
        return El.row(12).width(Layout.pct(100)).height(compact ? 34 : 42).padAll(compact ? 6 : 10).radius(6)
                .bgColor(hoverBg(t)).borderWidth(0)
                .prop(PropId.CLICKABLE, 1)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(
                        El.label().text(sym).textColor(tint).width(22),
                        styledText(label, compact ? 13 : 14, tint == 0xFFC42B1C, tint == 0xFFC42B1C ? tint : t.text).flexGrow(1));
    }

    private static El propertiesDialog(ExplorerState state, FileEntry e, FolderStats stats,
                                       int accent, int vw, int vh, Theme t) {
        String parentStr = e.path.getParent() != null ? e.path.getParent().toString() : e.path.toString();
        String sizeStr;
        if (e.isDirectory && stats != null) {
            sizeStr = FileOps.formatSize(stats.totalBytes) + " (" + stats.totalBytes + " bytes)"
                    + (stats.truncated ? " [500+ items]" : "");
        } else {
            sizeStr = FileOps.formatSize(e.size) + " (" + e.size + " bytes)";
        }

        List<El> rows = new ArrayList<>();
        rows.add(hstack(14).width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                fileHeroCanvas(e, 54),
                vstack(4).flexGrow(1).children(
                        styledText(e.name, 16, true, t.text),
                        styledText(e.typeLabel, 12, false, accent))));
        rows.add(hDivider(dividerColor(t)));
        rows.add(propRow("Type:", e.typeLabel, t));
        rows.add(propRow("Location:", parentStr, t));
        rows.add(propRow("Size:", sizeStr, t));
        if (e.isDirectory && stats != null) {
            rows.add(propRow("Contains:", stats.files + " Files, " + stats.folders + " Folders", t));
        }
        rows.add(propRow("Modified:", FileOps.formatDate(e.lastModifiedMs), t));
        rows.add(hDivider(dividerColor(t)));
        rows.add(hstack(8).width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                styledText("Attributes:", 12, true, secondaryText(t)).width(92),
                tagPill(e.writable ? "Read/Write" : "Read-only",
                        e.writable ? 0x26107C10 : 0x26CA5010,
                        e.writable ? 0xFF107C10 : 0xFFCA5010),
                tagPill(e.hidden ? "Hidden" : "Visible",
                        e.hidden ? 0x268764B8 : 0x226B7280,
                        e.hidden ? 0xFF8764B8 : secondaryText(t)),
                El.when(e.isDirectory, () -> tagPill("Directory", 0x26E8B339, 0xFFB8860B))));

        El body = vstack(8).width(Layout.pct(100)).children(rows.toArray(new El[0]));
        return modalShell("exp-modal", e.name + " Properties", 480, body,
                "OK", accent, state::dismissDialog, null, state::dismissDialog, vw, vh, t);
    }

    private static El newFolderDialog(ExplorerState state, int accent, int vw, int vh, Theme t) {
        String draft = state.dialogDraftName.get();
        String[] presets = { "New Folder", "Documents", "Assets", "Archive" };
        El[] chips = new El[presets.length];
        for (int i = 0; i < presets.length; i++) {
            String p = presets[i];
            boolean sel = p.equals(draft);
            chips[i] = chipBtn("nf-" + i, p, sel, accent, () -> state.dialogDraftName.set(p), t);
        }
        boolean kbOpen = state.keyboardOpen.get();
        El body = vstack(10).width(Layout.pct(100)).children(
                styledText("Create in: " + state.activeTab().currentDir, 12, false, secondaryText(t)),
                textInputField(draft, kbOpen, accent, () -> state.keyboardOpen.set(true), t),
                styledText("Quick touch presets:", 12, false, secondaryText(t)),
                hstack(8).width(Layout.pct(100)).children(chips[0], chips[1]),
                hstack(8).width(Layout.pct(100)).children(chips[2], chips[3]));

        return modalShell("exp-modal", "Create new folder", 440, body,
                "Create", accent, state::confirmNewFolder, "Cancel", state::dismissDialog,
                vw, vh, kbOpen, t);
    }

    private static El renameDialog(ExplorerState state, FileEntry target, int accent, int vw, int vh, Theme t) {
        String draft = state.dialogDraftName.get();
        String base = target.name;
        int dot = target.isDirectory ? -1 : base.lastIndexOf('.');
        String stem = dot > 0 ? base.substring(0, dot) : base;
        String ext = dot > 0 ? base.substring(dot) : "";

        String[] opts = {
                stem + "_v2" + ext,
                stem + "_backup" + ext,
                stem + "_final" + ext,
                base
        };
        El[] chips = new El[opts.length];
        for (int i = 0; i < opts.length; i++) {
            String cand = opts[i];
            chips[i] = chipBtn("rn-" + i, cand, cand.equals(draft), accent,
                    () -> state.dialogDraftName.set(cand), t);
        }
        boolean kbOpen = state.keyboardOpen.get();
        El body = vstack(10).width(Layout.pct(100)).children(
                styledText("Original: " + target.name, 12, false, secondaryText(t)),
                textInputField(draft, kbOpen, accent, () -> state.keyboardOpen.set(true), t),
                styledText("Tap a new name:", 12, false, secondaryText(t)),
                hstack(8).width(Layout.pct(100)).children(chips[0], chips[1]),
                hstack(8).width(Layout.pct(100)).children(chips[2], chips[3]));

        return modalShell("exp-modal", "Rename item", 440, body,
                "Rename", accent, state::confirmRename, "Cancel", state::dismissDialog,
                vw, vh, kbOpen, t);
    }

    /** Touch-friendly Move-to destination picker (replaces drag-and-drop / right-click Send To). */
    private static El moveToDialog(ExplorerState state, FileEntry target, int accent, int vw, int vh, Theme t, boolean compact) {
        ExplorerTab cur = state.activeTab();
        Map<String, Path> destinations = new LinkedHashMap<>();

        for (ExplorerTab tab : state.tabs.get()) {
            if (!tab.currentDir.equals(cur.currentDir)) {
                destinations.put("Tab: " + tab.title() + " (" + tab.currentDir + ")", tab.currentDir);
            }
        }
        for (FileEntry e : cur.entries) {
            if (e.isDirectory && !e.path.equals(target.path)) {
                destinations.put("Folder: " + e.name, e.path);
            }
        }
        if (cur.currentDir.getParent() != null) {
            destinations.put("Parent: " + FileOps.segmentLabel(cur.currentDir.getParent()), cur.currentDir.getParent());
        }
        for (Map.Entry<String, Path> qa : state.quickAccess.entrySet()) {
            if (!qa.getValue().equals(cur.currentDir)) {
                destinations.put(qa.getKey() + " (" + qa.getValue() + ")", qa.getValue());
            }
        }

        List<El> destButtons = new ArrayList<>();
        int idx = 0;
        for (Map.Entry<String, Path> d : destinations.entrySet()) {
            if (idx >= 8) break;
            Path dest = d.getValue();
            destButtons.add(El.row(10).key("mv-dst-" + idx++)
                    .width(Layout.pct(100)).height(compact ? 34 : 40).padAll(compact ? 6 : 10).radius(6)
                    .bgColor(hoverBg(t)).borderWidth(0)
                    .prop(PropId.CLICKABLE, 1)
                    .crossAlign(LvFlexAlign.ALIGN_CENTER)
                    .scrollable(false).scrollbarMode(0)
                    .onClicked(() -> state.moveSelectedTo(dest))
                    .children(
                            El.label().text(DIR).textColor(0xFFE8B339),
                            styledText(d.getKey(), 12, false, t.text).flexGrow(1)));
        }

        El list = El.column(6).width(Layout.pct(100)).height(compact ? 120 : 210)
                .style(PLAIN_SLOT).scrollable(true)
                .children(destButtons.toArray(new El[0]));

        El body = vstack(8).width(Layout.pct(100)).children(
                styledText("Move \"" + target.name + "\" to:", 13, true, t.text),
                list);

        return modalShell("exp-modal", "Move to folder", 460, body,
                null, accent, null, "Cancel", state::dismissDialog, vw, vh, t);
    }

    private static El deleteDialog(ExplorerState state, FileEntry target, int vw, int vh, Theme t) {
        El body = vstack(8).width(Layout.pct(100)).children(
                styledText("Are you sure you want to permanently delete \"" + target.name + "\"?",
                        13, true, t.text),
                styledText(target.isDirectory
                        ? "This folder and all files inside it will be permanently removed."
                        : "Size: " + FileOps.formatSize(target.size) + " • " + target.path,
                        12, false, secondaryText(t)));

        return modalShell("exp-modal", "Delete " + (target.isDirectory ? "folder" : "file"), 440, body,
                "Delete", 0xFFC42B1C, state::confirmDelete, "Cancel", state::dismissDialog, vw, vh, t);
    }

    private static El textInputField(String draft, boolean focused, int accent,
                                     El.Handler onFocus, Theme t) {
        String display = (draft == null || draft.isEmpty())
                ? (focused ? "|" : "Tap to type...")
                : (focused ? draft + "|" : draft);
        int textColor = (draft == null || draft.isEmpty()) && !focused ? secondaryText(t) : t.text;
        return El.row(8)
                .width(Layout.pct(100)).height(40)
                .padAll(8).radius(6)
                .bgColor(surfaceBg(t))
                .borderWidth(focused ? 2 : 1)
                .prop(PropId.BORDER_COLOR, Color.of(accent))
                .prop(PropId.CLICKABLE, 1)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .onClicked(onFocus)
                .children(
                        styledText(display, 14, true, textColor).flexGrow(1),
                        El.label().text("\uF11C").textColor(focused ? accent : secondaryText(t)));
    }

    // --- Reusable Fluent ContentDialog shell ---

    private static El modalShell(String key, String title, int width, El body,
                                 String primaryLabel, int primaryColor, El.Handler onPrimary,
                                 String secondaryLabel, El.Handler onDismiss,
                                 int vw, int vh, Theme t) {
        return modalShell(key, title, width, body, primaryLabel, primaryColor, onPrimary,
                secondaryLabel, onDismiss, vw, vh, false, t);
    }

    private static El modalShell(String key, String title, int width, El body,
                                 String primaryLabel, int primaryColor, El.Handler onPrimary,
                                 String secondaryLabel, El.Handler onDismiss,
                                 int vw, int vh, boolean shiftUpForKeyboard, Theme t) {
        // Small-screen (480x272) adaptation: cap the card to the viewport with
        // a margin, give it a bounded height and a SCROLLABLE content area so
        // tall dialogs (Action Sheet / Move-to / Properties) never overflow the
        // screen. Desktop keeps the original content-sized, non-scrolling card.
        boolean compact = vw < 600 || vh < 380;
        int cardW = compact ? Math.min(width, vw - 24) : width;
        int cardH = compact ? vh - 24 : Layout.contentSize();
        int contentPad = compact ? 12 : 22;
        int titleFont = compact ? 15 : 18;
        int footerPad = compact ? 8 : 14;
        int btnH = compact ? 30 : 36;

        int cardBg   = isDark(t) ? 0xFF2B2B2B : 0xFFFFFFFF;
        int footerBg = isDark(t) ? 0xFF202020 : 0xFFF3F3F3;

        El scrim = El.box().key(key + "-scrim")
                .width(Layout.pct(100)).height(Layout.pct(100)).padAll(0).radius(0).borderWidth(0)
                .bgColor(0x88000000)
                .prop(PropId.CLICKABLE, 1)
                .scrollable(false).scrollbarMode(0)
                .onClicked(onDismiss);

        // Pinned title + scrollable body: the title is a fixed first child of
        // the (non-scrolling) content column; only the inner body scrolls, so
        // the heading never scrolls away / clips on small screens. The column
        // gap keeps the original title->body spacing; desktop stays content-sized.
        El innerBody = El.column(0)
                .style(PLAIN_SLOT)
                .width(Layout.pct(100))
                .height(Layout.contentSize())
                .flexGrow(compact ? 1 : 0)
                .scrollable(compact)
                .children(body);

        El content = El.column(compact ? 8 : 12).key(key + "-body")
                .style(PLAIN_SLOT)
                .width(Layout.pct(100))
                .height(compact ? Layout.pct(100) : Layout.contentSize())
                .flexGrow(compact ? 1 : 0)
                .padAll(contentPad)
                .scrollable(false).scrollbarMode(0)
                .children(styledText(title, titleFont, true, t.text), innerBody);

        List<El> footerBtns = new ArrayList<>();
        if (primaryLabel != null && onPrimary != null) {
            footerBtns.add(El.row(0).key(key + "-ok").width(Layout.contentSize()).height(btnH).padAll(compact ? 8 : 12).radius(6)
                    .bgColor(primaryColor).borderWidth(0)
                    .prop(PropId.CLICKABLE, 1)
                    .mainAlign(LvFlexAlign.ALIGN_CENTER)
                    .crossAlign(LvFlexAlign.ALIGN_CENTER)
                    .scrollable(false).scrollbarMode(0)
                    .onClicked(onPrimary)
                    .children(styledText(primaryLabel, compact ? 12 : 13, true, 0xFFFFFFFF)));
        }
        if (secondaryLabel != null) {
            footerBtns.add(El.row(0).key(key + "-cancel").width(Layout.contentSize()).height(btnH).padAll(compact ? 8 : 12).radius(6)
                    .bgColor(cardBg).borderWidth(1)
                    .prop(PropId.BORDER_COLOR, Color.of(dividerColor(t)))
                    .prop(PropId.CLICKABLE, 1)
                    .mainAlign(LvFlexAlign.ALIGN_CENTER)
                    .crossAlign(LvFlexAlign.ALIGN_CENTER)
                    .scrollable(false).scrollbarMode(0)
                    .onClicked(onDismiss)
                    .children(styledText(secondaryLabel, compact ? 12 : 13, false, t.text)));
        }

        El footer = El.row(10).key(key + "-footer")
                .width(Layout.pct(100)).height(Layout.contentSize())
                .padAll(footerPad).radius(0).borderWidth(0)
                .bgColor(footerBg)
                .mainAlign(LvFlexAlign.ALIGN_END)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(footerBtns.toArray(new El[0]));

        El surface = El.column(0).key(key + "-surface")
                .width(cardW).height(cardH).padAll(0)
                .align(shiftUpForKeyboard ? LvAlign.TOP_MID : LvAlign.CENTER)
                .y(shiftUpForKeyboard ? 16 : 0)
                .bgColor(cardBg).radius(8)
                .borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(dividerColor(t)))
                .prop(PropId.SHADOW, StyleDescriptor.shadow(28, 0, 10, 0, Color.of(0xFF000000), 115))
                .prop(PropId.CLICKABLE, 1)
                .prop(PropId.ANIM_TIMELINE, ANIM_MODAL_ENTER)
                .prop(PropId.ANIM_PLAY, Transition.PLAYING)
                .scrollable(false).scrollbarMode(0)
                .children(content, hDivider(dividerColor(t)).key(key + "-div"), footer);

        return El.stack().key(key)
                .width(Layout.pct(100)).height(Layout.pct(100)).padAll(0)
                .style(PLAIN_SLOT)
                .scrollable(false).scrollbarMode(0)
                .children(scrim, surface);
    }

    private static El propRow(String label, String value, Theme t) {
        return hstack(8).width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                styledText(label, 12, true, secondaryText(t)).width(92),
                styledText(value, 12, false, t.text).flexGrow(1));
    }

    private static El chipBtn(String key, String label, boolean selected, int accent,
                              El.Handler onClick, Theme t) {
        return El.row(0).key(key).flexGrow(1).height(34).padAll(8).radius(6)
                .bgColor(selected ? accent : hoverBg(t))
                .borderWidth(0)
                .prop(PropId.CLICKABLE, 1)
                .mainAlign(LvFlexAlign.ALIGN_CENTER)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(styledText(label, 12, selected, selected ? 0xFFFFFFFF : t.text));
    }
}
