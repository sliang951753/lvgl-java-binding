# Plan v2 Roadmap — 缺陷加固 + 调试/路由/虚拟化/焦点组

按依赖关系与投入产出比排成 4 阶段 7 批次。严格遵守仓库红线:
**纯 `java.base`** · **JNI <10 方法(现 5,含 getText)** · **零 C→Java upcall** · **Public-API-Only LVGL** ·
**append-only Wire ID** · 单批单 commit · 先红后绿 · 先核实再修。

## 实施状态(已完成)

| 批次 | 内容 | commit | 门禁 |
|---|---|---|---|
| 0.1 | Host/ExitController 3 项生命周期修复 | `13f646c` | ReviewR5FixTest 3/3 |
| 0.2 | C 缓冲池 64KiB 单块上限 + best-fit | `a4802e0` | ctest test_pool_policy |
| 1.1 | Host.dumpTree() + scopeSkipCount | `3f1d5b8` | DumpTreeTest 4/4 |
| 1.2 | Navigator 路由栈 + CompositionLocal + keepAlive | `f3f616a` | NavigatorTest 4/4 + Example |
| 2.1 | LazyColumn 定高虚拟化(纯 Java) | `1138555` | LazyListTest 4/4 + Example |
| 2.2 | 多列/不定高扩展 | — | 评估结论:按需延后二期 |
| 3.1 | append-only Wire 153-155 + C lv_group 生命周期 | `9e6c57d` | ctest focus_group |
| 3.2 | FocusGroupScope + 弹窗焦点隔离 | Phase 3 收尾 | FocusGroupTest 4/4 + KeypadFocusExample |

最终门禁:Java 全量 **321/321** · base-only OK · ctest **3/3** · examples ALL OK。
lessons 115–119。红线全程未破(纯 java.base、4 方法 JNI、零 upcall、Public-API-Only、
Wire 仅 append 153/154/155)。

## 核实结论(实施前对照代码)

| 计划声明 | 核实结果 |
|---|---|
| Host 根类型切换误清 rootComposition (Host.java:308-311) | ✅ 属实。`render()` 在 `!slotMatches(root,newRoot)` 分支调 `rootComposition.clear()`。rootComposition 归属顶层 renderFn(`Remember.enter` at 291),子树 scope 各有独立 composition;`commitEffects()` 已按 `touchedSlots` 裁剪未引用槽位(Composition.java:105),故 clear 多余且会丢失 renderFn 级 Remember 状态。 |
| updatePositional 类型替换后顺序错位 (Host.java:526-530) | ✅ 属实。`mount(k,e.node)` 把新节点追加到 LVGL 子列表末尾,`e.children.set(i,fresh)` 只改 Java 树,缺 `topNode(fresh).reorder(i)`。keyed 路径已有 reorder(504),positional 缺。 |
| dispose 未清退场节点 (Host.java:240-251 / ExitController) | ✅ 属实。`dispose()` 仅 `hardUnmount(root)`(经 `cancelSubtree` 清 root 后代退场节点);**孤儿退场节点**(如根类型切换时旧根自身退场、parent=null)不在 root 后代链上,泄漏监听器。ExitController 有 `cancelSubtree`/`sweep` 但无 `cancelAll`。 |
| C 池 first-fit + 无单块上限 (lvjb_bridge.c:75-107) | ✅ 属实。`pool_acquire` 取首个 `cap>=len`(first-fit);`pool_release` 仅按 `POOL_CAP=32` 计数回池,无单块字节上限,超大资源批次永久滞留。 |
| PropId 封顶 CHART_AREA_FILL=152 | ✅ PropId.java:249。SCROLL_TO=147(230)、SCROLL_ON_FOCUS=148(232)。Phase 3 追加 153/154/155。 |
| EventMask.SCROLL=1<<16 / SIZE_CHANGED=1<<14 / FOCUSED=1<<6 / DEFOCUSED=1<<7 / KEY=1<<5 | ✅ EventMask.java:18-45。TYPE_SCROLL 携带 scroll_x/y、TYPE_SIZE 携带视口宽高,Phase 2 可纯 Java 闭环。 |

## 总览

| 阶段 | 内容 | 层 | Wire | 工期 |
|---|---|---|---|---|
| Phase 0 | 4 个 Review r5 缺陷与内存修复 | Java + C | 无 | 0.5–1 天 |
| Phase 1 | Host.dumpTree() 调试检视 + Navigator 路由栈 | 纯 Java | 无 | 1–2 天 |
| Phase 2 | LazyColumn 虚拟化滚动列表 | 纯 Java | 无(复用已有事件) | 2–3 天 |
| Phase 3 | 声明式焦点组 lv_group(衔接 plan-group-theme.md A3b) | C + Wire + Java | append-only (153+) | 2–3 天 |

---

## Phase 0 — Review r5 缺陷修复与嵌入式内存加固

### Batch 0.1 — Java 侧 Host / ExitController 3 项修复
1. **根类型切换保留 rootComposition**:移除 `render()` 中 `!slotMatches` 分支的
   `rootComposition.clear()`;失效槽位由 `pendingCommits` → `commitEffects()` 按
   `touchedSlots` 自动裁剪。
2. **updatePositional 类型替换补 reorder**:`e.children.set(i,fresh)` 后
   `Node nt = topNode(fresh); if (nt != null) nt.reorder(i);`。
3. **dispose 清退场队列**:ExitController 新增 `cancelAll()`(drain exiting,逐个
   `hardUnmount`),`Host.dispose()` 显式调用,杜绝孤儿退场节点泄漏监听器。

**门禁**:新增 `ReviewR5FixTest`(根类型切换保留 renderFn 级 Remember/Effect;
非末尾位置类型替换后 LVGL 子序与 Java 树一致;dispose 清空退场队列含孤儿根)。

### Batch 0.2 — C 侧缓冲池单块上限与分配策略
- `pool_release` 增 `#define POOL_MAX_BUF (64*1024)`:超阈值超大块直接 `free` 归还 OS。
- `pool_acquire` first-fit → best-fit(或限 `cap <= len*4`),避免小帧长期占用大块。

**门禁**:ctest 校验超大包不进池、正常复用统计不受影响。

---

## Phase 1 — 调试检视器 + 轻量路由栈(纯 Java)

### Batch 1.1 — Host.dumpTree() 与重组统计
- `scopeSkipCount`:`update()` 的 El.memo 命中跳过分支(417-421)递增。
- `dumpTree()`:文本树(节点类型/key/nodeId/scope|memo/槽位数/活跃 Effect 数)+
  全局 renderCount / scopeRenderCount / scopeSkipCount。

### Batch 1.2 — 声明式路由栈 Navigator
- `io.lvjb.ui.Navigator`:`State<List<RouteEntry>>`,push/pop/replace/popToRoot/canPop。
- 内置 `CompositionLocal<Navigator>` 透传,`Navigator.current()` 跳转。
- 每页裹以唯一 routeId 为 key 的 `El.scope`;默认仅挂载栈顶(省内存),pop 触发
  Composition LIFO 清理 + 可选 Transition 退场;可选 keepAlive(非栈顶 HIDDEN 保留状态)。

**门禁**:`NavigatorTest`(入栈/出栈/替换、DisposableEffect 清理时机、CompositionLocal
透传);SmartHomeApp 或 Win11SettingsApp 择一接入实测。

---

## Phase 2 — 虚拟化滚动列表 LazyColumn(纯 Java)

复用 `EventMask.SCROLL`(1<<16,TYPE_SCROLL scroll_x/y,C 侧合并)、
`SIZE_CHANGED`(1<<14,TYPE_SIZE 视口宽高)、`PropId.SCROLL_TO`(147),无需改 C/Wire。

### Batch 2.1 — 定高虚拟化 MVP
- DSL:`io.lvjb.ui.LazyList` + `El.lazyColumn(count, itemHeightPx, overscan, keyFn, itemBuilder)`。
- 外层滚动容器订阅 SCROLL/SIZE_CHANGED,内部 `El.scope` + Remember 存 viewportH 与
  `State<WindowRange>`(firstIndex/lastIndex);仅跨行边界写 State,像素微滚不 reconcile。
- 结构:topSpacer(firstIndex*h) + 窗口可见项(keyFn + El.memo) + bottomSpacer((count-1-lastIndex)*h),
  保持原生滚动条比例与惯性。
- `LazyListController.scrollToIndex(i)` → `PropId.SCROLL_TO`(147)。

### Batch 2.2 — 多列网格 / 不定高扩展(按需)
MVP 稳定后基于估算行高 + SIZE_CHANGED 实测前缀和表做二期,避免一期过度复杂。

**门禁**:`LazyListTest`(10,000 条,dumpTree 断言活跃节点 = visible + 2*overscan;
TYPE_SCROLL 仅边界行 mount/unmount,中间行 memo 跳过);`LazyListExample` 实测帧率/内存。

---

## Phase 3 — 声明式焦点组 lv_group(A3b)

工业 HMI 依赖实体按键/旋转编码器/外接键盘。衔接 docs/plan-group-theme.md A3b,
状态驱动,不引入命令式焦点 RPC。

### Batch 3.1 — append-only Wire + C lv_group 生命周期
CHART_AREA_FILL=152 后顺序追加(复用 OP_UPDATE):
- `FOCUS_GROUP=153`(I32):>0 加入对应 ID 的 lv_group(C 按 ID 懒创建);0 移出。
  末成员移除或 `lvjb_display_forget` 时自动回收 group,防悬空/泄漏。
- `FOCUS_DEFAULT=154`(I32):1 将所属 group 设为活跃输入组(绑 keypad/encoder indev);0 取消。
- `FOCUS_REQUEST=155`(单发触发):值递增触发 `lv_group_focus_obj(obj)`,弹窗/换页初始焦点,
  不污染持久状态。

焦点回传复用 `EventMask.FOCUSED`(1<<6)/`DEFOCUSED`(1<<7)/`KEY`(1<<5) + `SCROLL_ON_FOCUS`(148)。

### Batch 3.2 — Java FocusGroupScope + 弹窗焦点隔离
- `FocusGroupScope.provide(groupId, content)`(CompositionLocal)+ `El.focusable()` /
  `El.autoFocus(trigger)`。
- 弹窗挂载用独立 groupId + FOCUS_DEFAULT=1;unmount 后底层页面恢复焦点接管,杜绝按键穿透。

**门禁**:ctest(lv_group 懒创建/自动回收、节点删除防 UAF、FOCUSED/DEFOCUSED 记录);
`FocusGroupTest`(契约编码 + 作用域切换);`KeypadFocusExample`(纯键盘/旋钮操作表单与模态)。

---

## Phase 4 — 不定高虚拟表格 + 工业趋势图(进行中)

设计稿:`docs/design-variable-height-and-trends.md`(参考 Compose / SwiftUI)。

| 批次 | 内容 | 状态 | 门禁 |
|---|---|---|---|
| 4.1 | 不定高精确路线:HeightModel + HeightIndex(分块前缀和)+ Compose 式锚点 | ✅ 完成 | HeightIndexTest 5/5 + LazyVariableHeightTest 4/4 + LazyVariableHeightExample;Java 330/330 |
| 4.2 | 不定高估算路线(未知行高,实测收敛)+ contentType 复用 | ✅ 完成 | EstimatedHeightIndexTest 6/6 + LazyEstimatedHeightTest 4/4 + LazyEstimatedHeightExample;lesson 133 |
| 4.3 | 趋势 C 侧:cursor 懒创建/回收 + update-mode + props 156–158 | 延后(现有 151 已够光标取值) | — |
| 4.4 | TrendDataSource + min/max 降采样 + ViewportState | ✅ 完成 | DecimatorTest 7/7(minMax+lttb,sourceIndex 回溯) |
| 4.5 | TrendApp demo(实时 + 历史)+ selftest + SDL 视觉 | ✅ 完成 | selftest 4 分辨率 + SDL 视觉(光标/查询/平移缩放);Java 337/337 |
| 4.6 | (可选)历史原始采样表接 LazyColumn;多列 lazyGrid | 待做 | — |

4.1 要点:数据驱动行高用分块前缀和(O(n/256) 内存)保持 scrollY↔index 与滚动条精确;
定高走 O(1) 快路径性能不变;LazyList 定高/不定高统一走 HeightModel/HeightIndex;
控制器加 firstVisibleIndex/firstVisibleItemScrollOffset/windowRange。lesson 125。
