package io.lvjb.demo.editor;

import java.util.Collections;
import java.util.List;

/**
 * Lesson 156/161: a pluggable, language-agnostic syntax highlighter for {@link EditorModel}.
 *
 * <p>Both {@link EditorModel} and this interface are CODE-EDITOR app code
 * ({@code io.lvjb.demo.editor}), not framework: the {@code io.lvjb.ui} framework provides
 * only the generic rich-text widget ({@code El.richEdit} + spans/cursor/selection). The
 * editor owns buffer/cursor/selection/undo mechanics; coloring is domain policy supplied
 * through this interface (Plan A). Implementations live in {@code io.lvjb.demo.editor.syntax}
 * so the editor stays usable for any language — or plain text via {@link #PLAIN}.
 *
 * <p>Highlighting is per-line and stateless: {@link #highlight(String)} maps one source
 * line to colored {@link EditorModel.Span} runs. The model caches the result by line
 * content, so unchanged lines are never re-highlighted.
 */
public interface SyntaxHighlighter {
    /** Colored runs for one source line (must cover the whole line; never null/empty). */
    List<EditorModel.Span> highlight(String line);

    /** No highlighting: the whole line as one neutral span (VSCode Dark+ foreground). */
    SyntaxHighlighter PLAIN = line -> Collections.singletonList(
            new EditorModel.Span(line.isEmpty() ? " " : line, 0xFFD4D4D4, 0));
}