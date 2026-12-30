package io.lvjb.demo.editor;

/**
 * Lesson 158: typed user/system intents for the VSCode editor (MVI). Every interaction
 * dispatches one of these through {@link EditorStore#dispatch(EditorIntent)}; the view
 * never mutates state directly (guideline Rule 2/6). Java 11 interface hierarchy.
 */
public interface EditorIntent {

    /** Open (or activate) a sample file from the explorer by its index. */
    final class OpenFile implements EditorIntent {
        public final int fileIndex;
        public OpenFile(int fileIndex) { this.fileIndex = fileIndex; }
    }

    /** Activate an already-open tab. */
    final class ActivateTab implements EditorIntent {
        public final int docIndex;
        public ActivateTab(int docIndex) { this.docIndex = docIndex; }
    }

    /** Close an open tab. */
    final class CloseTab implements EditorIntent {
        public final int docIndex;
        public CloseTab(int docIndex) { this.docIndex = docIndex; }
    }

    /** A key code from the physical or native virtual keyboard. */
    final class Key implements EditorIntent {
        public final int keyCode;
        public Key(int keyCode) { this.keyCode = keyCode; }
    }

    /** Absolute cursor placement (the view computes line/col from pointer + layout). */
    final class SetCursor implements EditorIntent {
        public final int line, col;
        public final boolean extend;
        public SetCursor(int line, int col, boolean extend) { this.line = line; this.col = col; this.extend = extend; }
    }
    /** Begin / end a long-press drag selection (disables viewport scroll while active). */
    final class StartSelect implements EditorIntent {}
    final class EndSelect implements EditorIntent {}

    /** Open a title-bar menu, or close it if already open (toggle). */
    final class ToggleMenu implements EditorIntent {
        public final String name;
        public ToggleMenu(String name) { this.name = name; }
    }

    /** Run a named menu/command action (undo, redo, save, closeTab, toggleSidebar, ...). */
    final class MenuAction implements EditorIntent {
        public final String action;
        public MenuAction(String action) { this.action = action; }
    }

    /** Switch the activity-bar view (0 explorer, 1 search, 2 git, 3 run, 4 ext). */
    final class SetActivity implements EditorIntent {
        public final int index;
        public SetActivity(int index) { this.index = index; }
    }

    final class ToggleSidebar implements EditorIntent {}
    final class ToggleKeyboard implements EditorIntent {}
    final class ToggleReadOnly implements EditorIntent {}

    /** Page scroll by a number of lines. */
    final class ScrollBy implements EditorIntent {
        public final int lines;
        public ScrollBy(int lines) { this.lines = lines; }
    }

    final class Undo implements EditorIntent {}
    final class Redo implements EditorIntent {}

    /** Emitted once after the FONT_METRICS pull sets the real line height/advance. */
    final class MetricsReady implements EditorIntent {}

    /** Lesson 159: a digit ("0".."9") or "back" pressed in the Go to Line keypad. */
    final class GotoLineInput implements EditorIntent {
        public final String key;
        public GotoLineInput(String key) { this.key = key; }
    }
    /** Confirm the Go to Line modal: jump to the typed line and dismiss. */
    final class GotoLineConfirm implements EditorIntent {}
    /** Dismiss any open modal (Go to Line / About). */
    final class DismissDialog implements EditorIntent {}
    /** Toggle a bottom panel: "output" (Run) or "terminal". */
    final class TogglePanel implements EditorIntent {
        public final String which;
        public TogglePanel(String which) { this.which = which; }
    }
}