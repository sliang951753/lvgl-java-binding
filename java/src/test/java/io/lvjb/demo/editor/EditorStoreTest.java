package io.lvjb.demo.editor;

import io.lvjb.demo.editor.EditorState.Doc;
import io.lvjb.ui.KeyCode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Lesson 158: pure MVI contract tests for {@link EditorStore} — zero native library,
 * zero UI (guideline Rule 5 / §5 checklist). Every transition is driven by a typed
 * intent and asserted on the immutable snapshot.
 */
class EditorStoreTest {
    private static EditorState s(EditorStore st) { return st.state().peek(); }

    @Test void initialStateHasNoOpenDocs() {
        EditorStore st = new EditorStore();
        assertEquals(-1, s(st).active);
        assertTrue(s(st).docs.isEmpty());
        assertNull(s(st).activeDoc());
        assertTrue(s(st).sidebarVisible);
        assertFalse(s(st).keyboardVisible);
    }

    @Test void openFileAddsDocAndActivates() {
        EditorStore st = new EditorStore();
        st.dispatch(new EditorIntent.OpenFile(0));
        assertEquals(1, s(st).docs.size());
        assertEquals(0, s(st).active);
        assertEquals("Main.java", s(st).activeDoc().name);
    }

    @Test void openSameFileActivatesWithoutDuplicate() {
        EditorStore st = new EditorStore();
        st.dispatch(new EditorIntent.OpenFile(0));
        st.dispatch(new EditorIntent.OpenFile(1));
        st.dispatch(new EditorIntent.OpenFile(0));   // already open
        assertEquals(2, s(st).docs.size());
        assertEquals(0, s(st).active);
    }

    @Test void multiDocumentTabsAccumulate() {
        EditorStore st = new EditorStore();
        st.dispatch(new EditorIntent.OpenFile(0));
        st.dispatch(new EditorIntent.OpenFile(2));
        st.dispatch(new EditorIntent.OpenFile(4));
        assertEquals(3, s(st).docs.size());
        assertEquals(2, s(st).active);
        assertEquals("main.py", s(st).activeDoc().name);
    }

    @Test void activateAndCloseTab() {
        EditorStore st = new EditorStore();
        st.dispatch(new EditorIntent.OpenFile(0));
        st.dispatch(new EditorIntent.OpenFile(1));
        st.dispatch(new EditorIntent.OpenFile(2));
        st.dispatch(new EditorIntent.ActivateTab(0));
        assertEquals(0, s(st).active);
        st.dispatch(new EditorIntent.CloseTab(1));
        assertEquals(2, s(st).docs.size());
        // closing all empties the editor
        st.dispatch(new EditorIntent.MenuAction("closeAll"));
        assertTrue(s(st).docs.isEmpty());
        assertEquals(-1, s(st).active);
    }

    @Test void keyEditUpdatesBufferAndProjections() {
        EditorStore st = new EditorStore();
        st.dispatch(new EditorIntent.OpenFile(0));
        st.dispatch(new EditorIntent.SetCursor(0, 0, false));
        long seq0 = s(st).activeDoc().editSeq;
        st.dispatch(new EditorIntent.Key('Z'));
        Doc d = s(st).activeDoc();
        assertEquals('Z', d.model.lineText(0).charAt(0));
        assertEquals(1, d.cursorCol);
        assertEquals(seq0 + 1, d.editSeq);
        st.dispatch(new EditorIntent.Key(KeyCode.BACKSPACE));
        assertNotEquals('Z', s(st).activeDoc().model.lineText(0).charAt(0));
    }

    @Test void readOnlyBlocksEditsButNotNavigation() {
        EditorStore st = new EditorStore();
        st.dispatch(new EditorIntent.OpenFile(0));
        st.dispatch(new EditorIntent.ToggleReadOnly());
        assertTrue(s(st).readOnly);
        st.dispatch(new EditorIntent.SetCursor(0, 0, false));
        String before = s(st).activeDoc().model.lineText(0);
        st.dispatch(new EditorIntent.Key('q'));
        assertEquals(before, s(st).activeDoc().model.lineText(0));
        st.dispatch(new EditorIntent.Key(KeyCode.RIGHT));   // navigation still works
        assertEquals(1, s(st).activeDoc().cursorCol);
    }

    @Test void menuToggleAndActionDismiss() {
        EditorStore st = new EditorStore();
        st.dispatch(new EditorIntent.OpenFile(0));
        st.dispatch(new EditorIntent.ToggleMenu("File"));
        assertEquals("File", s(st).openMenu);
        st.dispatch(new EditorIntent.ToggleMenu("File"));   // toggle closes
        assertNull(s(st).openMenu);
        st.dispatch(new EditorIntent.ToggleMenu("Edit"));
        st.dispatch(new EditorIntent.MenuAction("undo"));
        assertNull(s(st).openMenu);                          // action dismisses menu
    }

    @Test void navigationDismissesOpenMenu() {
        EditorStore st = new EditorStore();
        st.dispatch(new EditorIntent.OpenFile(0));
        st.dispatch(new EditorIntent.ToggleMenu("View"));
        st.dispatch(new EditorIntent.Key(KeyCode.RIGHT));
        assertNull(s(st).openMenu);
    }

    @Test void toggleKeyboardAndEscHide() {
        EditorStore st = new EditorStore();
        st.dispatch(new EditorIntent.OpenFile(0));
        st.dispatch(new EditorIntent.ToggleKeyboard());
        assertTrue(s(st).keyboardVisible);
        st.dispatch(new EditorIntent.Key(KeyCode.ESC));
        assertFalse(s(st).keyboardVisible);
    }

    @Test void activitySwitchShowsSidebar() {
        EditorStore st = new EditorStore();
        st.dispatch(new EditorIntent.ToggleSidebar());
        assertFalse(s(st).sidebarVisible);
        st.dispatch(new EditorIntent.SetActivity(1));
        assertEquals(1, s(st).activity);
        assertTrue(s(st).sidebarVisible);
    }

    @Test void newFileAndSelectAll() {
        EditorStore st = new EditorStore();
        st.dispatch(new EditorIntent.MenuAction("newFile"));
        assertEquals(1, s(st).docs.size());
        assertTrue(s(st).activeDoc().name.startsWith("Untitled-"));
        st.dispatch(new EditorIntent.OpenFile(0));
        st.dispatch(new EditorIntent.MenuAction("selectAll"));
        assertTrue(s(st).activeDoc().model.hasSelection());
    }

    @Test void undoRedoViaMenu() {
        EditorStore st = new EditorStore();
        st.dispatch(new EditorIntent.OpenFile(0));
        st.dispatch(new EditorIntent.SetCursor(0, 0, false));
        st.dispatch(new EditorIntent.Key('X'));
        assertEquals('X', s(st).activeDoc().model.lineText(0).charAt(0));
        st.dispatch(new EditorIntent.MenuAction("undo"));
        assertNotEquals('X', s(st).activeDoc().model.lineText(0).charAt(0));
        st.dispatch(new EditorIntent.MenuAction("redo"));
        assertEquals('X', s(st).activeDoc().model.lineText(0).charAt(0));
    }

    @Test void snapshotIsValueObjectAndDedupsNoOp() {
        EditorStore st = new EditorStore();
        st.dispatch(new EditorIntent.OpenFile(0));
        EditorState before = s(st);
        st.dispatch(new EditorIntent.ActivateTab(0));   // no observable change
        assertSame(before, s(st));                       // State.set deduped by value (Rule 4)
        assertEquals(before, s(st));
    }

    @Test void distinctSnapshotsAreUnequal() {
        EditorStore st = new EditorStore();
        st.dispatch(new EditorIntent.OpenFile(0));
        EditorState a = s(st);
        st.dispatch(new EditorIntent.ToggleReadOnly());
        EditorState b = s(st);
        assertNotEquals(a, b);
        assertNotSame(a, b);
    }

    @Test void equalProjectionsEqualAcrossIndependentStores() {
        // value semantics: same observable content => equal snapshots, even though the
        // underlying mutable buffers are distinct instances (render caches, not identity)
        EditorStore a = new EditorStore(); a.dispatch(new EditorIntent.OpenFile(0));
        EditorStore b = new EditorStore(); b.dispatch(new EditorIntent.OpenFile(0));
        assertEquals(s(a), s(b));
        assertEquals(s(a).hashCode(), s(b).hashCode());
    }

    @Test void docsListIsUnmodifiable() {
        EditorStore st = new EditorStore();
        st.dispatch(new EditorIntent.OpenFile(0));
        assertThrows(UnsupportedOperationException.class, () -> s(st).docs.add(null));
    }

    // --- lesson 159: functional menus / Save / Go to Line / About / panels ----
    @Test void savePersistsViaFileOpsAndShowsToast() {
        InMemoryFileOps ops = new InMemoryFileOps();
        EditorStore st = new EditorStore(ops);
        st.dispatch(new EditorIntent.OpenFile(0));
        st.dispatch(new EditorIntent.MenuAction("save"));
        assertEquals("Main.java", ops.lastSavedName());
        assertNotNull(ops.content("Main.java"));
        assertEquals("Saved Main.java", s(st).toast);
        // editing clears the toast
        st.dispatch(new EditorIntent.SetCursor(0, 0, false));
        st.dispatch(new EditorIntent.Key('x'));
        assertNull(s(st).toast);
    }

    @Test void goToLineKeypadAndConfirm() {
        EditorStore st = new EditorStore();
        st.dispatch(new EditorIntent.OpenFile(0));
        st.dispatch(new EditorIntent.MenuAction("gotoLine"));
        assertTrue(s(st).gotoLineVisible);
        st.dispatch(new EditorIntent.GotoLineInput("1"));
        st.dispatch(new EditorIntent.GotoLineInput("0"));
        assertEquals("10", s(st).gotoLineText);
        st.dispatch(new EditorIntent.GotoLineInput("back"));
        assertEquals("1", s(st).gotoLineText);
        st.dispatch(new EditorIntent.GotoLineInput("2"));   // "12"
        st.dispatch(new EditorIntent.GotoLineConfirm());
        assertFalse(s(st).gotoLineVisible);
        assertEquals(11, s(st).activeDoc().cursorLine);     // line 12 -> index 11
        assertEquals("Ln 12", s(st).toast);
    }

    @Test void goToLineClampsAndCancelDismisses() {
        EditorStore st = new EditorStore();
        st.dispatch(new EditorIntent.OpenFile(0));
        int lc = s(st).activeDoc().model.lineCount();
        st.dispatch(new EditorIntent.MenuAction("gotoLine"));
        st.dispatch(new EditorIntent.GotoLineInput("9"));
        st.dispatch(new EditorIntent.GotoLineInput("9"));
        st.dispatch(new EditorIntent.GotoLineInput("9"));   // 999 > lineCount
        st.dispatch(new EditorIntent.GotoLineConfirm());
        assertEquals(lc - 1, s(st).activeDoc().cursorLine); // clamped to last line
        st.dispatch(new EditorIntent.MenuAction("gotoLine"));
        st.dispatch(new EditorIntent.DismissDialog());
        assertFalse(s(st).gotoLineVisible);
        assertEquals("", s(st).gotoLineText);
    }

    @Test void aboutModalOpenAndDismiss() {
        EditorStore st = new EditorStore();
        st.dispatch(new EditorIntent.MenuAction("about"));
        assertTrue(s(st).aboutVisible);
        st.dispatch(new EditorIntent.DismissDialog());
        assertFalse(s(st).aboutVisible);
    }

    @Test void runAndTerminalPanelsToggleWithContent() {
        EditorStore st = new EditorStore();
        st.dispatch(new EditorIntent.OpenFile(0));   // Java
        st.dispatch(new EditorIntent.MenuAction("run"));
        assertEquals("output", s(st).bottomPanel);
        assertTrue(s(st).panelText.contains("javac"));
        st.dispatch(new EditorIntent.MenuAction("run"));   // toggle off
        assertNull(s(st).bottomPanel);
        st.dispatch(new EditorIntent.MenuAction("terminal"));
        assertEquals("terminal", s(st).bottomPanel);
        assertTrue(s(st).panelText.contains("lvjb-editor"));
        st.dispatch(new EditorIntent.TogglePanel("terminal"));
        assertNull(s(st).bottomPanel);
    }

    // --- Fluent UI 2 overhaul MVI contracts (lesson 164) ---------------------
    @Test void toggleThemeSwitchesDarkAndLightAndUpdatesPalette() {
        EditorStore st = new EditorStore();
        st.dispatch(new EditorIntent.OpenFile(0));
        assertTrue(s(st).darkMode);
        int darkBg = s(st).activeDoc().ctl.bg;
        st.dispatch(new EditorIntent.ToggleTheme());
        assertFalse(s(st).darkMode);
        assertNotEquals(darkBg, s(st).activeDoc().ctl.bg);
        st.dispatch(new EditorIntent.ToggleTheme());
        assertTrue(s(st).darkMode);
        assertEquals(darkBg, s(st).activeDoc().ctl.bg);
    }

    @Test void dirtyTrackingAndGitCommitClearDirty() {
        InMemoryFileOps ops = new InMemoryFileOps();
        EditorStore st = new EditorStore(ops);
        st.dispatch(new EditorIntent.OpenFile(0));
        assertFalse(s(st).activeDoc().isDirty());
        assertEquals(0, s(st).dirtyDocCount());
        st.dispatch(new EditorIntent.Key('A'));
        assertTrue(s(st).activeDoc().isDirty());
        assertEquals(1, s(st).dirtyDocCount());
        st.dispatch(new EditorIntent.GitCommitAll());
        assertFalse(s(st).activeDoc().isDirty());
        assertEquals(0, s(st).dirtyDocCount());
        assertEquals(1, s(st).commitCount);
        assertEquals("Main.java", ops.lastSavedName());
    }

    @Test void explorerInlineRenameAndDeleteSyncViaFileOps() {
        InMemoryFileOps ops = new InMemoryFileOps();
        EditorStore st = new EditorStore(ops);
        st.dispatch(new EditorIntent.OpenFile(0));
        st.dispatch(new EditorIntent.MenuAction("save"));
        st.dispatch(new EditorIntent.StartRename(0));
        assertEquals(0, s(st).renamingFileIndex);
        st.dispatch(new EditorIntent.UpdateRenameText("App.java"));
        st.dispatch(new EditorIntent.CommitRename());
        assertEquals(-1, s(st).renamingFileIndex);
        assertEquals("App.java", s(st).activeDoc().name);
        assertEquals("App.java", s(st).workspaceNames.get(0));
        assertNotNull(ops.content("App.java"));
        // delete file closes its open tab
        st.dispatch(new EditorIntent.DeleteFile(0));
        assertTrue(s(st).docs.isEmpty());
        assertNull(ops.content("App.java"));
    }

    @Test void splitEditorOpensTwoIndependentPanes() {
        EditorStore st = new EditorStore();
        st.dispatch(new EditorIntent.OpenFile(0));
        st.dispatch(new EditorIntent.OpenFile(1));
        assertFalse(s(st).splitOpen);
        st.dispatch(new EditorIntent.ToggleSplit());
        assertTrue(s(st).splitOpen);
        assertEquals(1, s(st).focusedPane);
        assertNotEquals(s(st).active, s(st).splitDocIndex);
        st.dispatch(new EditorIntent.ToggleSplit());
        assertFalse(s(st).splitOpen);
        assertEquals(0, s(st).focusedPane);
    }

    @Test void commandPaletteFuzzySearchAndExecution() {
        EditorStore st = new EditorStore();
        st.dispatch(new EditorIntent.OpenFile(0));
        st.dispatch(new EditorIntent.OpenCommandPalette(">theme"));
        assertTrue(s(st).commandPaletteOpen);
        assertFalse(EditorStore.filterCommands(s(st).commandQuery, s(st).workspaceNames).isEmpty());
        st.dispatch(new EditorIntent.ExecuteCommand("cmd:toggleTheme"));
        assertFalse(s(st).commandPaletteOpen);
        assertFalse(s(st).darkMode);
    }

    @Test void findAndReplaceWithOptionsAndReplaceAll() {
        EditorStore st = new EditorStore();
        st.dispatch(new EditorIntent.OpenFile(0));
        st.dispatch(new EditorIntent.OpenFind(true));
        st.dispatch(new EditorIntent.UpdateFindQuery("count"));
        int hits = s(st).findMatchCount;
        assertTrue(hits >= 3, "expected multiple 'count' hits, got " + hits);
        st.dispatch(new EditorIntent.FindStep(1));
        assertEquals(1, s(st).findMatchIndex);
        st.dispatch(new EditorIntent.UpdateReplaceQuery("total"));
        st.dispatch(new EditorIntent.ReplaceAll());
        assertEquals(0, s(st).findMatchCount);
        assertTrue(s(st).activeDoc().model.text().contains("total"));
        st.dispatch(new EditorIntent.CloseFind());
        assertFalse(s(st).findOpen);
    }

    @Test void sidebarSearchAndJumpToLocation() {
        EditorStore st = new EditorStore();
        st.dispatch(new EditorIntent.UpdateSidebarSearch("Counter"));
        assertFalse(s(st).searchResults.isEmpty());
        EditorState.SearchHit first = s(st).searchResults.get(0);
        st.dispatch(new EditorIntent.JumpToLocation(first.fileName, first.line, first.col));
        assertEquals(first.fileName, s(st).activeDoc().name);
        assertEquals(first.line, s(st).activeDoc().cursorLine);
    }

    @Test void statusBarFlyoutsUpdateBranchIndentEncodingLanguageAndFontSize() {
        EditorStore st = new EditorStore();
        st.dispatch(new EditorIntent.OpenFile(0));
        st.dispatch(new EditorIntent.SelectBranch("develop"));
        assertEquals("develop", s(st).gitBranch);
        st.dispatch(new EditorIntent.CreateBranch("feat/test"));
        assertEquals("feat/test", s(st).gitBranch);
        assertTrue(s(st).gitBranches.contains("feat/test"));
        st.dispatch(new EditorIntent.SetIndent(2, false));
        assertEquals(2, s(st).activeDoc().indentSpaces);
        assertFalse(s(st).activeDoc().useSpaces);
        st.dispatch(new EditorIntent.SetEncoding("UTF-16 LE"));
        assertEquals("UTF-16 LE", s(st).activeDoc().encoding);
        st.dispatch(new EditorIntent.SetLanguage("Python"));
        assertEquals("Python", s(st).activeDoc().lang);
        st.dispatch(new EditorIntent.SetEditorFontSize(20));
        assertEquals(20, s(st).editorFontSize);
    }

    @Test void intelliSenseTriggersOnDotAndInsertsCompletion() {
        EditorStore st = new EditorStore();
        st.dispatch(new EditorIntent.OpenFile(0));
        st.dispatch(new EditorIntent.SetCursor(0, 0, false));
        st.dispatch(new EditorIntent.Key('.'));
        assertTrue(s(st).intelliSenseOpen);
        assertFalse(s(st).intelliSenseItems.isEmpty());
        String expectedInsert = s(st).intelliSenseItems.get(0).insertText;
        st.dispatch(new EditorIntent.AcceptIntelliSense(0));
        assertFalse(s(st).intelliSenseOpen);
        assertTrue(s(st).activeDoc().model.lineText(0).startsWith("." + expectedInsert));
    }

    @Test void selectionIsReplacedOnTypingAndBackspace() {
        EditorStore st = new EditorStore();
        st.dispatch(new EditorIntent.OpenFile(0));
        st.dispatch(new EditorIntent.SetCursor(0, 0, false));
        st.dispatch(new EditorIntent.SetCursor(0, 7, true)); // select "package"
        assertTrue(s(st).activeDoc().model.hasSelection());
        st.dispatch(new EditorIntent.Key('X'));
        assertFalse(s(st).activeDoc().model.hasSelection());
        assertTrue(s(st).activeDoc().model.lineText(0).startsWith("X demo;"));
    }

    @Test void largeBenchmarkExceedsFullRenderMaxForVirtualization() {
        EditorStore st = new EditorStore();
        st.dispatch(new EditorIntent.OpenFile(5)); // LargeBenchmark.java
        assertEquals("LargeBenchmark.java", s(st).activeDoc().name);
        assertTrue(s(st).activeDoc().model.lineCount() > RichEditView.FULL_RENDER_MAX);
    }

    @Test void localFileOpsOpensFolderAndSingleFileParentDir(@TempDir Path tempDir) throws Exception {
        Path sub = Files.createDirectory(tempDir.resolve("src"));
        Path f = sub.resolve("Hello.java");
        Files.write(f, "public class Hello {\n    // TODO fix\n}\n".getBytes(StandardCharsets.UTF_8));

        // 1. Open folder -> starts on Welcome Screen (0 open docs) with real listing
        EditorStore st = new EditorStore(new LocalFileOps(tempDir));
        assertTrue(s(st).docs.isEmpty());
        assertEquals(tempDir.toAbsolutePath().normalize().toString(), s(st).workspaceDir);
        assertTrue(s(st).workspaceNames.contains("src"));

        // 2. Open single file -> workspace switches to its parent dir AND file opens
        st.dispatch(new EditorIntent.OpenLocalPath(f.toString()));
        assertEquals(sub.toAbsolutePath().normalize().toString(), s(st).workspaceDir);
        assertEquals(1, s(st).docs.size());
        assertEquals("Hello.java", s(st).activeDoc().name);
        // Real DocumentAnalyzer detects the TODO warning
        assertTrue(s(st).warningCount() >= 1);

        // 3. Edit + Save writes real bytes back to disk
        st.dispatch(new EditorIntent.SetCursor(0, 0, false));
        st.dispatch(new EditorIntent.Key('/'));
        st.dispatch(new EditorIntent.Key('/'));
        st.dispatch(new EditorIntent.MenuAction("save"));
        String onDisk = new String(Files.readAllBytes(f), StandardCharsets.UTF_8);
        assertTrue(onDisk.startsWith("//public class Hello"));
    }

    @Test void newlineThenTypeAndHomeEndAndLineWrap() {
        EditorStore st = new EditorStore();
        st.dispatch(new EditorIntent.OpenFile(0));
        st.dispatch(new EditorIntent.SetCursor(0, 13, false)); // end of "package demo;"
        st.dispatch(new EditorIntent.Key(KeyCode.ENTER));
        st.dispatch(new EditorIntent.Key('A'));
        st.dispatch(new EditorIntent.Key('B'));
        assertEquals(1, s(st).activeDoc().cursorLine);
        assertEquals(2, s(st).activeDoc().cursorCol);
        assertEquals("AB", s(st).activeDoc().model.lineText(1));
        st.dispatch(new EditorIntent.Key(KeyCode.HOME));
        assertEquals(0, s(st).activeDoc().cursorCol);
        st.dispatch(new EditorIntent.Key(KeyCode.END));
        assertEquals(2, s(st).activeDoc().cursorCol);
        // LEFT from col 0 wraps to end of line 0
        st.dispatch(new EditorIntent.Key(KeyCode.HOME));
        st.dispatch(new EditorIntent.Key(KeyCode.LEFT));
        assertEquals(0, s(st).activeDoc().cursorLine);
        assertEquals(13, s(st).activeDoc().cursorCol);
    }

    @Test void realProblemsDetectUnclosedBrace() {
        EditorStore st = new EditorStore();
        st.dispatch(new EditorIntent.OpenFile(0));
        assertEquals(0, s(st).errorCount());
        st.dispatch(new EditorIntent.SetCursor(0, 0, false));
        st.dispatch(new EditorIntent.Key('{')); // unmatched brace
        assertTrue(s(st).errorCount() >= 1);
    }

    @Test void workspaceRootCannotNavigateAboveRoot(@TempDir Path tempDir) throws Exception {
        Path sub = Files.createDirectory(tempDir.resolve("nested"));
        EditorStore st = new EditorStore(new LocalFileOps(tempDir));
        String root = s(st).workspaceRoot;
        assertEquals(root, s(st).workspaceDir);
        // Attempt to go up at root -> blocked!
        st.dispatch(new EditorIntent.NavigateUpDir());
        assertEquals(root, s(st).workspaceDir);
        // Enter subfolder -> allowed; go back up -> stops at root
        st.dispatch(new EditorIntent.OpenFile(0)); // "nested"
        assertEquals(sub.toAbsolutePath().normalize().toString(), s(st).workspaceDir);
        st.dispatch(new EditorIntent.NavigateUpDir());
        assertEquals(root, s(st).workspaceDir);
        st.dispatch(new EditorIntent.NavigateUpDir());
        assertEquals(root, s(st).workspaceDir);
    }

    @Test void selectVsScrollModeToggleUpdatesControllers() {
        EditorStore st = new EditorStore();
        st.dispatch(new EditorIntent.OpenFile(0));
        assertFalse(s(st).selectMode);
        assertFalse(s(st).activeDoc().ctl.dragSelect);
        st.dispatch(new EditorIntent.ToggleSelectMode());
        assertTrue(s(st).selectMode);
        assertTrue(s(st).activeDoc().ctl.dragSelect);
        st.dispatch(new EditorIntent.ToggleSelectMode());
        assertFalse(s(st).selectMode);
        assertFalse(s(st).activeDoc().ctl.dragSelect);
    }

    @Test void newFileDialogSelectsTypeAndCreatesTemplate() {
        EditorStore st = new EditorStore();
        st.dispatch(new EditorIntent.OpenNewFileDialog());
        assertTrue(s(st).newFileVisible);
        assertEquals("Java", s(st).newFileLang);
        st.dispatch(new EditorIntent.UpdateNewFileName("Demo.java"));
        st.dispatch(new EditorIntent.SelectNewFileType("Python"));
        assertEquals("Python", s(st).newFileLang);
        assertEquals("Demo.py", s(st).newFileName);
        st.dispatch(new EditorIntent.ConfirmNewFile());
        assertFalse(s(st).newFileVisible);
        assertEquals("Demo.py", s(st).activeDoc().name);
        assertEquals("Python", s(st).activeDoc().lang);
        assertTrue(s(st).activeDoc().model.text().contains("def main():"));
    }

    @Test void interactiveTerminalRunsRealCommandAndClear(@TempDir Path tempDir) {
        EditorStore st = new EditorStore(new LocalFileOps(tempDir));
        st.dispatch(new EditorIntent.TogglePanel("terminal"));
        st.dispatch(new EditorIntent.UpdateTerminalInput("echo hello-lvjb"));
        st.dispatch(new EditorIntent.RunTerminalCommand());
        assertTrue(s(st).terminalLog.contains("hello-lvjb"));
        st.dispatch(new EditorIntent.UpdateTerminalInput("clear"));
        st.dispatch(new EditorIntent.RunTerminalCommand());
        assertEquals("", s(st).terminalLog);
    }

    @Test void terminalDirectKeyTypingBackspaceEnterAndHistory(@TempDir Path tempDir) {
        EditorStore st = new EditorStore(new LocalFileOps(tempDir));
        st.dispatch(new EditorIntent.TogglePanel("terminal"));
        assertTrue(s(st).terminalFocusSeq >= 1);
        for (char c : "echo hiX".toCharArray()) {
            st.dispatch(new EditorIntent.TerminalKey(c));
        }
        st.dispatch(new EditorIntent.TerminalKey(KeyCode.BACKSPACE));
        assertEquals("echo hi", s(st).terminalInput);
        st.dispatch(new EditorIntent.TerminalKey(KeyCode.ENTER));
        assertEquals("", s(st).terminalInput);
        assertTrue(s(st).terminalLog.contains("echo hi"));
        // Up arrow recalls last command from history
        st.dispatch(new EditorIntent.TerminalKey(KeyCode.UP));
        assertEquals("echo hi", s(st).terminalInput);
        // Down arrow clears back to empty
        st.dispatch(new EditorIntent.TerminalKey(KeyCode.DOWN));
        assertEquals("", s(st).terminalInput);
    }

    @Test void selectToScrollRestoresDragSelectAndExplicitScrollChain() {
        EditorStore st = new EditorStore();
        st.dispatch(new EditorIntent.OpenFile(0));
        // Enter Select mode and select some text
        st.dispatch(new EditorIntent.ToggleSelectMode());
        st.dispatch(new EditorIntent.SetCursor(0, 0, false));
        st.dispatch(new EditorIntent.SetCursor(0, 5, true));
        assertTrue(s(st).activeDoc().model.hasSelection());
        assertTrue(s(st).activeDoc().ctl.dragSelect);
        // Switch back to Scroll mode -> dragSelect must be false so SCROLL_CHAIN=1 is emitted
        st.dispatch(new EditorIntent.ToggleSelectMode());
        assertFalse(s(st).selectMode);
        assertFalse(s(st).activeDoc().ctl.dragSelect);
        // Render in both modes to verify no exceptions and prop presence
        io.lvjb.ui.El scrollTree = RichEditView.render(s(st).activeDoc().ctl, s(st).activeDoc().model,
                18, 400, 60, 500, 0, k -> {});
        assertNotNull(scrollTree);
    }

    @Test void draggableVirtualKeyboardMovesAndClampsPosition() {
        EditorStore st = new EditorStore();
        st.dispatch(new EditorIntent.ToggleKeyboard());
        assertTrue(s(st).keyboardVisible);
        assertEquals(-1, s(st).kbX);
        assertEquals(-1, s(st).kbY);
        // Drag from (300, 500) starting at cur=(200, 480) to (420, 310) -> delta (+120, -190) -> (320, 290)
        st.dispatch(new EditorIntent.StartDragKeyboard(300, 500, 200, 480));
        st.dispatch(new EditorIntent.MoveKeyboard(420, 310, 600, 540));
        assertEquals(320, s(st).kbX);
        assertEquals(290, s(st).kbY);
        // Clamp to screen bounds
        st.dispatch(new EditorIntent.MoveKeyboard(-500, -500, 600, 540));
        assertEquals(4, s(st).kbX);
        assertEquals(FluentTokens.TITLE_H + 4, s(st).kbY);
        st.dispatch(new EditorIntent.MoveKeyboard(2000, 2000, 600, 540));
        assertEquals(600, s(st).kbX);
        assertEquals(540, s(st).kbY);
        // After EndDragKeyboard, further MoveKeyboard events are ignored
        st.dispatch(new EditorIntent.EndDragKeyboard());
        st.dispatch(new EditorIntent.MoveKeyboard(100, 100, 600, 540));
        assertEquals(600, s(st).kbX);
        assertEquals(540, s(st).kbY);
    }

    @Test void virtualKeyboardRoutesToFocusedFindReplaceSidebarPaletteAndEditor() {
        EditorStore st = new EditorStore();
        st.dispatch(new EditorIntent.OpenFile(0)); // Main.java
        String initialText = s(st).activeDoc().model.text();

        // 1. Find box open -> VirtualKey types into findQuery, NOT into editor!
        st.dispatch(new EditorIntent.OpenFind(true));
        for (char c : "count".toCharArray()) st.dispatch(new EditorIntent.VirtualKey(c));
        assertEquals("count", s(st).findQuery);
        assertTrue(s(st).findMatchCount >= 3);
        assertEquals(initialText, s(st).activeDoc().model.text());

        // 2. Focus Replace box -> VirtualKey types into replaceQuery
        st.dispatch(new EditorIntent.SetInputFocus("replace"));
        for (char c : "sum".toCharArray()) st.dispatch(new EditorIntent.VirtualKey(c));
        assertEquals("sum", s(st).replaceQuery);

        // 3. Close Find, switch to Sidebar Search -> VirtualKey types into searchQuery
        st.dispatch(new EditorIntent.CloseFind());
        st.dispatch(new EditorIntent.SetActivity(1));
        for (char c : "Main".toCharArray()) st.dispatch(new EditorIntent.VirtualKey(c));
        assertEquals("Main", s(st).searchQuery);
        assertFalse(s(st).searchResults.isEmpty());

        // 4. Command Palette open -> VirtualKey types into commandQuery
        st.dispatch(new EditorIntent.OpenCommandPalette(""));
        st.dispatch(new EditorIntent.VirtualKey('t'));
        st.dispatch(new EditorIntent.VirtualKey('h'));
        assertEquals("th", s(st).commandQuery);
        st.dispatch(new EditorIntent.VirtualKey(KeyCode.ESC));
        assertFalse(s(st).commandPaletteOpen);

        // 5. Back to Editor -> VirtualKey types into active code document
        st.dispatch(new EditorIntent.SetCursor(0, 0, false));
        st.dispatch(new EditorIntent.VirtualKey('Z'));
        assertTrue(s(st).activeDoc().model.lineText(0).startsWith("Z"));
    }

    @Test void newlinePreservesIndentAndAddsExtraIndentAfterOpenBrace() {
        EditorStore st = new EditorStore();
        st.dispatch(new EditorIntent.OpenFile(0)); // Main.java
        EditorModel m = s(st).activeDoc().model;
        int braceLine = -1;
        for (int i = 0; i < m.lineCount(); i++) {
            if (m.lineText(i).trim().endsWith("{") && !m.lineText(i).startsWith(" ")) { braceLine = i; break; }
        }
        assertTrue(braceLine >= 0, "Main.java should have a top-level '{' line");
        String srcLine = m.lineText(braceLine);
        st.dispatch(new EditorIntent.SetCursor(braceLine, srcLine.length(), false));
        st.dispatch(new EditorIntent.Key(KeyCode.ENTER));
        assertEquals(braceLine + 1, s(st).activeDoc().cursorLine);
        assertEquals(4, s(st).activeDoc().cursorCol);
        assertEquals("    ", s(st).activeDoc().model.lineText(braceLine + 1));
        // Type "int x = 1;" then Enter -> preserves 4 spaces
        for (char c : "int x = 1;".toCharArray()) st.dispatch(new EditorIntent.Key(c));
        st.dispatch(new EditorIntent.Key(KeyCode.ENTER));
        assertEquals(braceLine + 2, s(st).activeDoc().cursorLine);
        assertEquals(4, s(st).activeDoc().cursorCol);
        assertEquals("    ", s(st).activeDoc().model.lineText(braceLine + 2));
    }

    @Test void markdownHighlighterAndIntelliSenseWorkEndToEnd() {
        assertEquals("Markdown", WorkspaceItem.detectLanguage("README.md"));
        io.lvjb.demo.editor.syntax.MarkdownHighlighter md =
                new io.lvjb.demo.editor.syntax.MarkdownHighlighter(io.lvjb.demo.editor.syntax.SyntaxPalette.DARK);
        // Heading + bold + link + fenced code block carry
        assertTrue(md.highlight("# Hello World").size() >= 2);
        assertTrue(md.highlight("See **bold** and [docs](https://example.com) and `code`").size() >= 6);
        SyntaxHighlighter.Highlighted openFence = md.highlightStateful("```java", 0);
        assertEquals(1, openFence.carry);
        SyntaxHighlighter.Highlighted bodyFence = md.highlightStateful("int x = 1;", openFence.carry);
        assertEquals(1, bodyFence.carry);
        SyntaxHighlighter.Highlighted closeFence = md.highlightStateful("```", bodyFence.carry);
        assertEquals(0, closeFence.carry);

        // New File -> Markdown creates .md file and '#' triggers Markdown IntelliSense
        EditorStore st = new EditorStore();
        st.dispatch(new EditorIntent.OpenNewFileDialog());
        st.dispatch(new EditorIntent.SelectNewFileType("Markdown"));
        assertEquals("NewFile.md", s(st).newFileName);
        st.dispatch(new EditorIntent.ConfirmNewFile());
        assertEquals("Markdown", s(st).activeDoc().lang);
        st.dispatch(new EditorIntent.SetCursor(0, 0, false));
        st.dispatch(new EditorIntent.Key('#'));
        assertTrue(s(st).intelliSenseOpen);
        assertFalse(s(st).intelliSenseItems.isEmpty());
    }
}