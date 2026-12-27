# Design v2: 不定高虚拟表格 + 工业趋势图(实时 / 历史)

Status: PROPOSED(设计稿,待确认后分批实施)。
红线不变:纯 `java.base` · 4 方法 JNI · 零 C→Java upcall · Public-API-Only LVGL ·
append-only Wire · 单批单 commit · 先红后绿。

本文回答两个问题:
1. **不定高虚拟表格**怎么设计(Phase 2.2 延后项),参考 Compose / SwiftUI。
2. **工业趋势图**(实时 + 历史)新增 demo;历史趋势加载大量数据、查询、光标取值、
   前后滚动;**大数据是否需要虚拟化**,参考 Compose / SwiftUI。

---

## Part A — 不定高虚拟列表 / 表格

### A.1 为什么定高 MVP 不够

现有 `LazyList`(Batch 2.1)是**定高**:`topSpacer(first*h) + 窗口项 + bottomSpacer((count-1-last)*h)`,
总高精确 `count*h`,滚动条比例精确,`scrollY → index = scrollY / h` 是 O(1)。
真实表格行高常常不定:文本换行(1–3 行)、可展开行、混排卡片。定高假设失效。

### A.2 Compose 怎么做(LazyColumn 不定高)

`LazyColumn` 不预知所有行高。核心机制:

- **锚点状态**:`LazyListState.firstVisibleItemIndex` + `firstVisibleItemScrollOffset`
  (第一个可见项的索引 + 该项内像素偏移)。滚动以"索引+偏移"为锚,而非绝对像素。
- **按需测量 + 估算**:可见项真实测量;未测量项用**估算高度**(同 `contentType`
  的已测均值,或初始估计)。总滚动范围 = 已测高度和 + 未测数 × 估算。
- **测量缓存**:`LazyListMeasuredItemProvider` 只缓存视口附近已测项,**不保留 O(n)
  全量高度表**。远离视口的项被回收,高度信息退化为估算。
- **收敛式滚动条**:未全部测量前,滚动条 thumb 大小/位置是**近似**的,随滚动逐步
  收敛。Compose 接受这种近似(用户极少察觉)。
- `key` 稳定身份;`contentType` 复用池(同类行共享测量/复用)。
- `scrollToIndex(i)` 对未测项同样用估算定位,落点后再修正。

### A.3 SwiftUI 怎么做(LazyVStack / List)

- `LazyVStack` 在 `ScrollView` 内惰性创建视图,高度由内容固有尺寸决定。
- `List` 底层 UITableView/UICollectionView:**self-sizing cell + estimatedRowHeight**。
  滚动指示器在 cell 实测前是近似的,实测后修正。
- `ScrollViewReader.scrollTo(id, anchor:)` 编程式定位。
- 同样保留估算高度,随 cell 出现逐步修正。**不预计算全量前缀和**。

### A.4 共同原则

> **锚点(索引+偏移)+ 已测缓存 + 全局估算**;总高是估计值,随滚动收敛。
> 不为"精确滚动条"付出 O(n) 全量测量/存储代价。

### A.5 本框架的设计(纯 Java,LVGL 原生滚动条)

LVGL 原生滚动条需要一个**总内容高度**。两条路线,按场景选:

**路线 1(推荐 MVP,Compose 式估算)** — 行高未知、靠测量:
- 高度模型:`estimatedHeight`(初始估计或 per-contentType 均值)+ 有界
  `Map<index, measuredHeight>`(LRU,只留视口附近)+ 运行均值更新。
- 总高 ≈ `measuredSum + (count - measuredCount) * estimate`。
- spacer:已测区间用实测和,未测区间用 `estimate`。`scrollY → index` 用估算反查,
  落点后按实测修正锚点。
- 滚动条近似收敛(与 Compose/SwiftUI 一致)。**无 O(n) 结构**,内存 O(视口)。
- 适合:文本换行表格、卡片流、行高差异不大的列表。

**路线 2(数据驱动精确)** — 行高可由数据算出:
- 传入 `heightFn(index) -> px`(如 `base + wrapLines(text)*lineH`)。
- 建 **Fenwick 树(树状数组)** 维护高度前缀和:`O(log n)` 查询/更新,`scrollY ↔ index`
  精确,滚动条精确。内存 O(n) 个 int(100k 行 ≈ 400KB)。
- 嵌入式内存敏感时用**分块前缀和**(block=256):块和数组 O(n/256) + 仅对访问过的块
  物化逐项高度,基线内存降到 ~1.6KB/100k 行。
- 适合:行高可计算的规整表格、需要精确 `scrollToIndex` / 精确滚动条的场景。

**统一 DSL(两条路线共用)**:
```java
// 路线 1:估算 + 实测
El.lazyColumn(
    count,
    HeightModel.estimated(48),          // 初始估计;测量后自动收敛
    overscan, keyFn, itemBuilder);

// 路线 2:数据驱动精确
El.lazyColumn(
    count,
    HeightModel.fixed(i -> 40 + wrapLines(rows[i]) * 18),  // Fenwick 前缀和
    overscan, keyFn, itemBuilder);
```
- `LazyListController` 增 `firstVisibleIndex()` / `firstVisibleItemScrollOffset()`
  (Compose 式锚点)、`scrollToIndex(i, anchor)`。
- 复用现有 SCROLL / SIZE_CHANGED / SCROLL_TO,**无需改 C/Wire**(测量经
  SIZE_CHANGED 或 `lv_obj_get_height` 回读;后者需一个只读 pull,可复用现有
  command-pull 机制,不新增 upcall)。
- 多列网格(Phase 2.2 另一半):`lazyGrid(columns, ...)` 复用同一高度模型,
  行高 = 该行最高 cell;建议二期再做,先打通不定高单列。

### A.6 验证

- `LazyVariableHeightTest`:混排行高(1–3 行),dumpTree 断言活跃节点 ≈ 可见+2*overscan;
  估算路线滚动条收敛、精确路线 `scrollToIndex` 落点像素误差 < 1 行;纯滚动 memo-skip。
- `LazyVariableHeightExample`:SDL 实测帧率/内存,滚动条收敛可视化。

---

## Part B — 工业趋势图(实时 + 历史)

### B.1 已核实的 LVGL 9.6.1 chart 能力(public API)

| 能力 | API | 现状 |
|---|---|---|
| 实时流式追加 | `lv_chart_set_next_value` + `UPDATE_MODE_SHIFT/CIRCULAR` | 需新增 update-mode prop |
| 批量载入窗口 | `lv_chart_set_series_values` | 已有 SERIES blob(全量替换) |
| Y 轴范围 | `lv_chart_set_axis_range` | 已有 CHART_AXIS |
| 光标线 | `lv_chart_add_cursor` / `set_cursor_pos_x` / `set_cursor_point` | **需新增 cursor props** |
| 按压取点 | `lv_chart_get_pressed_point` | 已接 CHART_PRESSED=151 |
| 点像素位置 | `lv_chart_get_point_pos_by_id` | 可经 command-pull |
| 环形起点 | `lv_chart_set_x_start_point` | 实时环形可用 |
| 非均匀时间轴 | `LV_CHART_TYPE_SCATTER`(x,y 对) | 已有 CHART_TYPE |
| 面积填充 | CHART_AREA_FILL=152 | 已有 |
| **缩放** | **9.6.1 无内置 zoom_x** | → 走数据域重采样(见 B.4) |

### B.2 实时趋势(小数据,**无需虚拟化**)

- 环形缓冲:最近 N 点(如 60s × 10Hz = 600 点)。
- `UPDATE_MODE_SHIFT` + 每 tick `set_next_value`(或 SERIES 全量替换环形快照)。
- X 轴时间窗自动左移;Y 轴 auto-range 或固定量程。
- 数据有界 → 固定大小 chart 周期刷新即可。**这就是 Compose/SwiftUI 实时图的做法:
  只画可见滑动窗口,数据是 bounded buffer**(Vico / Swift Charts 同理)。

### B.3 历史趋势(大数据,**需要虚拟化——但是在数据域**)

**关键区分**:列表虚拟化是"只挂载可见的 **item 视图**";图表虚拟化是"只载入/重采样
可见的 **数据窗口**"。二者是不同的虚拟化轴。

- 大数据:1 年 @1Hz ≈ 3150 万点;即使 100 万点,LVGL chart 每序列存 `point_count`
  个 int(4MB/序列),且每帧画百万线段——**不可能全量加载/绘制**。
- **正确做法**:chart 永远只渲染 ~W 个点(W=像素宽),无论窗口跨 100 还是 1 亿原始采样。
  内存与绘制成本 = **O(可见像素)**,而非 O(总采样)。

**Compose / SwiftUI / 业界参考**:
- **Compose(Vico / YCharts)**:持有数据源,但渲染器只处理**可见 x-range** 内的点,
  并**降采样到 ~宽度像素**(LTTB 或 min/max-per-bucket)。
- **SwiftUI Charts**:`.chartXScale(domain:)` 设可见域;海量数据需**预聚合**后再喂入
  (Charts 不自动降采样百万点)。
- **TradingView lightweight-charts**(金融图典范):**数据序列 + 可见 logical range +
  time-scale**;只渲染可见 bar,回滚时**分页加载历史**。这正是"虚拟化数据加载"。

> **共同原则**:分离**数据管理**(全量/分页数据源,按时间范围查询)与**渲染**
> (固定分辨率的降采样窗口)。这就是图表的"虚拟化"。

### B.4 历史趋势架构

```
TrendDataSource (抽象)
  query(startTs, endTs, maxPoints) -> DecimatedSeries   // 按时间范围查询 + 降采样
  ├─ InMemorySource   : demo 用,合成 100 万采样
  └─ PagedFileSource  : 真海量,按 chunk 懒加载(内存 O(已加载 chunk))

ViewportState
  State<TimeWindow> window   // startTs/endTs,pan/zoom 改变它
  State<Cursor> cursor       // ts + value + series

渲染管线(window 变化时):
  query(window, maxPoints=2*W) → 降采样 → SERIES 全量替换 → lv_chart_refresh
  POINT_COUNT = 降采样后点数(≤ 2W);CHART_AXIS 时间/数值刻度
```

**降采样算法**(工业信号优先保真):
- **min/max-per-pixel-bucket**(推荐):每像素桶取 min+max 两点,**保留尖峰/瞬态**
  (工业趋势最关键),输出 ≤ 2W 点。
- **LTTB**(Largest-Triangle-Three-Buckets):保形状,适合平滑信号;可选。
- 缩放 = 改变 window 跨度后**重新降采样**(数据域 zoom,绕开 LVGL 无内置 zoom)。

**光标取值**:
- `lv_chart_add_cursor`(VER 竖线)+ `set_cursor_pos_x`(跟随手指/旋钮)。
- 像素 X → 时间戳 → 在(降采样/原始)数据二分查值 → 读数面板(时间 + 值 + 单位)。
- `set_cursor_point` 吸附到最近点;`get_pressed_point`(151)给点索引。
- 新增 append-only props:`CHART_CURSOR_POS`(x,y)、`CHART_CURSOR_POINT`(series,id)、
  `CHART_UPDATE_MODE`(shift/circular)。 cursor 对象 C 侧按 chart 懒创建/回收。

**前后滚动 / 查询 UI**:
- ◀ ▶ 按钮 / 水平拖动 / 旋钮:window 平移一个分数;mousewheel / 捏合:zoom。
- 时间范围选择(1h/1d/1w 预设 + 起止时间输入)+ jump-to-time。
- window 变化 → 重查询 + 重降采样 + SERIES 替换(纯 Java 闭环,事件复用)。

### B.5 Demo 设计:`TrendApp`(480×320 起,自适应到桌面)

两个页签(Navigator 或 keyed pageSlot):
1. **Realtime**:多通道(温度/压力/流量)滑动窗口,面积填充,auto-range,
   暂停/继续,量程切换。bounded ring,周期 tick。
2. **Historical**:100 万合成采样;时间范围查询 + ◀▶ 平移 + zoom;光标竖线 +
   读数面板(时间/值);min/max 降采样;可选"原始采样表"侧栏用 **LazyColumn**
   (与 Part A 联动:大数据表格虚拟化)。

### B.6 "是否需要虚拟化"——明确结论

| 场景 | 数据规模 | 虚拟化? | 方式 |
|---|---|---|---|
| 实时趋势 | 有界环形(数百点) | **否** | 固定 chart 周期刷新 |
| 历史趋势图 | 10 万–千万采样 | **是(数据域)** | 时间窗 + 降采样到 ~像素宽;可选分页加载 |
| 历史原始采样表 | 海量行 | **是(视图域)** | LazyColumn(定高/不定高) |

图表**不**用 LazyColumn 式视图回收(它只渲染一条降采样折线,一个 chart 对象);
它的虚拟化是**降采样 + 窗口化**,与 Compose/SwiftUI 图库及 TradingView 一致。

### B.7 新增 Wire(append-only,155 之后)

- `CHART_UPDATE_MODE=156`(I32:0 shift / 1 circular)
- `CHART_CURSOR_POS=157`(BLOB:x,y;C 懒创建 cursor)
- `CHART_CURSOR_POINT=158`(BLOB:series,id;吸附)
- (实时追加可继续用 SERIES 全量替换,无需新增 streaming op;若需增量再议)

### B.8 验证

- C 断言:cursor 懒创建/回收、update-mode shift 环形正确、降采样窗口 SERIES 替换后
  点数 ≤ 2W;mask/axis 正确。
- Java 契约:`TrendDataSource.query` 降采样点数上限、min/max 保尖峰、window→SERIES 编码。
- `TrendApp` selftest:实时 tick 推进、历史 query/pan/zoom 后 POINT_COUNT 有界、
  光标读数命中正确采样。
- SDL 视觉:实时滑动、历史平移/缩放、光标竖线 + 读数。

---

## 实施分期(建议)

| 批次 | 内容 | 层 | Wire |
|---|---|---|---|
| 4.1 | 不定高路线 2(HeightModel.fixed + Fenwick/分块前缀和)+ 锚点 + Example/Test | 纯 Java | 无 |
| 4.2 | 不定高路线 1(估算+实测收敛)+ contentType 复用 | 纯 Java | 无(或只读 pull) |
| 4.3 | 趋势 C 侧:cursor 懒创建/回收 + update-mode + props 156–158 | C+Wire | append 156–158 |
| 4.4 | TrendDataSource + 降采样(min/max)+ ViewportState + 契约测试 | 纯 Java | 无 |
| 4.5 | TrendApp demo(实时 + 历史)+ selftest + SDL 视觉验收 | demo | 无 |
| 4.6 | (可选)历史原始采样表接 LazyColumn;多列 lazyGrid | 纯 Java | 无 |

每批:先红后绿 · C 断言 + Java 契约 + example + 手册章节 + lesson · 单批单 commit。