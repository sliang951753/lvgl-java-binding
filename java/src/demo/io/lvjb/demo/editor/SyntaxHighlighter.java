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

    /**
     * Lesson 162: result of stateful highlighting — the colored spans plus the block-comment
     * carry state at end of line ({@code 0} = normal, {@code 1} = inside an unterminated
     * block comment). The model feeds each line's {@code carry} into the next line's
     * {@code carryIn}, so multi-line block comments color every line they span.
     */
    final class Highlighted {
        public final List<EditorModel.Span> spans;
        public final int carry;
        public Highlighted(List<EditorModel.Span> spans, int carry) { this.spans = spans; this.carry = carry; }
    }

    /**
     * Stateful per-line highlight. Default delegates to the stateless {@link #highlight}
     * with no block carry (languages without multi-line block comments). Highlighters that
     * support block comments override this to consume/emit the carry state.
     */
    default Highlighted highlightStateful(String line, int carryIn) {
        return new Highlighted(highlight(line), 0);
    }

    /** No highlighting: the whole line as one neutral span (VSCode Dark+ foreground). */
    SyntaxHighlighter PLAIN = line -> Collections.singletonList(
            new EditorModel.Span(line.isEmpty() ? " " : line, 0xFFD4D4D4, 0));
}