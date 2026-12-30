# Plan: RichEdit — 继承原生 spangroup 的可编辑富文本(代码编辑器地基)

> 状态:**B1–B6 全部实现并提交**(lesson 142–155);RichEdit 主线完工。B6 虚拟键盘用方案 B
> (LVGL 原生 lv_keyboard + 自定义 C 回调路由 KEY 到编辑器,KB_TARGET=181,不改 LVGL 源码)+
> 只读/编辑双模式 + 键盘可选。键盘渲染须 floating(true)+align(BOTTOM_MID)+fontSize(16)。
> lesson 156:框架/应用抽离——EditorModel 语言无关(SyntaxHighlighter 可插拔),高亮移到
> io.lvjb.syntax(Java/C++/Shell/HTML/Python,VSCode Dark+);VSCode 风格 demo
> io.lvjb.demo.editor.CodeEditorApp(5 语言切换 + 原生键盘 + 只读)。
> 方式:**LVGL 公开 API 扩展**(T1 wrap,不改 LVGL 源码、不引 private 头)+ **方案 A**(Java 上层持有业务逻辑与 T2 复合)。
> 默认字体:**Maple Mono v7.9**(Regular/Bold/Italic/BoldItalic,assets/fonts,应用经 FontRegistry 可替换)。
> 方法论:单批单 commit · 先红后绿 · 每批 C 断言 + Java 契约 + example + 门禁 + lesson。
>
> **B1 实现注记**:① 真 C 子类化需 `lv_obj_class_private.h`(触 public-API-only 红线),故改用纯公开 T1 wrap
> (`lv_spangroup_create` + 实例 `lv_obj_add_event_cb` + 侧表状态),功能等价。② 按用户要求**原位重构**:
> 复用既有 **SPAN 控件(30)+ SPANS prop(85)**(旧 color-only span 未被使用),**不留 V2 平行定义**;
> `vt_span` 指向 `lvjb_vt_richedit`,旧 `lvjb_display_spans` 移除;`Display.spans` 升级为 (texts,argbs,sizes,flags)。详见 lesson 142。

---

## 0. 目标与定位

用 LVGL **公开 widget-class 子类化机制**创建一个通用 `RichEdit` 控件:
`base_class = &lv_spangroup_class`,继承原生富文本布局/换行/逐 span 样式能力,
扩展「per-span 字体字重 + 增量 span + 光标/选区 overlay + 细粒度输入事件」。
**不修改任何 LVGL 源码**。

**方案 A 分工**(契合框架 T2 偏好,design.md:294):
- **C / LVGL(通用控件)**:富文本显示 + 样式 + 增量 span + 光标 overlay + key/click 事件发射。
- **Java(T2 复合控件)**:编辑器大脑 —— 文本缓冲 / 分词 / 光标选区 / undo / 虚拟化;
  经 props 驱动 spans 与光标,处理 key 事件。**状态驱动真值在 Java**。

### 红线全程约束
| 红线 | 本计划如何守 |
|---|---|
| 零 demo 专属 C | RichEdit 是**通用控件**(像 button/span),非编辑器专属;编辑器逻辑全在 Java demo 层 |
| Public-API-Only LVGL | 子类化用公开 `lv_obj_class_t` + 公开 spangroup API;**零 LVGL 源码改动** |
| JNI < 10 | **不新增 JNI**;显示走 prop blob,输入/坐标走 event buffer |
| 单 ByteBuffer diff | spans/cursor 经 prop;事件经现有 event buffer |
| append-only wire | 新 WidgetType/PropId/EventType 一律追加新 id |
| 零 C→Java upcall | C 只发事件;Java 拉/驱动;无回调 |
| 状态驱动 | 编辑器模型在 Java State,C 仅渲染+输入面 |

---

## 1. 技术基础(已核实)

- **子类化**:`const lv_obj_class_t lvjb_richedit_class = { .base_class=&lv_spangroup_class,
  .constructor=…, .destructor=…, .event=…, .instance_size=sizeof(lvjb_richedit_t),
  .editable=LV_OBJ_CLASS_EDITABLE_TRUE, .group_def=LV_OBJ_CLASS_GROUP_DEF_TRUE, … }`。
  经 `lv_obj_class_create_obj` 创建;继承 spangroup 全部行为。**公开机制,零源码改动**。
- **公开 spangroup API**:`lv_spangroup_add_span`(追加)/`delete_span`/`get_child(id)`/
  `set_span_text`/`lv_span_get_style`+`lv_style_set_text_color`/`text_font`/
  `lv_spangroup_get_span_coords`(返回 `{heading,middle,trailing}` 三 `lv_area_t`)/`refresh`/
  `set_mode(BREAK/FIXED/EXPAND)`/`set_max_lines`/`get_max_line_height`。
  **注意:无 insert-at-index / move_span 公开 API**(增量以「按 index 替换」为主)。
- **输入**:`LV_EVENT_KEY` 的 param = `uint32_t` 键码(UTF-8 字符或 `LV_KEY_*`);
  控件 `focusable` + 加入 indev group 即可收键(参照 textarea:903 的 KEY 分派)。
  点击定位经 `LV_EVENT_PRESSED/RELEASED`(参照 textarea `update_cursor_position_on_click`)。
- **框架先例**:`lvjb_widget_vt{class_p,create,set}` 注册表(lvjb_widgets.c);
  lottie 自定义类懒解析;BUTTON 宿主 label 的 T2 复合;`vt_vector` 用 `lv_obj_class`。
- **空闲 id**:`WidgetType.RICHEDIT(41)`(CANVAS=40 之后);`PropId` 170+(POINTER_LOCAL=169 之后);
  `EventRecord.TYPE_KEY=11`(TYPE_SCROLL=10 之后)。
- **字体设施(已具备,直接复用)**:`FontRegistry.register(name, path)`(逻辑名→TTF 路径,平台解析,
  **应用层可替换/重注册**)+ 别名 + fallback 链 + `STYLE_NORMAL/ITALIC/BOLD` + `KERNING_NORMAL/NONE`;
  `TextStyle.ttf(size, argb, chain…)`(任意像素字号 TTF + FreeType bold/italic flags)。
  **现状无等宽字体资产**(assets/fonts 仅 Lato/fa-solid/NotoSansSC/Ubuntu)→ 需**内置一个等宽 TTF 做默认**。
- **虚拟键盘(已具备控件)**:`El.keyboard()` / `WidgetType.KEYBOARD` + `KB_MODE`(lower/upper/number/special)。
  **注意**:LVGL `lv_keyboard_def_event_cb` 硬调 `lv_textarea_add_char(keyboard->ta, c)`——
  **keyboard 原生只驱动 textarea**,不直接驱动 spangroup 子类;RichEdit 需输入路由设计(见 B3)。

---

## 2. 架构分层

```
┌─ Java T2 复合:RichEdit composable + EditorModel ─────────────┐
│  文本缓冲(gap buffer/piece table) + 行索引                    │
│  Tokenizer(按语言 lexer)→ 可见行 token 列表                   │
│  光标/选区模型 + undo/redo 命令栈                              │
│  虚拟化:scrollY → 可见行区间 → 仅构建可见 spans               │
│  几何:等宽 advance/lineHeight + scroll → 光标/选区像素矩形     │
│  驱动:SPANS_V2 / SPAN_SET_AT / CURSOR_RECT / SELECTION_RECTS  │
│  处理:TYPE_KEY / click 事件 → 模型编辑 → 重 tokenize → 重发   │
└──────────────────────────────────────────────────────────────┘
                 │ props(单缓冲 diff)        ▲ events(event buffer)
                 ▼                           │
┌─ C 通用控件:lvjb_richedit_class(base=lv_spangroup_class)────┐
│  继承 spangroup 显示/布局/换行                                 │
│  SPANS_V2:逐 span text+argb+fontSize+flags(bold/italic)       │
│  FONT_FAMILY:FontRegistry 名/链(默认内置等宽 "mono",可替换)  │
│  SPAN_SET_AT:按 index 替换 span 文字+样式(增量)              │
│  光标/选区 overlay 子 obj(CURSOR_RECT/SELECTION_RECTS 驱动)   │
│  constructor:focusable+group;event:KEY/click → 发事件         │
│  输入:物理键盘(indev KEY)+ 虚拟键盘(KEYBOARD 路由)→ TYPE_KEY │
└──────────────────────────────────────────────────────────────┘
```

---

## 3. 批次总览(单批单 commit)

| 批 | 内容 | 关键产物 | 风险 |
|---|---|---|---|
| **B1** ✅ | 富文本控件(原位重构 SPAN)+ 颜色/字号/字重 + 字体 | SPAN(30)、SPANS(85)、FONT_FAMILY(175)、Maple Mono | T1 wrap(非 C 子类) |
| **B2** ✅ | 增量 span(按 index 替换/追加/删除) | SPAN_SET_AT(176)、SPAN_DELETE_AT(177) | 并行字体追踪;LVGL 无 insert-at-index |
| **B3** ✅ | 物理键盘输入面(复用通用 KEY 路径)+ El.richEdit/onKey | CLICK_FOCUSABLE、LV_EVENT_KEY(21)、RichEditInputExample | 修饰键/IME 延后;虚拟键盘延后 |
| **B4** ✅ | 光标/选区 overlay(C DRAW_POST)+ Java EditorModel(T2) | CURSOR_POS(178)、SELECTION_RECTS(179)、EditorModel、CodeEditorExample | 光标移动不重建 SPANS(性能);逐行 tokenize 缓存 |
| **B5** ✅ | 虚拟化 + 滚动 + 行号 + CodeEditorDemo | FONT_METRICS(180)、RichEditView、CodeEditorDemo | 仅渲染可见窗(279 行→22);窗口相对光标 |

每批门禁:`ctest --test-dir build/cm` + `tools/run-java-tests.sh` + `tools/run-examples.sh`
+ `tools/check-base-only.sh`;C 改动重编 `build/cm` 与 `build/cm-sdl` 两棵树。

---

## 4. 各批详细

### B1 — C 子类骨架 + SPANS_V2 ✅(已实现,见 lesson 142)
> **实现与原计划的差异**:① 真 C 子类需 private 头(触红线)→ 改纯公开 **T1 wrap**;② 按用户要求
> **原位重构**复用 **SPAN(30)+SPANS(85)**,不留 RICHEDIT(41)/SPANS_V2(170) 平行定义;③ 内置默认字体
> 定为 **Maple Mono v7.9**(四变体)。下文为原始规划,实际以 lesson 142 为准。
**Wire(append-only)**
- `WidgetType.RICHEDIT = 41`。
- `PropId.SPANS_V2 = 170`,blob v1:
  `ver u8|pad u8|count u16| count*( argb u32|fontSize u16|flags u16|textLen u16|utf8[textLen] )`
  flags bit0=bold bit1=italic bit2=underline。
- `PropId.FONT_FAMILY = 175`(str:FontRegistry 名/别名链,默认 `"mono"`;空=用默认)。
**C**(`native/src/core/lvjb_richedit.c`,新通用文件)
- 定义 `lvjb_richedit_class`(base=&lv_spangroup_class)+ `lvjb_richedit_t`(暂存字体缓存指针)。
- `richedit_create`:`lv_obj_class_create_obj(&lvjb_richedit_class,parent)`。
- `richedit_set`:SPANS_V2 → 删旧 span → 逐 span `add_span`+`set_span_text`+
  `lv_style_set_text_color`+`lv_style_set_text_font`(fontSize→字体实例)+ bold/italic 字体选择 → `refresh`。
- 注册 `vt_richedit` 进 `lvjb_widget_vt` 表。
- **字体策略(复用既有 TTF 设施)**:
  - **应用层可替换**:经 `FontRegistry.register(name, ttfPath)` 注册/替换;RichEdit 按 `FONT_FAMILY`
    选字体族(默认 `"mono"`),应用可注册自己的等宽/编程字体(如 JetBrains Mono/Fira Code)覆盖。
  - **内置等宽默认**:**新增一个等宽 TTF 资产**(如 `assets/fonts/UbuntuMono-Regular.ttf` 或
    DejaVuSansMono 子集)+ bold/italic 变体(或 FreeType 合成),启动时注册为 `"mono"` 默认别名。
  - **字号/字重**:fontSize → FreeType 按字号建实例并缓存(`lv_freetype_font_create`,复用 FontRegistry
    的 size/style 机制);bold/italic 用 `STYLE_BOLD/ITALIC` flags。批内先支持有限字号(12/14/16/18)。
  - **等宽度量**:取字体 advance/lineHeight 供 Java 几何计算(光标/选区/虚拟化);可经坐标/度量事件回传。
**Java**
- `WidgetType.RICHEDIT`、`PropId.SPANS_V2`、`Display.spansV2(String[] texts,int[] argbs,int[] sizes,int[] flags)`。
**测试(先红后绿)**
- C:创建 richedit,设 3 span(红 14 bold / 绿 16 / 蓝 14 italic),`px_is` 验各 span 颜色 +
  `lv_spangroup_get_span_count==3`;红验证=忽略 fontSize/flags 应失败。
- Java:`spansV2` 编码契约 + base-only。
- example:`RichEditShowcase`(多色多字号富文本)。
- lesson 142。

### B2 — 增量 span ✅(已实现,见 lesson 143)
> **实际 wire**:`SPAN_SET_AT=176`(blob `index u16|argb u32|fontSize u16|flags u16|len u16|utf8`,
> index==count 追加,index>count 无操作)、`SPAN_DELETE_AT=177`(i32 index,删除+移位)。未用 SPAN_CLEAR;
> 字体追踪改并行数组 fonts[i]。下文为原始规划(171/172 已废),实际以 lesson 143 为准。
**Wire**:`PropId.SPAN_SET_AT=171`(blob:`index u16|argb u32|fontSize u16|flags u16|textLen u16|utf8`),
`SPAN_CLEAR=172`(i32 保留/清空)。
**C**:`SPAN_SET_AT` → `lv_spangroup_get_child(group,index)` → `set_span_text` + 改 style → `refresh`。
  index 越界 → 拒绝(返回 false)。**结构增删**(插入/删除行)仍走 SPANS_V2 全量重建可见窗(B5 虚拟化使其廉价)。
**测试**:C 替换中间 span 文字/颜色,验像素变化 + 其余 span 不变;红验证=不 refresh 应失败。
  Java 编码契约 + example 增量更新。lesson 143。
**说明**:LVGL 无 insert-at-index 公开 API,故「按 index 替换」为增量主路径;真插入/删除由可见窗重建覆盖。

### B3 — 输入面 + TYPE_KEY(最高风险批)✅(物理键盘已实现,见 lesson 144)
> **实现与原计划的差异**:① **复用既有通用 KEY 路径**(EventMask bit5 → LV_EVENT_KEY=21 →
> record_type INPUT、payload0=键码),**未新增 TYPE_KEY=*** record type;El.onKey(IntHandler) 已存在。
> ② C 仅加 `LV_OBJ_FLAG_CLICK_FOCUSABLE`(richedit_create);KEY 发射/focus group 均复用现有基础设施。
> ③ **修饰键(payload1)/IME 延后**(LVGL keypad 导航导向);**虚拟屏幕键盘延后**(用户要求最后)。
> ④ 物理键盘视觉验证受 termux-x11 限制(xdotool 合成键不达 SDL),改以合成 keypad indev C 测试 +
> Host 合成 KEY 编辑环证明。下文为原始规划,实际以 lesson 144 为准。
**Wire**:`EventRecord.TYPE_KEY=11`;`payload0`=键码(UTF-8/LV_KEY_*),`payload1`=修饰键位掩码
  (bit0=shift bit1=ctrl bit2=alt,若能获取)。
**C**
- constructor:`lv_obj_add_flag(obj,LV_OBJ_FLAG_CLICK_FOCUSABLE)`;加入默认 indev group;
  `lv_obj_add_event_cb(obj, richedit_event_cb, LV_EVENT_KEY, …)` + PRESSED/RELEASED。
- `richedit_event_cb`:KEY → 取 `lv_event_get_param` 键码 → 经现有事件通道发 TYPE_KEY;
  click → 发坐标(可复用 TYPE_INPUT/PRESSED 或新增 TYPE_CLICK_POS)。

**双输入通道(物理键盘 + 虚拟屏幕键盘),统一到 TYPE_KEY**
- **物理键盘**:RichEdit 聚焦 + indev group → SDL keypad 投递 `LV_EVENT_KEY` → TYPE_KEY → Java。
- **虚拟屏幕键盘**:复用 `El.keyboard()`(KEYBOARD 控件,KB_MODE 切换 大小写/数字/符号),
  聚焦 RichEdit 时弹出。**路由难点**:LVGL `lv_keyboard_def_event_cb` 硬调
  `lv_textarea_add_char(keyboard->ta,…)`,只驱动 textarea。两条路线:
  - **路线 ii(推荐,统一 TYPE_KEY)**:给 keyboard 挂**自定义 event cb**(公开 `lv_obj_add_event_cb`),
    读按下键(`lv_keyboard_get_selected_button` + button map)→ 直接发 TYPE_KEY 给 Java,
    **绕过 textarea 写入**(不挂真实 textarea / 覆盖默认 cb)。Java 物理+虚拟**单一输入路径**。
  - **路线 i(回退,复用既有接线)**:RichEdit 复合内挂一个**隐藏 textarea 输入阱**,
    keyboard `lv_keyboard_set_textarea` 指向它;textarea `VALUE_CHANGED` → Java `onTextChanged`/`getText`
    → 应用到编辑器模型。复用现成 keyboard↔textarea↔getText,但引入 textarea C 缓冲(仅作瞬时输入阱,
    全量文件仍在 Java 模型)。
  - 取舍:优先 ii(干净、无 textarea、统一路径);若自定义 keyboard cb 复杂度高则回退 i。两者均通用 C + 公开 API + 事件,守红线。
**Java**:`El.richEdit(State<…>)` helper + `El.KeyHandler{onKey(int key,int mods)}` +
  `onKey(…)` 注册;Host 分派 TYPE_KEY → KeyHandler。虚拟键盘:`El.keyboard()` 聚焦时挂载 +
  KB_MODE 切换;输入统一走 KeyHandler(路线 ii)或 onTextChanged(路线 i)。
**测试**:C 注入 key 事件验 TYPE_KEY 记录键码;虚拟键盘按键 → TYPE_KEY(或 textarea 阱)→ Java;
  Java 契约 + example 物理/虚拟双通道收键回显。lesson 144。
**风险与缓解(诚实标注)**:
- LVGL keypad indev **面向导航**,修饰键(ctrl/shift)与 IME 组合(preedit)**非原生完备**。
  缓解:① 批内先做字符 + 导航键;② 修饰键经 SDL indev 扩展或伴随隐藏 textarea 捕获;
  ③ IME 组合可后续经 `LV_EVENT_INSERT`/专用 indev 迭代。**此批可能需多轮**,先红后绿逐步逼近。

### B4 — 光标/选区 overlay + Java 编辑器模型 ✅(已实现,见 lesson 145)
> **实际**:prop 用 **CURSOR_POS=178 / SELECTION_RECTS=179**(append-only,>177;非原计划 173/174)。
> C 侧 **LV_EVENT_DRAW_POST** 绘 caret/选区(真实字体度量 adv_w/line_height + content coords - scroll);
> **光标移动仅发 CURSOR_POS,不重建 SPANS**(核心性能收益)。Java **EditorModel**(io.lvjb.ui,T2):
> 行缓冲/delta cursor/选区/合并 undo/逐行 content-cached tokenizer。CodeEditorExample headless 断言
> 「光标移动 diff 含 CURSOR_POS 不含 SPANS」+ SDL 视觉验证。注意:EditorModel 非 State,需 rev State
> 触发 Host re-render。下文为原始规划,实际以 lesson 145 为准。
**Wire**:`PropId.CURSOR_RECT=173`(blob:`x f32|y f32|w f32|h f32|visible u8`),
`SELECTION_RECTS=174`(blob:`count u16|count*(x f32|y f32|w f32|h f32)`)。
**C**:constructor 建光标子 obj(细 rect)+ 选区 rect 池;set 按 prop 定位/显隐;
  光标闪烁可用 lv_anim(公开)。
**Java(T2,核心工作量)**
- `EditorModel`:gap buffer + 行索引;`insert/delete/moveCursor`;undo/redo 命令栈。
- `Tokenizer`:单语言 lexer(先 Java 或 JSON)→ token(text,color,flags)。
- 几何:等宽 advance/lineHeight + scroll → 光标/选区矩形 → CURSOR_RECT/SELECTION_RECTS。
- key 处理:TYPE_KEY → 模型编辑 → 重 tokenize 受影响行 → SPAN_SET_AT/SPANS_V2 + 光标 prop。
**测试**:Java 模型单测(编辑/undo/光标)+ 契约;C 光标定位像素断言;example 可编辑高亮。lesson 145。

### B5 — 虚拟化 + 滚动 + 行号 + demo ✅(已实现,见 lesson 146)
> **实际**:Java **RichEditView**(T2)按 scrollLine+lineHeight 只渲染**可见窗** span(279 行→~22);
> 光标/选区发**窗口相对**行号;行号 gutter 同步;auto-scroll 保持光标可见。**FONT_METRICS=180** pull
> (REC_FONT_METRICS=11,payload0=advance/payload1=line_height)供 Java 度量。CodeEditorDemo 高分辨率
> 可配(-Dcodeeditor.width/height,默认 960×640)。陷阱:poll_events 返回**记录数**;metrics 记录会被
> 首个 pump 消费(勿预 pump)。**lesson 147 修复**:原版仅 Java scrollLine 重渲染,spangroup 无溢出
> →滚轮/拖动无效;改为镜像 LazyList 的**原生可滚 viewport**(topSpacer+可见 RichEdit+bottomSpacer=全文高)
> + SCROLL 反馈派生窗口 + RichEditController SCROLL_TO 程序化滚动。实测拖动/PgDn 滚动生效。下文为原始规划,实际以 lesson 146/147 为准。
**Java**
- 虚拟化:scroll 容器 + 总高占位;scrollY → 可见行区间;spangroup 内容=可见行 spans,
  定位到可见偏移;**spangroup 本身不虚拟化**,故「可见窗重建」+ 容器滚动是主路径。
- 行号 gutter(独立 span/label 列,同步滚动);水平滚动(代码不换行,MODE_FIXED)。
- `CodeEditorDemo`:打开/编辑/高亮/滚动/undo 一个源码文件。
**测试**:综合 example(大文件滚动帧率 + 编辑正确)+ 视觉截图校验。lesson 146。

---

## 5. 红线合规检查表(每批提交前)
- [ ] 无 LVGL 源码改动(`git status` 仅 framework C/Java/docs)。
- [ ] 新 C 为通用控件,非 demo 专属。
- [ ] 仅公开 LVGL API(子类化 + spangroup 公开函数)。
- [ ] JNI 方法数仍 5(无新增)。
- [ ] wire 仅追加新 id;旧 id 语义不变。
- [ ] 无 C→Java upcall。
- [ ] 门禁全绿(ctest + Java + examples + base-only);C 改动两棵树重编。
- [ ] 先红后绿证据(临时破坏 → 失败 → 还原 → 绿)。

---

## 6. 风险与未决
1. **输入粒度与路由(B3,最高)**:修饰键/IME 组合非 LVGL keypad 原生完备;虚拟 keyboard 硬绑 textarea,
   需自定义 cb(路线 ii)或隐藏 textarea 阱(路线 i)路由到 RichEdit。可能需 indev 扩展,多轮迭代。
   先字符+导航+虚拟键盘基本输入,修饰键/IME 渐进。
2. **字体(B1)**:需**新增内置等宽 TTF 资产**(含 bold/italic 变体或合成)+ 多字号 FreeType 实例缓存;
   应用层经 FontRegistry 可替换。内存/加载成本需控(字号缓存上限 + 子集化)。等宽 advance 度量需回传 Java。
3. **虚拟化(B5)**:spangroup  lays out 全部 span,无原生虚拟化;靠可见窗重建 + 容器滚动,
   大文件滚动需测帧率。
4. **字符级光标坐标**:公开 API 仅 span 级 coords;等宽 + Java 自算几何可绕过,比例字体需字宽测量
   (measureText v2 backlog 关联)。
5. **增量结构编辑**:LVGL 无 insert-at-index;插入/删除行走可见窗重建,频繁结构编辑的性能需测。

## 7. 验收
- RichEdit 通用控件:多色多字号富文本显示 + 增量替换 + 收键 + 光标/选区 overlay,门禁全绿。
- **字体**:内置等宽 TTF 默认渲染;应用经 FontRegistry 注册替换字体后 RichEdit 随之切换;bold/italic 生效。
- **输入**:物理键盘与虚拟屏幕键盘均能输入(统一 TYPE_KEY 或 textarea 阱),KB_MODE 切换大小写/数字/符号。
- CodeEditorDemo:打开源码文件,语法高亮、键入编辑(物理+虚拟)、光标/选区、undo/redo、垂直/水平滚动、行号,
  大文件滚动流畅;截图视觉校验通过。
- 全程零 LVGL 源码改动、零新增 JNI、零 upcall、append-only、状态驱动真值在 Java。

## 8. 与 Compose 的差距收敛
完成后,本框架以「C 增强富文本显示 + Java T2 编辑器大脑」逼近 Compose 的
`BasicTextField + AnnotatedString + VisualTransformation` 体验;剩余差距集中在
「输入粒度(修饰键/IME)」与「增量协议」,均可 append-only 演进,不触红线。