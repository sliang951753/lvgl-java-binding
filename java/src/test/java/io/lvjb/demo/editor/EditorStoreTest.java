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

    @Test void revisionIncrementsAndDocsListIsUnmodifiable() {
        EditorStore st = new EditorStore();
        long r0 = s(st).rev;
        st.dispatch(new EditorIntent.OpenFile(0));
        assertTrue(s(st).rev > r0);
        assertThrows(UnsupportedOperationException.class, () -> s(st).docs.add(null));
    }
}