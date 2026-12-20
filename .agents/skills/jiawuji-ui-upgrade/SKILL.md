---
name: jiawuji-ui-upgrade
description: >-
  End-to-end UI 2.0 redesign and V2 feature implementation playbook for the
  Jiawuji ("物有所家") WeChat Mini Program (jiawuji-miniapp) and Spring Boot
  backend (jiawuji-backend). Use this skill whenever upgrading visual styles,
  design tokens, custom dual-tone SVG icons, page layouts (Home, Items,
  Locations, Restock, Family, Item Edit/Detail), or implementing V2 features
  (home space templates, PAO opened shelf-life, restock share cards, storage
  box wxacode stickers, periodic replacement reminders, and household essential
  checklists).
---

# 物有所家 (Jiawuji) · UI 2.0 升级与功能演进规范

本 Skill 定义「物有所家」家庭物品管理小程序（前端仓库 `/Users/xuefei/project/jiawuji-miniapp`）与服务端（后台仓库 `/Users/xuefei/project/家物记后台/jiawuji-backend`）在 `feat/ui-v2-upgrade` 分支上的视觉焕新、交互重构与分阶段功能落地标准。

## 核心设计原则与工程红线

1. **视觉统一（原木奶油日杂风）**：
   - 对齐品牌推广视觉，采用温暖治愈的居家日杂配色（暖燕麦底色 + 纯白圆角卡片 + 暖沙细描边 + 温润森绿主色 + 陶土琥珀提醒色）。
   - **严禁硬编码色值**：所有页面与组件样式必须引用 `src/uni.scss` 中的 SCSS 变量令牌，详细色板与排版令牌见 [design-system.md](./references/design-system.md)。
2. **微信小程序渲染兼容红线**：
   - 微信小程序（`mp-weixin`）不支持任意内联 `<svg>` DOM 标签。所有自定义双色 SVG 图标必须封装为 URL-encoded Data URI 并通过 `<image>` 渲染（见 [design-system.md](./references/design-system.md)）。
   - 自定义导航栏必须使用 `uni.getMenuButtonBoundingClientRect()` 避让右上角微信胶囊按钮，底部吸底栏必须适配 `env(safe-area-inset-bottom)`。
3. **前后端契约与幂等一致性**：
   - 后台采用 **Spring Boot 4.2 + JDK 25 + Spring JDBC (`JdbcTemplate`) + Flyway (MySQL 8) + Redis 7**。
   - **严禁修改 `V1__init.sql`**：所有表结构变更必须通过新增 `V2__ui_v2_features.sql`（或递增版本号）演进，所有业务表查询与更新必须携带 `family_id` 租户隔离条件。
   - 库存写操作必须携带 `Idempotency-Key` 请求头，并同步刷新前端 `useCatalogStore` dirty 标记与 `useRestockStore` 待购计数。

---

## 分阶段实施路线（Phased Playbook）

执行具体阶段任务前，必须先按需阅读对应的 `references/` 详细规范文件。

### Phase 1：纯前端视觉与五大核心页重构（零后端表改动）

阅读 [design-system.md](./references/design-system.md) 与 [ui-pages-spec.md](./references/ui-pages-spec.md)，按以下顺序推进：

1. **设计令牌与全局基础样式升级**：更新 `src/uni.scss`、`src/App.vue`、`src/pages.json`（导航栏底色、TabBar 配色、等宽数字 `.num-tabular`、轻触觉反馈封装 `hapticLight()`）。
2. **双色微插画图标组件**：新建 `src/utils/svgIcons.ts` 与 `src/components/LocationIcon.vue`，升级 `src/components/CategoryIcon.vue`，替换原有 `uni-icons` 凑数分类/位置图标。
3. **首页升级 (`src/pages/home/index.vue`)**：新增顶部全局胶囊搜索框（支持物品与位置快速检索）、Bento 便当盒预警卡（直接露出紧急物品或治愈空状态）、联动 TabBar「补货」待购角标。
4. **物品列表与卡片升级 (`src/pages/items/index.vue`, `src/components/ItemCard.vue`)**：新增迷你库存水位条、卡片右侧 `-1` 一键使用按钮（联动 `UndoBar` 秒级撤销）、收敛双排筛选栏为「状态胶囊 + 筛选抽屉」。
5. **位置空间 Bento 页 (`src/pages/locations/index.vue`)**：顶层房间采用 2 列空间大卡片（预览子容器标签与缺货提示点），支持行内展开子位置树。
6. **极简渐进式物品录入 (`src/pkg-item/edit/index.vue`)**：首屏仅展示「名称、平铺分类图标网格、数量+常用单位胶囊、位置」4 项核心字段；库存预警、保质期（附 `7天/30天/90天/半年/1年` 快捷胶囊）、购买信息收敛为可折叠卡片。
7. **沉浸式超市补货清单 (`src/pages/restock/index.vue`, `src/components/RestockCard.vue`)**：待购项按分类分组展示、勾选删除线动效、底部汇总进度与预估金额。

### Phase 2：激活、留存与家庭协同（前后端轻量联动）

阅读 [features-and-backend.md](./references/features-and-backend.md) 中 Phase 2 章节：

1. **建家空间模板**：在 `pages/family-setup/index.vue` 与位置页空状态提供 4 套居家空间模板（独居公寓 / 二人世界 / 有娃三居室 / 租房极简），调用后台批量建树接口一键初始化房间与收纳容器。
2. **开封保质期（PAO）提醒**：支持设置「开封后有效天数（`opened_shelf_days`）」与详情页一键「标记今日开封」，自动按 `min(到期日, 开封日 + 开封有效天数)` 计算临期倒计时与定时通知。
3. **微信群分享「今日采购清单卡」**：补货页支持小程序好友转发卡片与 Canvas 生成原木日杂风采购清单图片。

### Phase 3：差异化收纳场景扩展

阅读 [features-and-backend.md](./references/features-and-backend.md) 中 Phase 3 章节：

1. **收纳箱「透视二维码贴纸」**：后台调用微信 `getwxacodeunlimit`（透明底 `is_hyaline: true` + 主题定制 `line_color`；本地调试生成圆形太阳码风格艺术二维码）生成携带 `loc={id}` 场景值的小程序码；前端提供 4 款高颜值主题标签卡（原木日杂 / 森系草木 / 复古票据 / 蜜桃甜茶）供用户切换并高清保存到相册，微信扫箱外贴纸直达 `pkg-location/detail/index` 查看箱内物品。
2. **耗材定期更换提醒**：针对电动牙刷头、净水滤芯、猫砂等非数量递减型耗材，提供更换周期（`replace_cycle_days`）与「一键换新重置周期」。
3. **家庭常备清单自检**：内置「家庭小药箱 / 居家应急包 / 母婴常备 / 搬家开荒」清单模板，自动比对家庭现有物品并支持缺失项一键批量加补货。

---

## 验证清单（Verification Steps）

每次完成模块修改后，必须执行以下校验：

- **小程序端 (`/Users/xuefei/project/jiawuji-miniapp`)**：
  1. 类型检查：`npm run type-check`（或 `npx vue-tsc --noEmit`）确保零 TypeScript 错误。
  2. 微信小程序编译构建：`npm run build:mp-weixin`，确认 `dist/build/mp-weixin` 正常产出且无 SCSS 变量缺失或分包体积超限。
  3. 样式巡检：`grep -rn "#[0-9a-fA-F]\{3,6\}" src/pages src/pkg-* src/components` 检查是否散落未收纳进 `uni.scss` / `svgIcons.ts` 的硬编码色值。
- **服务端 (`/Users/xuefei/project/家物记后台/jiawuji-backend`)**：
  1. 编译与单测（需 JDK 25）：`./mvnw test` 或 `./mvnw -B -Dmaven.test.skip=true package`。
  2. Flyway 校验：启动本地 `dev` profile 验证 `flyway_schema_history` 迁移成功且 `/actuator/health` 返回 `UP`。
