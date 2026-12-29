# Plan 4.2 — 不定高估算路线(未知行高,实测收敛)+ contentType

Status: PROPOSED(待确认)。衔接 `docs/design-variable-height-and-trends.md` Part A.5 路线 1。
红线:纯 `java.base` · 零 upcall · Public-API-Only · append-only Wire · 单批单 commit · 先红后绿。

## 1. 现状(核实)
- `HeightModel`(4.1):仅 `fixed(px)` / `of(heightFn)`——**行高已知**(常量或数据函数)。
- `HeightIndex`(4.1):分块前缀和,`heightFn` 按需查询,`scrollY↔index` **精确**。
  它假设 `heightFn` 给出真高,**不适用于未知行高**。
- `LazyList.column`:topSpacer(prefixHeight(first)) + 窗口项 + bottomSpacer;SCROLL /
  SIZE_CHANGED 驱动窗口;`LazyListController.commandedY` 处理相对滚动。

## 2. 目标(Compose LazyColumn / SwiftUI List 的估算路线)
行高**未知**(文本换行、可展开行、混排卡片),靠**按需测量 + 全局估算**:
- 锚点(索引+偏移)+ 有界已测缓存 + 运行均值估算;总高是估计值,随滚动**收敛**。
- 内存 **O(视口)**,不建 O(n) 全量高度表;滚动条近似收敛(与 Compose/SwiftUI 一致)。
- `contentType` 同类行共享估算均值 + 复用。

## 3. 设计(纯 Java,零新增 JNI / upcall)

### 3.1 测量机制(关键决策)
**复用 `EventMask.SIZE_CHANGED`,不新增 JNI pull。** 每个挂载行订阅自身 SIZE_CHANGED:
行布局后真实高度经事件到达 → 写入已测缓存 + 更新运行均值。与现有 viewport
SIZE_CHANGED 同机制,纯 Java 闭环,**无 `lv_obj_get_height` 新 pull、无 upcall**。
(备选:新增只读 getHeight JNI——会扩 JNI 面,弃用。)

### 3.2 高度模型
`HeightModel.estimated(int initialEstimate)`(+ 可选 `contentTypeFn: IntFunction<Object>`)。
新增 `EstimatedHeightIndex`(与精确 `HeightIndex` 并列,统一接口):
- `estimate`:运行均值(初始 = initialEstimate;有 contentType 时按类型各算均值)。
- `measured`:**有界 LRU** `LinkedHashMap<index,height>`,容量 ≈ 视口行 + 2*overscan + 余量;
  远离视口的项淘汰 → 退化为估算。
- `totalHeight() ≈ measuredSum + (count - measuredCount) * estimate`。
- `prefixHeight(i) ≈ i*estimate + Σ_{cached h<i}(measured[h]-estimate)`(O(缓存))。
- `indexAtOffset(y) ≈ y/estimate`,落点后按实测修正锚点。
- `rangeForViewport` 同接口,供 LazyList 复用。

### 3.3 DSL / 控制器
```java
El.lazyColumn(count, HeightModel.estimated(48), overscan, keyFn, itemBuilder);
// 可选 contentType:HeightModel.estimated(48, i -> rows[i].type)
```
- `LazyList.column` 检测 estimated 模型 → 走 EstimatedHeightIndex;每行裹
  `El.scope("lazy-item-"+key, dep, ...)` 并订阅 SIZE_CHANGED 回写测量。
- spacer:已测区间用实测和,未测区间用 estimate;测量更新 → 重算 totalHeight/spacer。
- `scrollToIndex(i)` 对未测项用估算定位,落点后修正(commandedY 机制不变)。
- 锚点 `firstVisibleIndex()/firstVisibleItemScrollOffset()` 复用 4.1。

### 3.4 contentType 复用
- 估算按 contentType 分桶均值(同类行高相近,收敛更快)。
- 视图复用:同类行 `El.scope` 以 contentType 参与 memo-dep,跨索引复用同构子树
  (Compose contentType 复用池的纯 Java 类比;不引入 LVGL 对象池命令)。

## 4. 验证(先红后绿)
- `EstimatedHeightIndexTest`:估算总高/前缀/反查;测量写入后均值收敛;LRU 淘汰后
  退化估算;contentType 分桶均值。
- `LazyEstimatedHeightTest`:混排未知行高,dumpTree 活跃节点 ≈ 可见+2*overscan;
  测量后滚动条收敛;纯滚动 memo-skip;scrollToIndex 落点修正。
- `LazyEstimatedHeightExample`:SDL/termux-x11 实测收敛可视化 + 帧率/内存。
- 门禁:ctest 3/3 · Java 全量 · base-only OK · examples ALL OK。

## 5. 开放问题(请确认)
1. **测量机制**:用 SIZE_CHANGED 事件回写(零新增 JNI,推荐)——同意?
2. **范围**:本批做单列估算 + contentType 均值/复用;多列 lazyGrid 仍留 4.6。同意?
3. **滚动条**:接受 Compose 式近似收敛(未全测前 thumb 近似)——同意?
4. **LRU 容量**:视口行 + 2*overscan + 固定余量(如 +16),是否够用/需可配?

确认后按 §3–§4 实现,单批单 commit,lesson 133。