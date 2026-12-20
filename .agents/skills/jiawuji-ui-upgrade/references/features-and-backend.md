# V2 新功能与前后端契约规范（Phase 2 & Phase 3）

> 范围说明：本文档定义 Phase 2（激活、留存与家庭协同）与 Phase 3（差异化收纳场景扩展）的数据库迁移脚本、后端 API 契约与前端交互规范。

---

## 一、 数据库演进（Flyway `V2__ui_v2_features.sql`）

后台仓库路径：`/Users/xuefei/project/家物记后台/jiawuji-backend/src/main/resources/db/migration/V2__ui_v2_features.sql`

遵循 `V1__init.sql` 既有约定（`family_id` 租户键、严禁改 `V1`、新增列提供安全默认值以保证零停机兼容）：

```sql
-- ============================================================
-- 家物记 · Flyway V2 功能扩展（开封保质期 PAO / 耗材周期换新）
-- ============================================================

ALTER TABLE item
  ADD COLUMN opened_shelf_days    INT        NULL     COMMENT '开封后有效天数（PAO）' AFTER opened_date,
  ADD COLUMN enable_replace_alert TINYINT(1) NOT NULL DEFAULT 0 COMMENT '是否开启耗材定期更换提醒' AFTER opened_shelf_days,
  ADD COLUMN replace_cycle_days   INT        NULL     COMMENT '建议更换周期天数（如牙刷头 90 天）' AFTER enable_replace_alert,
  ADD COLUMN last_replaced_date   DATE       NULL     COMMENT '上次换新日期' AFTER replace_cycle_days;
```

---

## 二、 Phase 2：激活、留存与家庭协同

### 2.1 建家空间模板（Home Space Templates）

**目标**：消除新家庭创建后面对空白位置页的畏难感，10 秒初始化符合居住户型的房间与子容器。

- **内置 4 套空间树模板**：
  1. `minimal_rental`（租房极简 · 约 8 个节点）：卧室（衣柜、床头抽屉）、厨房角落（冰箱、调料架）、卫浴（洗漱台、囤货篮）。
  2. `solo_studio`（独居公寓 · 约 12 个节点）：玄关（鞋柜上层）、客厅（茶几抽屉、医药箱）、厨房（冰箱冷藏、冰箱冷冻、吊柜、水槽下）、卫生间（镜柜、洗衣机旁）。
  3. `couple_nest`（二人世界 · 约 16 个节点）：玄关、客厅（电视柜、家庭药箱、零食柜）、主卧（衣柜、换季床底箱）、厨房（冰箱冷藏、冰箱冷冻、干货抽屉、清洁水槽柜）、卫生间（护肤镜柜、日化囤货柜）。
  4. `family_kids`（有娃家庭 · 约 20 个节点）：在二人世界基础上增加「儿童房（玩具收纳箱、绘本书架、衣物抽屉）」与「母婴专区（奶粉辅食柜、外出妈咪包备品）」。
- **后端接口契约（`LocationController`）**：
  - `POST /api/v1/locations/templates/apply`
  - 请求体：`{ "templateKey": "couple_nest", "skipExisting": true }`
  - 事务逻辑：在单个 `@Transactional` 内按父子层级顺序插入 `location` 并生成物化路径 `path`（如 `/12/15/`）与 `depth`；当 `skipExisting = true` 时，同名同父级位置自动复用不重复创建；写入一条 `APPLY_LOCATION_TEMPLATE` 审计日志；返回创建的节点数量 `{ createdCount: number }`。
- **前端交互**：
  - 在 `pages/family-setup/index.vue` 创建新家庭成功后，弹出轻量引导页「选一个最接近你家的户型，一键建好房间（也可跳过）」；
  - 在 `pages/locations/index.vue` 空状态 `EmptyState` 下方提供「从户型模板快速生成」入口。

### 2.2 开封保质期（PAO · Period After Opening）

**目标**：解决牛奶、酱料、护肤品、眼药水等“未开封保质期很长，一旦开封必须在 N 天内用完”的真实痛点。

- **有效到期日计算规则（前后端统一）**：
  - 若存在 `openedDate` 且 `openedShelfDays > 0`，计算 `paoExpiryDate = openedDate + openedShelfDays`；
  - **最终生效到期日 `effectiveExpiryDate`**：
    - 若同时存在 `expiryDate` 与 `paoExpiryDate`，取两者中**更早的日期** `min(expiryDate, paoExpiryDate)`；
    - 否则取其中非空的一项。
- **后端改动**：
  - `ItemController` / `ItemApplicationService`：`ItemRequest`、`ItemDetail`、`ItemSummary` 扩展 `openedDate` 与 `openedShelfDays`（`ItemSummary` 返回计算后的 `effectiveExpiryDate` 及 `isOpened` 布尔标识）。
  - 新增快捷接口 `POST /api/v1/items/{id}/open`：
    - 请求体：`{ "openedDate": "2026-12-20", "openedShelfDays": 30 }`（`openedDate` 默认当天）。
    - 自动开启 `enable_expiry_alert = 1`（若传入了 `openedShelfDays`），记录 `UPDATE_ITEM` 审计日志。
  - `ExpiryNotificationScheduler`：扫描临期物品时按 `LEAST(IFNULL(expiry_date, '9999-12-31'), IFNULL(DATE_ADD(opened_date, INTERVAL opened_shelf_days DAY), '9999-12-31'))` 判断临期窗口。
- **前端改动**：
  - `pkg-item/detail/index.vue`：当物品未标记开封时，在保质期卡片提供一键胶囊「标记今日开封」（可顺手选 `3天 / 7天 / 15天 / 30天 / 90天 / 6个月` 开封有效期）；已开封物品在 `ItemCard.vue` 显示暖陶土标签 `已开封 · 剩 X 天`。

### 2.3 微信群分享「今日采购清单卡」

**目标**：去超市前一键把待购清单发到家庭微信群，兼具实用协作与家庭拉新。

- **纯前端实现（零后端改动）**：
  - 在 `src/pages/restock/index.vue` 启用 `onShareAppMessage`：
    - 动态生成标题，例如：`【${familyName}】待采购 ${pendingList.length} 项：${top3Names}等`
    - 路径指向 `/pages/restock/index`（已加入家庭成员点开直达补货页，未加入家人可引导加入）。
  - 新增 `src/components/sheets/RestockPosterSheet.vue`：
    - 使用小程序 Canvas 2D 接口绘制原木奶油日杂风清单卡片（标题、日期、按分类排版的勾选框清单、底部品牌角标），支持 `uni.canvasToTempFilePath` + `uni.previewImage` / `uni.saveImageToPhotosAlbum` 一键发微信群。

---

## 三、 Phase 3：差异化收纳场景扩展

### 3.1 收纳箱「透视二维码贴纸」（Storage Box Wxacode Stickers）

**目标**：为换季衣箱、床底杂物箱、药箱生成专属小程序码贴纸贴在箱外，微信扫一扫箱子，不用翻箱倒柜直接看清箱内全部物品。

- **后端接口契约（`LocationController`）**：
  - `GET /api/v1/locations/{id}/wxacode?theme=cream|botanical|retro|berry`
  - 校验当前用户属于该 `location.family_id`；
  - 复用后台统一的微信 `access_token` Redis 缓存，调用微信服务端接口 `POST https://api.weixin.qq.com/wxa/getwxacodeunlimit`：
    - `page`: `"pkg-location/detail/index"`
    - `scene`: `"loc=" + id`（最长 32 字符，完全满足微信限制）
    - `is_hyaline`: `true`（透明底融入主题标签卡片）
    - `line_color`: 根据 `theme` 匹配专属深色墨韵主色（`cream` 暖棕 `#6B4C35`、`botanical` 森绿 `#246346`、`retro` 复古深褐 `#5C3B28`、`berry` 浆果玫瑰 `#9A4353`）
    - `check_path`: 生产环境 `true`，`dev` profile 下若未配真实 `WX_APP_ID` 则按所选 `theme` 配色动态渲染 360×360 透明底圆形太阳码风格艺术二维码（圆点环绕 + 三枚同心圆定位眼 + 中心双色小屋徽章），便于本地高颜值预览与联调。
  - 响应：`Result<{ base64Png: string, locationName: string, fullPath: string, theme: string, placeholder: boolean }>`（在 Redis 按 `wx:wxacode:v2:loc:{id}:{theme}` 缓存 7 天避免重复请求微信接口）。
- **前端扫码直达与多主题精美标签卡片**：
  - `src/pkg-location/detail/index.vue` 的 `onLoad(query)` 增加 `query.scene` 解析：
    ```ts
    if (query?.scene) {
      const decoded = decodeURIComponent(String(query.scene))
      const match = decoded.match(/(?:^|&)loc=(\d+)/)
      if (match) locationId.value = Number(match[1])
    }
    ```
    若当前未登录，暂存重定向目标并在登录后自动跳回该收纳箱详情页。
  - 在 `pkg-location/detail/index.vue` 顶部操作区提供「生成箱贴」按钮，弹出 `LocationStickerSheet` 主题定制抽屉：内置 **4 款精美标签背景主题**（`原木日杂` 和纸胶带双线框、`森系草木` 清新叶片点缀、`复古票据` 左右打孔齿线与编号印章、`蜜桃甜茶` 星芒甜美风），切换主题时同步联动同色系定制二维码，支持 Canvas 2x 高清渲染（`1360×840`）一键保存到相册。

### 3.2 耗材定期更换提醒（Periodic Replacement Lifecycle）

**目标**：管理“数量长期是 1，但隔一段时间必须换新”的居家耗材（电动牙刷头 90 天、净水器滤芯 180 天、猫砂盆整换 15 天、毛巾/枕芯 90~180 天、宠物驱虫 30 天）。

- **后端改动**：
  - `item` 表使用 `V2` 新增的 `enable_replace_alert`、`replace_cycle_days`、`last_replaced_date`。
  - 下次应换日期：`nextReplaceDate = lastReplacedDate + replaceCycleDays`。
  - 新增快捷换新接口 `POST /api/v1/items/{id}/replace`：
    - 请求体：`{ "replacedDate": "2026-12-20", "deductStock": false }`
    - 更新 `last_replaced_date` 为指定日期（默认今天）；若 `deductStock = true` 且当前备用库存 `quantity >= 1`，在同一事务中复用库存扣减逻辑扣减 1 个备用库存（需带 `Idempotency-Key`）；记录审计日志。
  - 定时任务每日扫描 `enable_replace_alert = 1` 且距离 `nextReplaceDate` 剩余 `<= 3` 天或已超期的物品，写入 `notification` 表提醒。
- **前端改动**：
  - 在 `pkg-item/edit/index.vue` 新增折叠项「定期更换提醒」（附快捷周期胶囊：`15天` `30天` `90天(季)` `180天(半年)` `365天(年)`）；
  - 在 `pkg-item/detail/index.vue` 展示换新周期进度条与「今日已换新」快捷按钮。

### 3.3 家庭常备清单自检（Household Essential Checklists）

**目标**：提供权威实用的居家常备自检包，帮家庭查漏补缺并一键转入补货清单。

- **内置 4 套常备清单包（前端静态配置 `src/utils/essentialPacks.ts` 即可驱动）**：
  1. **家庭常备小药箱**（体温计、碘伏棉签、创可贴、退烧药、蒙脱石散、生理盐水、医用纱布、抗过敏药等）
  2. **居家应急防灾包**（手电筒、备用电池、哨子、压缩饼干、饮用水、急救毯、充电宝、灭火毯）
  3. **搬家开荒与日常清洁包**（厨房湿巾、除霉啫喱、管道疏通剂、垃圾袋、洗洁精、纳米海绵、粘毛器）
  4. **母婴/有宠常备包**（隔尿垫、棉柔巾、护臀膏、生理海盐水 / 宠物驱虫药、化毛膏、宠物湿巾）
- **比对与一键补齐交互**：
  - 在首页或家庭页新增入口「常备清单自检」（新建分包页 `src/pkg-family/checklists/index.vue`）；
  - 自动拉取当前家庭在用物品列表，按「标准名 + 同义关键词（如“创可贴/创口贴”）」模糊匹配家庭现有库存：
    - 已拥有且库存充足 → 标绿勾并显示所在位置；
    - 已拥有但缺货/临期 → 标琥珀提醒；
    - 尚未备齐 → 默认可勾选，底部一键调用现有 `createRestock`（或批量接口 `POST /api/v1/restock/batch`）把缺项加入待购清单。
