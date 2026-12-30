package io.lvjb.demo.editor;

/**
 * Typed user/system intents for the Fluent UI 2 CodeEditorApp (MVI). Every interaction
 * dispatches one of these through {@link EditorStore#dispatch(EditorIntent)}; views never
 * mutate state directly (guideline Rules 2 & 6). Java 11 interface hierarchy.
 */
public interface EditorIntent {

    /** Open (or activate) a workspace file from the explorer by its index. */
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
    final class StartSelect implements EditorIntent {}
    final class EndSelect implements EditorIntent {}

    /** Open/close a title-bar dropdown menu. */
    final class ToggleMenu implements EditorIntent {
        public final String name;
        public ToggleMenu(String name) { this.name = name; }
    }

    /** Run a named menu/command action. */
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
    final class ToggleTheme implements EditorIntent {}
    final class ToggleMinimap implements EditorIntent {}
    final class ToggleSplit implements EditorIntent {}

    /** Focus primary (0) or split (1) editor pane, optionally activating a doc in split. */
    final class FocusPane implements EditorIntent {
        public final int pane;
        public final int docIndex;
        public FocusPane(int pane, int docIndex) { this.pane = pane; this.docIndex = docIndex; }
    }

    /** Page scroll by a number of lines. */
    final class ScrollBy implements EditorIntent {
        public final int lines;
        public ScrollBy(int lines) { this.lines = lines; }
    }

    final class Undo implements EditorIntent {}
    final class Redo implements EditorIntent {}
    final class MetricsReady implements EditorIntent {}
    /** Plan Item 6: first-class FONT_METRICS response from native RichEdit. */
    final class ApplyFontMetrics implements EditorIntent {
        public final int lineHeight, advance;
        public ApplyFontMetrics(int lineHeight, int advance) { this.lineHeight = lineHeight; this.advance = advance; }
    }

    // --- Go to Line / About / Bottom Panel ---
    final class GotoLineInput implements EditorIntent {
        public final String key;
        public GotoLineInput(String key) { this.key = key; }
    }
    final class GotoLineConfirm implements EditorIntent {}
    final class DismissDialog implements EditorIntent {}

    final class TogglePanel implements EditorIntent {
        public final String which;
        public TogglePanel(String which) { this.which = which; }
    }
    final class TogglePanelMaximize implements EditorIntent {}
    final class ResizePanel implements EditorIntent {
        public final int deltaPx;
        public ResizePanel(int deltaPx) { this.deltaPx = deltaPx; }
    }
    final class ClearPanel implements EditorIntent {}
    final class ResizeSidebar implements EditorIntent {
        public final int widthPx;
        public ResizeSidebar(int widthPx) { this.widthPx = widthPx; }
    }

    // --- Draggable floating virtual keyboard ---
    final class StartDragKeyboard implements EditorIntent {
        public final int screenX, screenY, curX, curY;
        public StartDragKeyboard(int screenX, int screenY, int curX, int curY) {
            this.screenX = screenX; this.screenY = screenY;
            this.curX = curX; this.curY = curY;
        }
    }
    final class MoveKeyboard implements EditorIntent {
        public final int screenX, screenY, maxX, maxY;
        public MoveKeyboard(int screenX, int screenY, int maxX, int maxY) {
            this.screenX = screenX; this.screenY = screenY;
            this.maxX = maxX; this.maxY = maxY;
        }
    }
    final class EndDragKeyboard implements EditorIntent {}

    /** Track which text surface currently holds input focus ("editor", "find", "replace", "sidebarSearch", "terminal"). */
    final class SetInputFocus implements EditorIntent {
        public final String target;
        public SetInputFocus(String target) { this.target = target == null ? "editor" : target; }
    }

    /** Key press coming from the floating virtual keyboard; routed to the active focused input. */
    final class VirtualKey implements EditorIntent {
        public final int keyCode;
        public VirtualKey(int keyCode) { this.keyCode = keyCode; }
    }

    // --- Explorer inline rename & context menu (Module A) ---
    final class OpenContextMenu implements EditorIntent {
        public final int fileIndex;
        public OpenContextMenu(int fileIndex) { this.fileIndex = fileIndex; }
    }
    final class StartRename implements EditorIntent {
        public final int fileIndex;
        public StartRename(int fileIndex) { this.fileIndex = fileIndex; }
    }
    final class UpdateRenameText implements EditorIntent {
        public final String text;
        public UpdateRenameText(String text) { this.text = text; }
    }
    final class CommitRename implements EditorIntent {}
    final class CancelRename implements EditorIntent {}
    final class DeleteFile implements EditorIntent {
        public final int fileIndex;
        public DeleteFile(int fileIndex) { this.fileIndex = fileIndex; }
    }

    // --- Command Palette (Module B) ---
    final class OpenCommandPalette implements EditorIntent {
        public final String initialQuery;
        public OpenCommandPalette(String initialQuery) { this.initialQuery = initialQuery == null ? "" : initialQuery; }
    }
    final class UpdateCommandQuery implements EditorIntent {
        public final String query;
        public UpdateCommandQuery(String query) { this.query = query == null ? "" : query; }
    }
    final class SelectCommandIndex implements EditorIntent {
        public final int delta;
        public SelectCommandIndex(int delta) { this.delta = delta; }
    }
    final class ExecuteCommand implements EditorIntent {
        public final String commandId;
        public ExecuteCommand(String commandId) { this.commandId = commandId; }
    }

    // --- Find & Replace (Module B) ---
    final class OpenFind implements EditorIntent {
        public final boolean withReplace;
        public OpenFind(boolean withReplace) { this.withReplace = withReplace; }
    }
    final class CloseFind implements EditorIntent {}
    final class UpdateFindQuery implements EditorIntent {
        public final String query;
        public UpdateFindQuery(String query) { this.query = query == null ? "" : query; }
    }
    final class UpdateReplaceQuery implements EditorIntent {
        public final String query;
        public UpdateReplaceQuery(String query) { this.query = query == null ? "" : query; }
    }
    final class ToggleFindOption implements EditorIntent {
        public final String option; // "case", "word", "regex"
        public ToggleFindOption(String option) { this.option = option; }
    }
    final class FindStep implements EditorIntent {
        public final int delta; // +1 next, -1 prev
        public FindStep(int delta) { this.delta = delta; }
    }
    final class ReplaceCurrent implements EditorIntent {}
    final class ReplaceAll implements EditorIntent {}

    // --- Sidebar Search & Source Control ---
    final class UpdateSidebarSearch implements EditorIntent {
        public final String query;
        public UpdateSidebarSearch(String query) { this.query = query == null ? "" : query; }
    }
    final class ToggleSidebarSearchCase implements EditorIntent {}
    final class JumpToLocation implements EditorIntent {
        public final String fileName;
        public final int line, col;
        public JumpToLocation(String fileName, int line, int col) {
            this.fileName = fileName; this.line = line; this.col = col;
        }
    }
    final class GitCommitAll implements EditorIntent {}

    // --- Status Bar Flyouts (Module D) ---
    final class ToggleStatusFlyout implements EditorIntent {
        public final String which; // "branch", "indent", "encoding", "language", "readonly", "settings"
        public ToggleStatusFlyout(String which) { this.which = which; }
    }
    final class SelectBranch implements EditorIntent {
        public final String branch;
        public SelectBranch(String branch) { this.branch = branch; }
    }
    final class CreateBranch implements EditorIntent {
        public final String branch;
        public CreateBranch(String branch) { this.branch = branch; }
    }
    final class SetIndent implements EditorIntent {
        public final int spaces;
        public final boolean useSpaces;
        public SetIndent(int spaces, boolean useSpaces) { this.spaces = spaces; this.useSpaces = useSpaces; }
    }
    final class SetEncoding implements EditorIntent {
        public final String encoding;
        public SetEncoding(String encoding) { this.encoding = encoding; }
    }
    final class SetLanguage implements EditorIntent {
        public final String lang;
        public SetLanguage(String lang) { this.lang = lang; }
    }
    final class SetEditorFontSize implements EditorIntent {
        public final int sizePx;
        public SetEditorFontSize(int sizePx) { this.sizePx = sizePx; }
    }

    // --- IntelliSense (Module C) ---
    final class TriggerIntelliSense implements EditorIntent {}
    final class SelectIntelliSense implements EditorIntent {
        public final int index;
        public SelectIntelliSense(int index) { this.index = index; }
    }
    final class AcceptIntelliSense implements EditorIntent {
        public final int index;
        public AcceptIntelliSense(int index) { this.index = index; }
    }

    // --- Real Local Workspace & File Browser ---
    /** Open a local directory as workspace, or open a single file + its parent directory. */
    final class OpenLocalPath implements EditorIntent {
        public final String path;
        public OpenLocalPath(String path) { this.path = path; }
    }
    /** Navigate Explorer up to the parent directory. */
    final class NavigateUpDir implements EditorIntent {}
    /** Open the interactive File/Folder Browser modal ("folder" or "file"). */
    final class OpenFileBrowser implements EditorIntent {
        public final String mode;
        public OpenFileBrowser(String mode) { this.mode = mode; }
    }
    /** Navigate inside the File Browser modal to a directory. */
    final class BrowseDir implements EditorIntent {
        public final String dirPath;
        public BrowseDir(String dirPath) { this.dirPath = dirPath; }
    }
    final class UpdateBrowserPath implements EditorIntent {
        public final String path;
        public UpdateBrowserPath(String path) { this.path = path == null ? "" : path; }
    }
    final class ConfirmBrowserPath implements EditorIntent {}
    /** Delivered asynchronously when background git status/branch refresh completes. */
    final class GitInfoLoaded implements EditorIntent {
        public final String branch;
        public final java.util.List<String> branches;
        public final java.util.List<String> statusLines;
        public GitInfoLoaded(String branch, java.util.List<String> branches, java.util.List<String> statusLines) {
            this.branch = branch; this.branches = branches; this.statusLines = statusLines;
        }
    }

    // --- Scroll vs Select mode toggle ---
    final class ToggleSelectMode implements EditorIntent {}

    // --- New File dialog with file-type selection ---
    final class OpenNewFileDialog implements EditorIntent {}
    final class UpdateNewFileName implements EditorIntent {
        public final String name;
        public UpdateNewFileName(String name) { this.name = name == null ? "" : name; }
    }
    final class SelectNewFileType implements EditorIntent {
        public final String lang;
        public SelectNewFileType(String lang) { this.lang = lang; }
    }
    final class ConfirmNewFile implements EditorIntent {}

    // --- Interactive Real Terminal (Windows Terminal direct-typing style) ---
    final class TerminalKey implements EditorIntent {
        public final int keyCode;
        public TerminalKey(int keyCode) { this.keyCode = keyCode; }
    }
    final class FocusTerminal implements EditorIntent {}
    final class UpdateTerminalInput implements EditorIntent {
        public final String input;
        public UpdateTerminalInput(String input) { this.input = input == null ? "" : input; }
    }
    final class RunTerminalCommand implements EditorIntent {}
    final class TerminalOutput implements EditorIntent {
        public final String command, output, newCwd;
        public TerminalOutput(String command, String output, String newCwd) {
            this.command = command; this.output = output; this.newCwd = newCwd;
        }
    }
}
