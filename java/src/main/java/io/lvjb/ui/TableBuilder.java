package io.lvjb.ui;

import io.lvjb.runtime.Display;
import io.lvjb.runtime.PropId;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Strongly-typed fluent builder for an LVGL {@link El#table()} widget.
 * Eliminates raw {@link PropId#CELL} / {@link PropId#COL_WIDTH} / {@link Display}
 * byte-array encoding from application code.
 */
public final class TableBuilder {
    private final int rows;
    private final int cols;
    private final List<byte[]> colWidths = new ArrayList<>();
    private final List<byte[]> cells = new ArrayList<>();
    private String key;
    private Modifier modifier = Modifier.NONE;

    public TableBuilder(int rows, int cols) {
        if (rows < 0 || cols < 0) throw new IllegalArgumentException("rows/cols >= 0");
        this.rows = rows;
        this.cols = cols;
    }

    public TableBuilder key(String key) {
        this.key = Objects.requireNonNull(key, "key");
        return this;
    }

    public TableBuilder modifier(Modifier m) {
        this.modifier = m == null ? Modifier.NONE : m;
        return this;
    }

    public TableBuilder colWidth(int col, int widthPx) {
        colWidths.add(Display.colWidth(col, widthPx));
        return this;
    }

    public TableBuilder cell(int row, int col, String text) {
        return cell(row, col, 0, text);
    }

    public TableBuilder cell(int row, int col, int ctrlBits, String text) {
        cells.add(Display.cell(row, col, ctrlBits, text == null ? "" : text));
        return this;
    }

    /** Populate an entire row starting at column 0. */
    public TableBuilder row(int row, String... values) {
        for (int c = 0; c < values.length; c++) {
            cell(row, c, values[c]);
        }
        return this;
    }

    public El build() {
        El el = El.table()
                .prop(PropId.ROW_COUNT, rows)
                .prop(PropId.COL_COUNT, cols)
                .modifier(modifier);
        if (key != null) el = el.key(key);
        for (byte[] cw : colWidths) el = el.command(PropId.COL_WIDTH, cw);
        for (byte[] cell : cells) el = el.command(PropId.CELL, cell);
        return el;
    }
}
