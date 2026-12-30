package io.lvjb.ui;

import java.util.Collections;
import java.util.List;

/**
 * Lesson 156: a pluggable, language-agnostic syntax highlighter for {@link EditorModel}.
 *
 * <p>The framework editor owns only the buffer/cursor/selection/undo mechanics; coloring
 * is application/domain policy supplied through this interface (Plan A). Implementations
 * live outside the generic core (e.g. {@code io.lvjb.syntax}) so the editor stays usable
 * for any language — or plain text via {@link #PLAIN}.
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