# 核心页面与组件交互升级规范（Phase 1）

本文档定义 `jiawuji-miniapp` 在不改动后端表结构前提下，五大核心页面与通用组件的交互重构细节。

---

## 1. 首页重构（`src/pages/home/index.vue`）

### 1.1 顶部栏与全局搜索胶囊
- 保留右上角消息铃铛与胶囊按钮避让逻辑（`uni.getMenuButtonBoundingClientRect()`）。
- 在问候语与家庭切换胶囊下方，新增**全局搜索入口胶囊**（高度 `80rpx`，圆角 `$radius-pill`，白底细描边）：
  - 占位文案：`搜物品或位置，如「保鲜膜」「吊柜」`
  - 交互：输入回车或点击搜索建议时，写入 `uni.setStorageSync('items_pending_filter', { keyword })` 并 `uni.switchTab({ url: '/pages/items/index' })`；同时在首页下拉浮层内匹配本地已加载的 `FlatLocation` 列表，若命中位置（如“厨房 › 吊柜”）支持一键直达 `pkg-location/detail/index?id=...`。

### 1.2 Bento 便当盒看板与预警卡
- **家庭资产概览条**：紧凑化展示「物品种类 · 分类 · 收纳位置」，点击「物品种类」切至物品 Tab，点击「收纳位置」切至位置 Tab。
- **双列 Bento 预警卡（库存预警 + 临期提醒）**：
  - 当数量 `> 0` 时：卡片使用轻微暖底提示（库存偏低/缺货用 `$amber-l` 渐变白底，临期用 `$terra-l` 渐变白底），下方直接列出最紧急的 1~2 项物品名与状态小标（如 `牛奶 · 剩2天`）。
  - 当两项预警均为 `0` 时：合并或展示温和治愈态文案（`家里库存充足，近期无过期物品`），降低焦虑感。
- **TabBar 待购角标联动**：
  - 在 `src/stores/restock.ts` 的 `refreshPendingCount()` 中同步调用：
    - 当 `pendingCount > 0` 时，在 TabBar 页面调用 `uni.setTabBarBadge({ index: 2, text: pendingCount > 99 ? '99+' : String(pendingCount) })`（包裹 `try/catch` 防止非 Tab 页调用报错）。
    - 当 `pendingCount === 0` 时调用 `uni.removeTabBarBadge({ index: 2 })`。

---

## 2. 物品列表与卡片重构（`src/pages/items/index.vue` & `src/components/ItemCard.vue`）

### 2.1 `ItemCard.vue` 视觉与快捷 `-1` 操作
- **左侧**：使用新版双色 SVG `CategoryIcon`。
- **中部信息层**：
  1. 标题行：物品名称 + 状态胶囊（偏低/缺货/已归档；库存充足时隐藏“充足”绿标，减少视觉噪音！仅在 `LOW` / `OUT` 时高亮展示 `StatusPill`）。
  2. 数量与保质期行：等宽字体展示当前数量 + 单位、品牌规格、临期胶囊（`剩 X 天` / `已过期`）。
  3. **迷你库存水位条**：当 `minQuantity > 0` 或 `targetQuantity > 0` 时，展示一条 `8rpx` 高的圆角进度轨道（基准分母取 `Math.max(targetQuantity, minQuantity * 2, quantity, 1)`；`NORMAL` 为 `$green`，`LOW` 为 `$amber`，`OUT` 为 `$red`）。
  4. 位置面包屑条：暖沙底 `$surface-subtle`，末级节点深森绿加粗。
- **右侧快捷使用按钮（Quick `-1`）**：
  - 当物品为 `ACTIVE` 且 `quantity > 0` 时，在卡片右侧提供轻巧的圆形/胶囊按钮 `-${defaultUsageAmount || 1}`（或 `-1` 图标按钮，`@tap.stop="emit('quick-use', item)"`）。
  - 点击后在列表页直接调用 `useItem(item.id, { amount: 1 }, idempotencyKey())`，触发 `hapticLight()`，局部乐观更新列表数量，并弹出页面底部 `UndoBar` 支持 6 秒内一键撤销！

### 2.2 筛选栏减负
- 将原来的“状态行 + 4 个零散下拉芯片”合并为单行紧凑工具栏：
  - 左侧：状态快捷切换（`全部` / `库存不足` / `缺货` / `即将过期`）。
  - 右侧：一个「筛选/排序」按钮（当激活了分类、位置或归档条件时高亮并显示已选数角标），点击弹出 `BottomSheet` 集中选择分类网格、位置与排序方式，释放首屏至少 `100rpx` 的列表可视高度。

---

## 3. 位置空间 Bento 页（`src/pages/locations/index.vue`）

- **视图分层**：
  - 当筛选为「全部（默认树形空间视图）」时：请求全部位置树（`loadFlatLocations()` 或顶层列表 + 子节点），顶层节点（`parentId === null`，通常为房间）采用 **2 列 Bento 空间卡片网格**（`display: grid; grid-template-columns: repeat(2, 1fr); gap: 20rpx;`）。
  - 每张房间 Bento 卡包含：左上 `LocationIcon`、右上物品数角标、房间名、底部最多 3 个子容器预览小胶囊（如 `冰箱` `吊柜` `抽屉`，超出显示 `+N`）。
  - 支持切换「树形展开列表模式」：父位置右侧带展开箭头，点击在行内柔和展开下级柜子与收纳箱，点击名称进入 `pkg-location/detail/index`。
  - 当用户点击顶部类型芯片（如仅看 `柜子` 或 `收纳箱`）时，自动切换为紧凑单列卡片列表，方便跨房间找箱子。

---

## 4. 极简渐进式物品录入（`src/pkg-item/edit/index.vue`）

解决“首次录入字段过多”的核心痛点，将 4 张平铺长卡重构为 **1 张核心首屏卡 + 3 个按需折叠面板**：

1. **核心首屏卡（默认展开，一屏可见）**：
   - **物品名称**：大字号清晰输入。
   - **分类选择**：改为横向可滑动或 2 行 6 列**可视化图标网格**，一键点选（告别系统滚轮 `picker`）。
   - **数量与单位**：`QuantityStepper` + **常用单位快捷胶囊行**（`个` `包` `瓶` `盒` `袋` `卷` 直接点选，右侧附 `更多▾` 唤起完整单位选择器）。
   - **存放位置**：`LocationPickerInline`（支持快捷选择最近使用过的 3 个位置胶囊）。
2. **折叠面板 A：库存预警与自动补货**（标题右侧显示摘要，如 `低于 1 个自动补货`，点击展开最低库存、目标库存、默认使用量及开关）。
3. **折叠面板 B：保质期管理**（展开后在「到期日期 / 保质期天数」旁新增 **快捷保质期胶囊**：`7天` `15天` `30天` `90天` `半年` `1年`，点击自动按生产日期或今日推算到期日并自动打开 `enableExpiryAlert`）。
4. **折叠面板 C：品牌、购买价格与备注**（选填补充信息；在 `edit` 编辑模式下，若某折叠面板内已有非默认历史数据，初始化时自动展开该面板）。
5. **吸底提交栏**：固定底部（含 `safe-area-inset-bottom`），创建模式下额外提供次级按钮「保存并继续添加下一件」（保存后保留当前选中的位置与分类，清空名称，方便搬家/盘点连续录入！）。

---

## 5. 沉浸式超市采购清单（`src/pages/restock/index.vue` & `src/components/RestockCard.vue`）

- **按分类自动分组**（`PENDING` 待购买态）：
  - 关联了已有 `itemId` 的待购项按物品所属分类聚合展示分类小标题（带 `CategoryIcon`），未关联物品的手动临时项归入「临时添置」组，逛超市同一货架一次拿齐。
- **清单勾选体验**：
  - 增大左侧圆形勾选热区，勾选时物品名呈现柔和删除线与透明度过渡（`text-decoration: line-through; color: $ink3;`）。
  - 顶部工具行增加「全选 / 取消全选」快捷文字按钮。
- **吸底结算栏**：
  - 展示 `已选 X / Y 项`（若有填写预估/历史单价则同步显示参考小计），主按钮文案 `买好了，去入库 (X)`。
