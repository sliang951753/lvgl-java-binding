package io.lvjb.demo.editor;

import io.lvjb.demo.editor.EditorState.Doc;
import io.lvjb.ui.KeyCode;
import org.junit.jupiter.api.Test;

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
}