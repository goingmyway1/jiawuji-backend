# 设计系统规范（Warm Editorial · 原木奶油日杂风）

本文档为 `src/uni.scss`、全局样式 `src/App.vue`、`src/pages.json` 及双色 SVG 图标系统的唯一视觉真源。

---

## 1. 设计令牌（Design Tokens · `src/uni.scss`）

为保证与现有全部组件向下兼容，保留全部原有变量名，将其色温从冷薄荷绿全面升级为温暖居家原木奶油色系，并补充 Bento 边框与陶土强调色令牌：

```scss
/* 设计令牌：来自 references/design-system.md，页面与组件只引用变量，不散落色值 */

/* 背景与容器表面 */
$bg: #faf7f2;              // 暖燕麦奶油底色（替代原冷薄荷 #f1faf5）
$surface-subtle: #f4efe6;  // 次级暖沙底色（用于输入框背景、空状态底块、面包屑底条）
$card: #ffffff;            // 纯白卡片表面

/* 文字墨色层级（带微暖棕灰调，柔和不刺眼） */
$ink: #27241f;             // 一级主文字（标题、物品名称、核心数值）
$ink2: #655e54;            // 二级辅助文字（副标题、品牌、分类说明）
$ink3: #9c9488;            // 三级弱化文字（占位符、时间戳、空提示）

/* 品牌主色：温润森绿 / 鼠尾草绿 */
$green: #2f7d57;           // 主按钮、激活态、进度条主色
$green-d: #226042;         // 深森绿（文字高亮、胶囊深色字）
$green-l: #e7f2ec;         // 浅森绿底块（激活标签背景、主分类图标底）

/* 预警与强调色：陶土橘 / 琥珀色（对齐推广视觉 --terra） */
$terra: #c8663e;           // 品牌暖陶土色（临期强调、重点角标）
$terra-l: #faece5;         // 浅陶土底块
$amber: #d9822b;           // 库存偏低、温和提醒
$amber-l: #fcf1e3;         // 浅琥珀底块

/* 危险与缺货色：柔和珊瑚红 */
$red: #d9534f;             // 缺货、已过期、删除警示
$red-l: #fbeae9;           // 浅珊瑚底块

/* 辅助语义色（收敛饱和度，融入日杂色盘） */
$blue: #4a78a8;            // 入库、容器标签（灰湖蓝，替代高饱和 #5b8ff9）
$blue-l: #ebf1f7;          // 浅灰湖蓝底块
$purple: #7d669e;          // 周期/次级提醒（灰芋紫，替代高饱和 #8b6cef）
$purple-l: #f1edf7;        // 浅灰芋紫底块

/* 边框、圆角与阴影 */
$line: #ede6da;            // 分割线与细描边（暖沙色）
$border-card: 1px solid rgba(39, 36, 31, 0.055);
$radius-card: 36rpx;       // 卡片圆角
$radius-md: 22rpx;         // 内嵌块/输入框圆角
$radius-pill: 999rpx;      // 胶囊圆角
$shadow-card: 0 6rpx 24rpx rgba(51, 43, 32, 0.045);
$shadow-float: 0 12rpx 32rpx rgba(47, 125, 87, 0.24);
```

### `src/pages.json` 全局窗口同步色值
`pages.json` 不支持引用 SCSS 变量，必须同步写入对应字面量：
- `globalStyle.navigationBarBackgroundColor`: `"#faf7f2"`
- `globalStyle.backgroundColor`: `"#faf7f2"`
- `tabBar.color`: `"#9c9488"`
- `tabBar.selectedColor`: `"#226042"`
- `tabBar.backgroundColor`: `"#ffffff"`

---

## 2. 排版与卡片质感规范

1. **数字等宽对齐（Tabular Figures）**：
   - 所有展示库存数量、统计金额、倒计时天数的样式类统一声明 `font-variant-numeric: tabular-nums;`，避免加减库存时版面抖动。
   - 在 `src/App.vue` 全局样式中提供 `.num-tabular { font-variant-numeric: tabular-nums; }`。
2. **Bento 卡片层次**：
   - `.card` 统一具备 `background: $card; border: $border-card; border-radius: $radius-card; box-shadow: $shadow-card;`。
   - 卡片内嵌小块（如物品卡上的位置面包屑条）使用 `background: $surface-subtle;` 替代旧版冷绿 `#f4fbf7`。
3. **轻触觉反馈（Haptics）**：
   - 在 `src/utils/ui.ts` 中封装安全震动辅助函数：
     ```ts
     export function hapticLight(): void {
       try {
         uni.vibrateShort?.({ type: 'light' } as any)
       } catch {
         // 忽略不支持震动的设备或 H5 环境
       }
     }
     ```
   - **仅在「物品卡片快捷 `-1` 使用」操作时调用 `hapticLight()`**，其他表单分类/单位选择、筛选胶囊切换等常规点选不触发震动。

---

## 3. 双色微插画 SVG 图标系统规范

### 3.1 微信小程序兼容性方案
微信小程序不支持在模板中直接写 `<svg><path .../></svg>`。统一在 `src/utils/svgIcons.ts` 中维护纯函数，生成经过 `encodeURIComponent` 编码的 `data:image/svg+xml;utf8,...` 字符串，在组件中通过 `<image class="svg-icon" :src="iconDataUri" mode="aspectFit" />` 渲染。

```ts
export function toSvgDataUri(svgBody: string, viewBox = '0 0 24 24'): string {
  const svg = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="${viewBox}" fill="none">${svgBody}</svg>`
  return `data:image/svg+xml;utf8,${encodeURIComponent(svg)}`
}
```

### 3.2 12 类物品分类图标清单（`CATEGORY_ICON_OPTIONS`）
每个分类图标采用 **2px 圆头描边（`stroke-linecap="round" stroke-linejoin="round"`）+ 20% 透明度柔和色块填充** 的双色日杂画风，并配备专属柔和底色：

| `iconKey` | 名称 | 图形语义（替代旧 `uni-icons`） | 主描边色 / 容器浅底色 |
| --- | --- | --- | --- |
| `food` | 食品 | 吐司面包 / 苹果餐盘轮廓 | `#C8663E` / `#FAECE5` |
| `kitchen` | 厨房 | 双耳汤锅带蒸汽线 | `#B86B35` / `#F9EFE6` |
| `cleaning` | 清洁 | 清洁喷雾瓶 + 闪烁星点 | `#3B7A9E` / `#EBF3F7` |
| `hygiene` | 个护 | 按压洗手液 / 护肤乳液瓶 | `#4A8B71` / `#E7F3EE` |
| `daily` | 日用 | 抽纸盒（顶部抽出纸巾造型） | `#2F7D57` / `#E7F2EC` |
| `medicine` | 药品 | 圆角医药箱 + 十字标 | `#D15B56` / `#FBEAE9` |
| `pet` | 宠物 | 猫狗肉垫爪印 | `#C47D38` / `#FCF1E3` |
| `baby` | 母婴 | 刻度奶瓶造型 | `#D47A89` / `#FCEEF1` |
| `tools` | 工具 | 扳手/螺丝刀圆润造型 | `#636E7A` / `#EEF0F2` |
| `electronics` | 电器 | 插头 / 家电小屏幕造型 | `#4A78A8` / `#EBF1F7` |
| `clothing` | 衣物 | 圆润衣架造型 | `#7D669E` / `#F1EDF7` |
| `other` | 其他 | 四宫格圆角收纳盒 | `#7A7267` / `#F2ECE4` |

### 3.3 7 类存放位置图标清单（`LocationIcon.vue`）
新建 `src/components/LocationIcon.vue`（支持 `type: LocationType` 与 `size: 'sm' | 'md' | 'lg'`）：

| `LocationType` | 名称 | 图形语义 |
| --- | --- | --- |
| `ROOM` | 房间 | 带烟囱与暖窗的小屋顶轮廓 |
| `AREA` | 区域 | 空间分区地毯 / 坐标隔断线 |
| `CABINET` | 柜子 | 双开门储物柜带小把手 |
| `DRAWER` | 抽屉 | 上下双层抽屉带拉手孔 |
| `BOX` | 收纳箱 | 带盖手提收纳箱（侧面扣手） |
| `FRIDGE` | 冰箱 | 上下双门冰箱带竖向门把手 |
| `OTHER` | 其他 | 置物层板架 |
