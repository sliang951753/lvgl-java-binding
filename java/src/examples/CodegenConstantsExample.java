package io.lvjb.examples;

import io.lvjb.generated.LvAlign;
import io.lvjb.generated.LvEventCode;
import io.lvjb.generated.LvPart;
import io.lvjb.generated.LvState;
import io.lvjb.generated.LvVectorStrokeCap;

/**
 * Feature: codegen (M1) — Java constants generated from LVGL v9.6.1 headers.
 *
 * Shows the generated value space and the nameOf() diagnostic helper.
 * Pure java.base; no native library needed.
 *
 * Run: java -cp build/classes io.lvjb.examples.CodegenConstantsExample
 */
public final class CodegenConstantsExample {
    public static void main(String[] args) {
        System.out.println("== generated LVGL constants (from include/lvgl/**) ==");
        System.out.println("LvAlign.CENTER        = " + LvAlign.CENTER
                + "  (" + LvAlign.nameOf(LvAlign.CENTER) + ")");
        System.out.println("LvState.PRESSED       = " + LvState.PRESSED
                + "  (" + LvState.nameOf(LvState.PRESSED) + ")");
        System.out.println("LvPart.MAIN           = " + LvPart.MAIN);
        System.out.println("LvEventCode.CLICKED   = " + LvEventCode.CLICKED
                + "  (" + LvEventCode.nameOf(LvEventCode.CLICKED) + ")");
        System.out.println("StrokeCap.ROUND       = " + LvVectorStrokeCap.ROUND);

        // values must match the pinned LVGL headers; fail loudly on drift
        if (LvAlign.CENTER != 9 || LvState.PRESSED != 0x80 || LvEventCode.CLICKED != 10) {
            throw new AssertionError("generated constants drifted from LVGL v9.6.1");
        }
        System.out.println("EXAMPLE OK: CodegenConstantsExample");
    }
}