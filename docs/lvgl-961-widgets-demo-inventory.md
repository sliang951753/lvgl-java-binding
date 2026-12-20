# LVGL 9.6.1 Widgets Demo — Complete UI Inventory

Source: `build/lvgl-961/demos/widgets/` — `lv_demo_widgets.c` (323 ln), `lv_demo_widgets_components.c` (155 ln), `lv_demo_widgets_profile.c` (494 ln), `lv_demo_widgets_analytics.c` (736 ln), `lv_demo_widgets_shop.c` (251 ln).
Purpose: pixel-similar re-implementation in a Java declarative binding. All numbers below are exact from source. `DPX(n)` = density-scaled pixels (`LV_DPX`). `FR(n)` = grid fractional unit. `CONTENT` = `LV_GRID_CONTENT` / `LV_SIZE_CONTENT`.

---

## 0. Global setup (components init + main file)

### 0.1 Responsive breakpoints (`disp_size`, from `LV_HOR_RES`)
| Mode | Condition | font_large | font_normal |
|---|---|---|---|
| DISP_SMALL | hor ≤ 320 | Montserrat 18 | Montserrat 12 |
| DISP_MEDIUM | 320 < hor < 720 | Montserrat 20 | Montserrat 14 |
| DISP_LARGE | hor ≥ 720 | Montserrat 24 | Montserrat 16 |

- Fonts fall back to `LV_FONT_DEFAULT` with a warning if the Montserrat size is not enabled. Optional benchmark-aligned variants (12/14/16/18/20/24) when `LV_DEMO_BENCHMARK_ALIGNED_FONTS`.
- Theme: `lv_theme_default_init(display, primary=BLUE main, secondary=RED main, dark=LV_THEME_DEFAULT_DARK, font_normal)`. Active screen text font = font_normal.
- Requires `LV_MEM_SIZE` ≥ 38 KB (48 KB recommended) when built-in malloc.

### 0.2 Shared styles (reset on tabview DELETE)
| Style | Properties |
|---|---|
| `style_title` | text_font = font_large |
| `style_text_muted` | text_opa = 50% (LV_OPA_50) |
| `style_icon` | text_color = theme primary; text_font = font_large (color updated by theme changer) |
| `style_bullet` | border_width = 0; radius = CIRCLE |

Helper `title_create(parent, text)` → label + `style_title`, static text.

### 0.3 Tabview (`tv`, global)
- `lv_tabview_create(parent)`; tab bar size: **75 px LARGE, else 45 px**.
- Tabs in order: **"Profile"**, **"Analytics"**, **"Shop"**.
- LARGE only, inside tab bar:
  - tab bar `pad_left = LV_HOR_RES / 2` (tabs pushed to right half).
  - Image `img_lvgl_logo` (42×42 ARGB8888), ignore_layout, align LEFT_MID offset `(-HOR_RES/2 + 25, 0)`.
  - Title label `"LVGL v%d.%d.%d"` (runtime version, e.g. "LVGL v9.6.1"), ignore_layout, align OUT_RIGHT_TOP of logo `(10, 0)`.
  - Label `"Widgets demo"` + style_text_muted, ignore_layout, OUT_RIGHT_BOTTOM of logo `(10, 0)`.

### 0.4 Floating theme color changer (created on tabview, above tabs)
- **color_cont** (obj): all styles removed; flex ROW, main align SPACE_EVENLY, cross CENTER, track CENTER; floating (ignore layout); bg white, opa COVER, radius CIRCLE; `pad_right = DPX(47) SMALL else DPX(55)`; size **DPX(52)² SMALL, DPX(60)² otherwise**; align BOTTOM_RIGHT `(-DPX(10), -DPX(10))`.
- 7 child buttons, one per palette: **BLUE, GREEN, BLUE_GREY, ORANGE, RED, PURPLE, TEAL**. Each: 20×20, radius CIRCLE, bg = palette main, opa TRANSP (hidden until expanded), scroll_on_focus=false, event cb on ALL events with palette ptr as user data.
- **Toggle button** (on tabview): floating, clickable, radius CIRCLE, pad_all 10, shadow_width 0, `bg_image_src = LV_SYMBOL_TINT` (FontAwesome tint/droplet glyph as background image), bg white in CHECKED state; size **DPX(42)² SMALL else DPX(50)²**; align BOTTOM_RIGHT `(-DPX(15), -DPX(15))`.
- Behavior:
  - Toggle CLICKED: if color_cont width < HOR_RES/2 → animate v 0→256 in **200 ms**, else 256→0 in 200 ms. Anim cb: width = map(v, 0..256, DPX(52|60) .. parent_width − DPX(20)); re-align BOTTOM_RIGHT (-DPX10, -DPX10); each child opa = min(v, 255).
  - Color button FOCUSED: expand if collapsed (same 200 ms anim).
  - Color button CLICKED: secondary palette = primary index + 3 (wrap at LV_PALETTE_LAST → 0); re-init default theme (primary, secondary, dark flag, font_normal); set `style_icon` text color = primary; set chart1/ser1 and chart2/ser3 series color = primary. (chart1, chart2, ser1, ser3 are globals from analytics.)

### 0.5 Slideshow API (`lv_demo_widgets_start_slideshow`)
- Animates active tab scroll_y 0 → scroll_bottom, duration = `lv_anim_speed(dpi)` each direction (forward + reverse).
- On completion: advance tab (0→1→2→0) with LV_ANIM_ON, scroll new tab to y=0, restart scroll anim. Infinite tour.

---

## 1. Tab "Profile" (`lv_demo_widgets_profile.c`)

Tab page layout = grid (per breakpoint, §1.4). Three card panels (default themed obj cards).

### 1.1 Panel 1 — profile card (height SIZE_CONTENT)
Children in creation order:
1. **avatar**: image `img_demo_widgets_avatar` (**160×154**, ARGB8888).
2. **name**: title label `"Elena Smith"`.
3. **dsc**: label + muted, `"This is a short description of me. Take a look at my profile!"`, long mode WRAP. (SMALL: text_align CENTER.)
4. **email_icn**: label + style_icon, `LV_SYMBOL_ENVELOPE`.
5. **email_label**: `"elena@smith.com"`.
6. **call_icn**: label + style_icon, `LV_SYMBOL_CALL`.
7. **call_label**: `"+79 246 123 4567"`.
8. **log_out_btn**: button, h SIZE_CONTENT, child label `"Log out"` centered.
9. **invite_btn**: button, **DISABLED**, h SIZE_CONTENT, label `"Invite"` centered.

Also created here: **keyboard** on active screen, initially hidden (shared by both textareas).

### 1.2 Panel 2 — "Your profile" form (height SIZE_CONTENT)
1. Title `"Your profile"`.
2. Label `"User name"` + muted → **textarea** one_line, placeholder `"Your name"`, ta_event_cb(kb).
3. Label `"Password"` + muted → **textarea** one_line, **password_mode**, placeholder `"Min. 8 chars."`, ta_event_cb(kb).
4. Label `"Gender"` + muted → **dropdown**, options `"Male\nFemale\nOther"` (static).
5. Label `"Birthday"` + muted → **textarea** one_line (no placeholder), birthday_event_cb.

### 1.3 Panel 3 — "Your skills"
1. Title `"Your skills"`.
2. Label `"Experience"` + muted → **slider** width 95%, **default range 0–100** (demo never sets range/value). `send_draw_task_events=true`, ext draw size forced ≥ **60** (for value bubble).
3. Label `"Team player"` + muted → **switch sw1**.
4. Label `"Hard-working"` + muted → **switch sw2**.
(Switches default off; no event handlers.)

### 1.4 Grid layouts
**Tab page (parent):**
- LARGE & MEDIUM: cols `{FR1, FR1}`, rows `{CONTENT, CONTENT}`. panel1 (col0 span2, row0, STRETCH/CENTER); panel2 (col0, row1, STRETCH/START); panel3 (col1, row1, STRETCH/STRETCH).
- SMALL: cols `{FR1}`, rows `{CONTENT×3}`; panel1 row0, panel2 row1, panel3 row2 (STRETCH/START, h SIZE_CONTENT).

**Panel 1 LARGE** — cols `{CONTENT, 5, CONTENT, FR2, FR1, FR1}`, rows `{CONTENT, CONTENT, 10, CONTENT, CONTENT}`:
| widget | col(span) | row(span) | align x/y |
|---|---|---|---|
| avatar | 0(1) | 0(5) | CENTER/CENTER |
| name | 2(2) | 0 | START/CENTER |
| dsc | 2(4) | 1 | STRETCH/START |
| email_icn | 2 | 3 | CENTER/CENTER |
| email_label | 3 | 3 | START/CENTER |
| call_icn | 2 | 4 | CENTER/CENTER |
| call_label | 3 | 4 | START/CENTER |
| log_out_btn | 4 | 3(2) | STRETCH/CENTER |
| invite_btn | 5 | 3(2) | STRETCH/CENTER |

**Panel 1 MEDIUM** — cols `{CONTENT, 1, CONTENT, FR1}`, rows `{CONTENT(name), CONTENT(desc), CONTENT(email), -20, CONTENT(phone), CONTENT(buttons)}` (negative row = overlap pull-up 20 px). Buttons width **110** each.
avatar col0 rows0(4) CENTER/START; name col2(2) row0; dsc col2(2) row1 STRETCH/START; email_icn col2 row2, email_label col3 row2; call_icn col2 row4, call_label col3 row4; log_out col1 row5 START; invite col3 row5 END.

**Panel 1 SMALL** — cols `{CONTENT, FR1}`, rows 7×CONTENT: avatar col0(2) row0 CENTER; name col0(2) row1 CENTER; dsc col0(2) row2 STRETCH/START (centered text); email_icn col0 row3 / email_label col1 row3; call_icn col0 row4 / call_label col1 row4; log_out col0(2) row5 STRETCH; invite col0(2) row6 STRETCH.

**Panels 2 & 3 LARGE** — cols `{FR1, FR1}`, rows `{CONTENT(title), 5, CONTENT(label), 30(field), 5, CONTENT(label), 30(field)}`:
- Panel2: title col0(2) row0; user_name_label col0 row2 / user_name col0 row3 STRETCH; password_label col1 row2 / password col1 row3; gender_label col0 row5 / gender col0 row6; birthday_label col1 row5 / birthdate col1 row6.
- Panel3: title col0(2) row0; experience_label col0 row2; slider col0(2) row3 CENTER; hard_working_label col0 row5 → sw1 col0 row6 START; team_player_label col1 row5 → sw2 col1 row6 START.

**Panels 2 & 3 MEDIUM/SMALL** — cols `{FR1, FR1}`, rows `{CONTENT(title), 5, then 4×(CONTENT(label), 40(field))}`:
- Panel2 (both): title col0(2) row0; user label col0(2) row2 / ta col0(2) row3; password label row4 / ta row5; birthday label row6 / ta row7; gender label row8 / dd row9 (all col0 span2).
- Panel3 MEDIUM: experience_label col0 row2, slider col0(2) row3 CENTER; hard_working_label col0 row4 / **sw2** col0 row5; team_player_label col0 row6 / **sw1** col0 row7. (Note: MEDIUM pairs switches crossed vs LARGE/SMALL.)
- Panel3 SMALL: experience_label col0 row2, slider col0(2) row3; hard_working_label col0 row4 / **sw1** col0 row5; team_player_label col1 row4 / **sw2** col1 row5.

### 1.5 Interactions
**ta_event_cb (user name & password):**
- FOCUSED (indev ≠ keypad): bind keyboard to textarea; kb style max_height = `HOR_RES * 2/3`; update layout; **shrink tabview height to `VER_RES − kb height`**; unhide kb; scroll textarea into view (recursive, no anim); `lv_indev_wait_release`.
- DEFOCUSED: unbind kb; tabview height = VER_RES; hide kb; reset indev.
- READY or CANCEL: tabview height = VER_RES; hide kb; reset indev (so ta can be re-focused).

**birthday_event_cb:** FOCUSED with pointer indev, if no calendar yet:
- Make `layer_top` clickable; bg = GREY main @ opa 50% (modal scrim).
- Create calendar on layer_top; size **SMALL 180×200, MEDIUM 200×220, LARGE 300×330**; shown month **1990-01**; align CENTER `(0, 30)`; add header dropdown (`lv_calendar_add_header_dropdown`); event cb with ta as user data.
- calendar VALUE_CHANGED: read pressed date; set textarea text `"%02d.%02d.%d"` → `DD.MM.YYYY`; delete calendar; layer_top unclickable + bg opa TRANSP.

**slider_event_cb:**
- REFR_EXT_DRAW_SIZE: force ≥ 60.
- DRAW_TASK_ADDED on knob FILL task while PRESSED: draw value bubble — text = slider value (font_normal, white); text area centered above knob, bottom = knob top − 10; bg rect = text area + DPX(8) padding all sides, color GREY darken(3), radius DPX(5).

---

## 2. Tab "Analytics" (`lv_demo_widgets_analytics.c`)

Tab page: **flex ROW**; children force new tracks via `flex_in_new_track` (wrap emulation).
Row structure: LARGE → row1: two chart cards; row2: three scale cards. MEDIUM → row1: two chart cards; then each scale card on its own row. SMALL → every card on its own row (chart2, scale1, scale2, scale3 all new-track).

### 2.1 Chart card helper `create_chart_with_scales(parent, title, hor_text[])`
Card = obj, h 100%, **max_height 300**, flex_grow 1. Card grid: cols `{40, FR1}`, rows `{CONTENT, FR1, 40}`, pad_column 0, pad_row 0.
1. **title** label (style_title): col0 row0, START/STRETCH.
2. **scale_ver** (`lv_scale`): mode VERTICAL_LEFT; col0 row1 END/STRETCH; **total ticks 11, major every 2, range 0–100**; pad_ver = chart's pad_top.
3. **wrapper** obj: MAIN part style removed; **subgrid** — `lv_obj_set_grid_dsc_array(wrapper, NULL, NULL)` makes it inherit the parent card's tracks sliced at its own cell (col1 span1 → `{FR1}`; row1 span2 → `{FR1, 40}`); cell col1 row1 span rows 2, STRETCH/STRETCH; **scroll_dir HOR**.
   - **chart**: point_count **12**; div_line_count(hdiv=**0**, vdiv=**12**); border_width 0; radius 0; **width 200%** (horizontally scrollable); cell col0 row0 START/STRETCH; added to default indev group; scroll_on_focus true; send_draw_task_events true; chart_event_cb on ALL.
   - **scale_hor**: mode HORIZONTAL_BOTTOM; cell col0 row1 START/START; **total ticks 12, major every 1**, text_src = hor_text; width **200%**, height **40**; pad_hor = chart's pad_left.

**chart_event_cb (both charts):**
- PRESSED / RELEASED → invalidate (show/hide value bubbles).
- DRAW_TASK_ADDED, PART_ITEMS line tasks: for each segment (p1,p2) draw **gradient area fill under the line**: triangle (p1, p2, (x of lower point, max y)) + rect from max(p1.y,p2.y) down to chart bottom; vertical gradient of series color, opa = 255 − (y−chart_top)*255/height at top → 0 at bottom (fades downward).
- Pressed point highlight: LINE chart → white **outline width 2**, radius CIRCLE around the point indicator; BAR chart → **shadow_width 15** in series color around pressed bar.
- Value bubble on pressed point: text = y value (font_normal, white), centered horizontally, bottom = item top − **DPX(15)**; bg = series color, radius **DPX(5)**, padding **DPX(8)** all sides.

### 2.2 chart1 — "Unique visitors" (LINE, default type)
- Container: h 100%, max_h 300, grow 1.
- X labels: `Jan, Feb, March, April, May, Jun, July, Aug, Sept, Oct, Nov, Dec`.
- **ser1**: theme primary color, PRIMARY_Y axis; 12 points, each `lv_rand(10, 80)`.

### 2.3 chart2 — "Monthly revenue" (BAR)
- Container: same + flex_in_new_track true.
- X labels: `I, II, III, IV, V, VI, VII, VIII, IX, X, XI, XII`.
- **ser2**: GREY main; **ser3**: theme primary; both PRIMARY_Y; 12 points each, `lv_rand(10, 80)`.
- After creation: hor scale pad_hor = `lv_chart_get_first_point_center_offset(chart2)` (align labels under bar centers).

### 2.4 Scale card helper `create_scale_box(parent, title, text1, text2, text3)`
Card = obj, h SIZE_CONTENT, flex_grow 1. Contains:
1. title label (style_title).
2. **scale** (`lv_scale`): mode **ROUND_INNER**, **post_draw = true**, width 100%.
3. **bullet1** obj **13×13**, scrollbar style removed, + style_bullet (circle, no border), bg **RED main**; label1 = text1.
4. **bullet2** 13×13, bg **BLUE main**; label2 = text2.
5. **bullet3** 13×13, bg **GREEN main**; label3 = text3.

Card grid:
- MEDIUM: cols `{CONTENT, FR1, CONTENT, FR8}`, rows `{CONTENT, FR1, CONTENT, CONTENT, CONTENT, FR1}`. title col0(4) row0; scale col0 row1(3) START/START; bullets col2 rows 2/3/4 START/CENTER; labels col3 rows 2/3/4 STRETCH/CENTER. (Scale left, legend right.)
- SMALL & LARGE: cols `{CONTENT, FR1}`, rows 5×CONTENT. title col0(2) row0; scale col0(2) row1; bullets col0 rows 2/3/4; labels col1 rows 2/3/4 STRETCH/START.

Scale sizing after layout: **MEDIUM: all three scales fixed 200×200**; SMALL/LARGE: scale height = scale1's resolved width (square).
Scale widget defaults (not overridden unless noted): ticks 11, major every 5, range 0–100, angle_range 270, rotation 135, labels enabled.

### 2.5 scale1 — "Monthly Target" (3 nested progress rings)
- Legend texts: `"Revenue: -"`, `"Sales: -"`, `"Costs: -"` (bullets RED/BLUE/GREEN respectively — note legend bullet colors do NOT match ring colors below; faithful to source).
- Scale mode **ROUND_OUTER**, pad_all **30**. Card forced to new flex track (all breakpoints).
- **arc1 (Revenue)**: size 100%×100%; KNOB and MAIN styles removed; bg arc opa 0; indicator width **15**, color **BLUE main**; not clickable. (Default arc angles: bg 135→45, i.e. 270° sweep.)
- **arc2 (Sales)**: same but MAIN style kept; margin_all **20**, centered; indicator color **RED main**.
- **arc3 (Costs)**: margin_all **40**, centered; indicator color **GREEN main**.
- Animations (shared template: values **20→100**, infinite repeat, forward+reverse):
  | ring | forward ms | reverse ms |
  |---|---|---|
  | Revenue | 4100 | 2700 |
  | Sales | 2600 | 3200 |
  | Costs | 2800 | 1800 |
- Each anim tick: `lv_arc_set_value(arc, v)` + update card label (children −5/−3/−1) to `"Revenue: %d %%"` / `"Sales: %d %%"` / `"Costs: %d %%"`.

### 2.6 scale2 — "Sessions" (donut with 3 segments)
- Legend texts: `"Desktop: -"`, `"Tablet: -"`, `"Mobile: -"`. New flex track when < LARGE.
- Scale: **angle_range 360**, text_src `{"0","10","20","30","40","50","60","70","80","90"}`, **total ticks 11**, **major every 1** (all ticks labeled), INDICATOR tick length **30**.
- 3 arcs, each 100%×100%, centered, not clickable, knob bg opa 0, main arc opa 0, indicator **rounded=false**:
  | arc | margin_all | indicator width | color |
  |---|---|---|---|
  | 0 Desktop | 10 | 10 | BLUE main |
  | 1 Tablet | 5 | 20 | RED main |
  | 2 Mobile | 0 | 30 | GREEN main |
- **Timer, period 100 ms** (deleted on scale DELETE). State starts desktop=tablet=mobile=1000; per tick each counter rises until >4500 then falls until <1400 (bounce):
  | counter | up step | down step |
  |---|---|---|
  | desktop | +116 | −137 |
  | tablet | +9 | −3 |
  | mobile | +76 | −57 |
- Angles: all = sum; a1 = desktop*354/all; a2 = tablet*354/all; arc0 angles (0, a1); arc1 (a1+2, a1+2+a2); arc2 (a1+a2+4, **358**) — 2° gaps.
- Labels updated: `"Desktop: %u"`, `"Tablet: %u"`, `"Mobile: %u"`.

### 2.7 scale3 — "Network Speed" (gauge with needle)
- Legend texts: `"Low speed"` (RED bullet), `"Normal Speed"` (BLUE), `"High Speed"` (GREEN). New flex track when < LARGE.
- Scale: **range 10–60**, **total ticks 21**, **major every 4**, minor tick (ITEMS) length **10**, major (INDICATOR) length **20**, **angle_range 225**, **rotation 135**.
- Sections (styles: main arc_width **8**; indicator & tick line_width **4**, line color = palette darken 2):
  - range **0–20**: BLUE main arc / blue-darken2 ticks ("Normal" styling on low end — as in source).
  - range **40–60**: GREEN main arc / green-darken2 ticks.
  - (Red section styles, arc RED / red-darken2, are initialized but **no section uses them**; middle 20–40 stays default.)
  - All 9 section styles reset on scale DELETE.
- **needle**: image `img_demo_widgets_needle` (**100×9**, ARGB8888), pivot **(3, 4)**; initial align CENTER `(47, −2)`.
- **value label**: title-styled, initial `"-"`; **unit label** `"Mbps"` (normal font). Value label align TOP_MID `(10, 55%)`; unit OUT_RIGHT_BOTTOM of value `(10, 0)`.
- Animation: values **10→60**, infinite repeat, forward **4100 ms**, reverse **800 ms**; tick → `lv_scale_set_image_needle_value(scale, needle, v)` and value label = `"%d"`.
- SIZE_CHANGED handler: minor_dim = min(w,h); needle re-aligned TOP_LEFT `(minor/2, minor/2)`; value label TOP_LEFT `(minor/2, minor*55/100)` (unit follows via align_to).

---

## 3. Tab "Shop" (`lv_demo_widgets_shop.c`)

Tab page: **flex ROW_WRAP**. Three cards: summary (full width), top-products list, notifications.

### 3.1 Panel 1 — "Monthly Summary"
- obj, size **100% × SIZE_CONTENT**, pad_bottom **30**.
- Labels:
  - title `"Monthly Summary"`.
  - date: title style + muted overlay → `"8-15 July, 2021"`.
  - amount: title `"$27,123.25"`.
  - hint: normal label `LV_SYMBOL_UP + " 17% growth this week"`, text color **GREEN main**.
- **chart3**: type **STACKED**; div_line_count(hdiv=**6**, vdiv=**0**); point_count **7**; empty event cb registered.
  - ser4 **GREEN main**, 7 values `lv_rand(20, 40)`.
  - ser5 **BLUE main**, values `lv_rand(15, 30)`.
  - ser6 **RED main**, values `lv_rand(15, 30)`.
  - (Fill loop runs 8 iterations into a 7-point circular buffer → first value overwritten; net effect: 7 random points per series.)
- Layout:
  - **LARGE**: grid cols `{FR1, FR1}`, rows `{CONTENT(title), CONTENT(date), 20, CONTENT(amount), CONTENT(hint)}`. Texts col0 rows 0/1/3/4 START/START. chart3 size **100%×100%**, pad_column **DPX(30)**, cell col1 row0 span5 STRETCH/STRETCH.
  - **MEDIUM**: cols `{FR1, FR1}`, rows `{CONTENT, CONTENT, 200}`. title col0 row0, date col1 row0, amount col0 row1, hint col1 row1 (all START/CENTER). chart3 width = panel content width − 20, pad_column DPX(30), cell col0 span2 row2 END/STRETCH.
  - **SMALL**: cols `{FR1}`, rows 5×CONTENT (title, date, amount, hint, chart). chart3 width **95%**, height **VER_RES − 70**, **max_height 300**, cell row4 END/START.

### 3.2 "Top products" list
- obj: flex **COLUMN**, flex_grow 1, **flex_in_new_track true**, height 100%; SMALL: height 100%; else **max_height 300**.
- Title `"Top products"`.
- **5 shop items**, all image `img_clothes` (**56×56** ARGB8888), name `"Blue T-shirt"`, category `"Clothes"`, prices in order: **$722, $411, $917, $64, $805**.
- Item template (`create_shop_item`): obj, all styles removed, size 100% × SIZE_CONTENT; grid cols `{CONTENT, 5, FR1, FR1}`, rows `{FR1, FR1}`:
  - image col0 row0 span2 START/START.
  - name label col2 row0 START/**END**.
  - category label (muted) col2 row1 START/START.
  - price label col3 row0 **END/END** (right-aligned).

### 3.3 "Notification" card
- obj: flex COLUMN, flex_grow 1, height 100%; SMALL: new track + height 100%; else max_height 300.
- Title `"Notification"`.
- **6 checkboxes** (static texts), states:
  | text | state |
  |---|---|
  | Item purchased | default |
  | New connection | default |
  | New subscriber | CHECKED |
  | New message | DISABLED |
  | Milestone reached | CHECKED + DISABLED |
  | Out of stock | default |
- No event handlers (pure display + native checkbox toggling).

---

## 4. Assets & symbols
| Asset | Size | Format | Used in |
|---|---|---|---|
| `img_demo_widgets_avatar` (avatar.png) | 160×154 | ARGB8888 | Profile card |
| `img_clothes` (clothes.png) | 56×56 | ARGB8888 | 5 shop items |
| `img_lvgl_logo` (lvgl_logo.png) | 42×42 | ARGB8888 | Tab bar (LARGE only) |
| `img_demo_widgets_needle` | 100×9 | ARGB8888 | Network-speed gauge needle, pivot (3,4) |

- Built-in FontAwesome symbols used: `LV_SYMBOL_ENVELOPE`, `LV_SYMBOL_CALL` (profile icons), `LV_SYMBOL_UP` (growth hint), `LV_SYMBOL_TINT` (color-changer button, via bg_image_src).
- Fonts: built-in Montserrat 12/14/16/18/20/24 (`.fnt` files in assets/font are unused by the C demo).
- Random data: `lv_rand` — values differ per run; ranges are what matter (charts 10–80; shop 20–40 / 15–30).

## 5. Cross-cutting behaviors summary (event → effect)
| Trigger | Effect |
|---|---|
| Color dot click | Theme re-init (primary, primary+3 secondary), style_icon color, chart1/ser1 + chart2/ser3 colors |
| Color toggle click / dot focus | Expand/collapse pill, 200 ms width+opacity anim |
| Textarea focus (pointer/encoder) | Show keyboard, shrink tabview by kb height, scroll ta into view |
| Textarea defocus / kb READY / CANCEL | Hide keyboard, restore tabview height, reset indev |
| Birthday ta focus (pointer) | Modal calendar on layer_top (grey 50% scrim), month 1990-01, header dropdown |
| Calendar date pick | Fill ta `DD.MM.YYYY`, close modal |
| Slider drag | Custom value bubble above knob (grey-darken3 bg, white text) |
| Chart press/release | Point highlight (outline for line / shadow for bar) + value bubble; gradient area fill always drawn under lines |
| scale1 anims (3, infinite) | Ring value 20–100 + "Revenue/Sales/Costs: N %" labels |
| scale2 timer (100 ms) | Session counters bounce 1400–4500; donut angles recomputed (2° gaps); labels |
| scale3 anim (infinite) | Needle + numeric label 10–60; repositions on SIZE_CHANGED |
| Tabview delete | Reset 4 shared styles; scale2 timer + scale3 section styles cleaned on their DELETE |
