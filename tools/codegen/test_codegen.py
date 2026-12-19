#!/usr/bin/env python3
"""Unit tests for the codegen parser (stdlib unittest, no pytest needed)."""
import pathlib
import sys
import unittest

sys.path.insert(0, str(pathlib.Path(__file__).parent))
import run as codegen


class ParserTest(unittest.TestCase):
    def test_implicit_increment(self):
        src = "typedef enum { LV_X_A = 0, LV_X_B, LV_X_C, } lv_x_t;"
        enums = codegen.parse_enums(src)
        self.assertEqual(enums["lv_x_t"], [("LV_X_A", 0), ("LV_X_B", 1), ("LV_X_C", 2)])

    def test_shift_and_or_expressions(self):
        src = """typedef enum {
            LV_F_NONE = 0x00,
            LV_F_A = (1 << 0),
            LV_F_B = (1 << 1),
            LV_F_AB = LV_F_A | LV_F_B,
        } lv_f_t;"""
        enums = codegen.parse_enums(src)
        self.assertEqual(dict(enums["lv_f_t"]),
                         {"LV_F_NONE": 0, "LV_F_A": 1, "LV_F_B": 2, "LV_F_AB": 3})

    def test_comments_stripped(self):
        src = """typedef enum {
            /* block LV_FAKE = 99, */
            LV_Y_A = 5, // line comment LV_FAKE2
            LV_Y_B,
        } lv_y_t;"""
        enums = codegen.parse_enums(src)
        self.assertEqual(enums["lv_y_t"], [("LV_Y_A", 5), ("LV_Y_B", 6)])

    def test_hex_with_suffix(self):
        src = "typedef enum { LV_Z_A = 0x80u, LV_Z_B = 0xFFUL, } lv_z_t;"
        enums = codegen.parse_enums(src)
        self.assertEqual(dict(enums["lv_z_t"]), {"LV_Z_A": 128, "LV_Z_B": 255})

    def test_unsupported_expr_raises(self):
        src = "typedef enum { LV_W_A = sizeof(int), } lv_w_t;"
        with self.assertRaises(ValueError):
            codegen.parse_enums(src)

    def test_java_const_name(self):
        self.assertEqual(codegen.java_const_name("LV_ALIGN_TOP_LEFT"), "TOP_LEFT")
        self.assertEqual(codegen.java_const_name("LV_EVENT_CLICKED"), "CLICKED")


class RealHeaderTest(unittest.TestCase):
    """Runs only when a pinned LVGL checkout exists (build/lvgl-961)."""
    LVGL = pathlib.Path(__file__).resolve().parents[2] / "build" / "lvgl-961"

    def test_extract_required_enums(self):
        if not (self.LVGL / "include" / "lvgl").is_dir():
            self.skipTest("no LVGL checkout")
        model = codegen.extract(self.LVGL)
        self.assertEqual(model["lvgl_version"], "9.6.1")
        for cls in ("LvAlign", "LvDir", "LvEventCode", "LvState", "LvPart"):
            self.assertIn(cls, model["enums"])
        ev = {e["name"]: e["value"] for e in model["enums"]["LvEventCode"]["entries"]}
        self.assertEqual(ev["LV_EVENT_ALL"], 0)
        self.assertEqual(ev["LV_EVENT_CLICKED"], 10)
        st = {e["name"]: e["value"] for e in model["enums"]["LvState"]["entries"]}
        self.assertEqual(st["LV_STATE_PRESSED"], 0x80)
        al = {e["name"]: e["value"] for e in model["enums"]["LvAlign"]["entries"]}
        self.assertEqual(al["LV_ALIGN_CENTER"], 9)


if __name__ == "__main__":
    unittest.main(verbosity=2)