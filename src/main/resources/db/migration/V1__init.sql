-- ============================================================
-- 家物记 · Flyway V1 初始化（MySQL 8.0）
-- 约定：所有业务表以 family_id 作为租户键；金额 DECIMAL(12,2)；数量 DECIMAL(14,3)
-- 库与字符集由 docker-compose / DBA 预建，脚本内不执行 CREATE DATABASE
-- ============================================================

-- ---------- 用户 ----------
CREATE TABLE app_user (
  id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  openid        VARCHAR(64)  NOT NULL COMMENT '微信 openid',
  unionid       VARCHAR(64)  NULL     COMMENT '微信 unionid，可为空',
  nickname      VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '微信昵称快照',
  avatar_url    VARCHAR(512) NOT NULL DEFAULT '' COMMENT '微信头像，只读，不支持上传',
  status        VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/DISABLED',
  created_at    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_openid (openid)
) ENGINE=InnoDB COMMENT='用户';

-- ---------- 家庭 ----------
CREATE TABLE family (
  id                    BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  name                  VARCHAR(32)  NOT NULL,
  icon_key              VARCHAR(32)  NOT NULL DEFAULT 'house' COMMENT '系统预设图标 key',
  owner_id              BIGINT UNSIGNED NOT NULL COMMENT '创建者 user_id',
  invite_code           CHAR(6)      NOT NULL COMMENT '6 位随机邀请码',
  invite_code_expire_at DATETIME(3)  NOT NULL,
  member_limit          INT          NOT NULL DEFAULT 20,
  status                VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/DISSOLVED',
  version               INT          NOT NULL DEFAULT 0,
  created_at            DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at            DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_invite_code (invite_code),
  KEY idx_owner (owner_id)
) ENGINE=InnoDB COMMENT='家庭';

CREATE TABLE family_member (
  id              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  family_id       BIGINT UNSIGNED NOT NULL,
  user_id         BIGINT UNSIGNED NOT NULL,
  nickname_snapshot VARCHAR(64) NOT NULL DEFAULT '' COMMENT '加入时快照，退出后展示',
  avatar_snapshot   VARCHAR(512) NOT NULL DEFAULT '',
  role            VARCHAR(16) NOT NULL DEFAULT 'MEMBER' COMMENT 'OWNER/ADMIN/MEMBER',
  status          VARCHAR(16) NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/LEFT/REMOVED',
  joined_at       DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  left_at         DATETIME(3) NULL,
  created_at      DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at      DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_family_user (family_id, user_id) COMMENT '一个用户在一个家庭只有一行，重新加入复用',
  KEY idx_user (user_id, status)
) ENGINE=InnoDB COMMENT='家庭成员';

-- ---------- 分类 ----------
CREATE TABLE category (
  id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  family_id   BIGINT UNSIGNED NOT NULL,
  name        VARCHAR(32) NOT NULL,
  icon_key    VARCHAR(32) NOT NULL COMMENT '系统图标 key，物品图标继承此值',
  sort_order  INT NOT NULL DEFAULT 0,
  is_default  TINYINT(1) NOT NULL DEFAULT 0 COMMENT '是否预设分类',
  is_protected TINYINT(1) NOT NULL DEFAULT 0 COMMENT '「其他」为保护分类，不可删改',
  created_at  DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at  DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_family_name (family_id, name),
  KEY idx_family_sort (family_id, sort_order)
) ENGINE=InnoDB COMMENT='物品分类';

-- ---------- 位置（物化路径树） ----------
CREATE TABLE location (
  id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  family_id   BIGINT UNSIGNED NOT NULL,
  parent_id   BIGINT UNSIGNED NULL COMMENT '顶层为 NULL',
  name        VARCHAR(32) NOT NULL,
  type        VARCHAR(16) NOT NULL COMMENT 'ROOM/AREA/CABINET/DRAWER/BOX/FRIDGE/OTHER',
  path        VARCHAR(255) NOT NULL COMMENT '物化路径 /1/5/9/，用于子树查询',
  depth       TINYINT UNSIGNED NOT NULL DEFAULT 1 COMMENT '1..5，最多 5 层',
  description VARCHAR(255) NOT NULL DEFAULT '',
  sort_order  INT NOT NULL DEFAULT 0,
  created_at  DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at  DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  KEY idx_family_parent (family_id, parent_id),
  KEY idx_family_type (family_id, type),
  KEY idx_family_path (family_id, path),
  CONSTRAINT ck_location_depth CHECK (depth BETWEEN 1 AND 5)
) ENGINE=InnoDB COMMENT='存放位置，path 物化路径防环下钻';

-- ---------- 物品 ----------
CREATE TABLE item (
  id                  BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  family_id           BIGINT UNSIGNED NOT NULL,
  category_id         BIGINT UNSIGNED NOT NULL,
  name                VARCHAR(64) NOT NULL,
  brand               VARCHAR(64) NOT NULL DEFAULT '',
  specification       VARCHAR(64) NOT NULL DEFAULT '',
  note                VARCHAR(255) NOT NULL DEFAULT '',
  unit                VARCHAR(16) NOT NULL COMMENT '库存单位，流水存在后不可修改',
  min_quantity        DECIMAL(14,3) NULL COMMENT '最低库存，NULL 视为 0',
  target_quantity     DECIMAL(14,3) NULL COMMENT '目标库存，用于计算补货建议量',
  default_usage_amount DECIMAL(14,3) NOT NULL DEFAULT 1.000 COMMENT '默认使用量，单位同 unit',
  enable_stock_alert  TINYINT(1) NOT NULL DEFAULT 1,
  enable_auto_restock TINYINT(1) NOT NULL DEFAULT 0 COMMENT '自动补货开关，与库存提醒独立',
  enable_expiry_alert TINYINT(1) NOT NULL DEFAULT 0,
  purchase_date       DATE NULL,
  purchase_price      DECIMAL(12,2) NULL COMMENT '当前批次采购总价',
  production_date     DATE NULL,
  shelf_life_days     INT NULL,
  expiry_date         DATE NULL,
  opened_date         DATE NULL,
  status              VARCHAR(16) NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/ARCHIVED/DELETED',
  created_by          BIGINT UNSIGNED NOT NULL,
  version             INT NOT NULL DEFAULT 0,
  created_at          DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at          DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  KEY idx_family_status_name (family_id, status, name),
  KEY idx_family_category (family_id, category_id, status),
  KEY idx_family_expiry (family_id, expiry_date, status) COMMENT '过期扫描'
) ENGINE=InnoDB COMMENT='物品';

-- ---------- 库存 ----------
CREATE TABLE stock (
  id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  family_id   BIGINT UNSIGNED NOT NULL,
  item_id     BIGINT UNSIGNED NOT NULL COMMENT 'V1.0 一物品一条库存',
  location_id BIGINT UNSIGNED NULL COMMENT 'NULL 表示未指定位置',
  quantity    DECIMAL(14,3) NOT NULL DEFAULT 0.000 COMMENT '当前数量，单位等于 item.unit',
  version     INT NOT NULL DEFAULT 0,
  created_at  DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at  DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_item (item_id),
  KEY idx_family_location (family_id, location_id),
  CONSTRAINT ck_stock_qty CHECK (quantity >= 0)
) ENGINE=InnoDB COMMENT='库存，当前量唯一真源';

-- ---------- 批次（V1.0 预留，不启用多批次） ----------
CREATE TABLE stock_batch (
  id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  family_id     BIGINT UNSIGNED NOT NULL,
  item_id       BIGINT UNSIGNED NOT NULL,
  quantity      DECIMAL(14,3) NOT NULL,
  purchase_date DATE NULL,
  purchase_price DECIMAL(12,2) NULL,
  expiry_date   DATE NULL,
  opened_date   DATE NULL,
  created_at    DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  KEY idx_family_item (family_id, item_id, expiry_date)
) ENGINE=InnoDB COMMENT='批次预留表，V1.0 不写入';

-- ---------- 库存流水（只追加） ----------
CREATE TABLE inventory_log (
  id               BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  family_id        BIGINT UNSIGNED NOT NULL,
  item_id          BIGINT UNSIGNED NOT NULL,
  stock_id         BIGINT UNSIGNED NOT NULL,
  action           VARCHAR(16) NOT NULL COMMENT 'INBOUND/USE/ADJUST/DISCARD/EXPIRED/MOVE/REVERSAL',
  quantity         DECIMAL(14,3) NOT NULL COMMENT '变更绝对值，MOVE 为 0',
  before_quantity  DECIMAL(14,3) NOT NULL,
  after_quantity   DECIMAL(14,3) NOT NULL,
  unit_snapshot    VARCHAR(16) NOT NULL COMMENT '变更时单位快照',
  from_location_id BIGINT UNSIGNED NULL,
  to_location_id   BIGINT UNSIGNED NULL,
  user_id          BIGINT UNSIGNED NOT NULL,
  note             VARCHAR(255) NOT NULL DEFAULT '',
  idempotency_key  VARCHAR(64) NULL COMMENT '客户端幂等键，唯一',
  created_at       DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_idempotency (idempotency_key),
  KEY idx_family_item_time (family_id, item_id, created_at),
  KEY idx_family_time (family_id, created_at),
  CONSTRAINT ck_log_qty CHECK (quantity >= 0 AND before_quantity >= 0 AND after_quantity >= 0)
) ENGINE=InnoDB COMMENT='库存流水，只增不改不删';

-- ---------- 补货清单 ----------
CREATE TABLE shopping_list_item (
  id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  family_id     BIGINT UNSIGNED NOT NULL,
  item_id       BIGINT UNSIGNED NULL COMMENT '手动临时项可为空',
  name          VARCHAR(64) NOT NULL,
  source        VARCHAR(8)  NOT NULL COMMENT 'AUTO/MANUAL',
  quantity      DECIMAL(14,3) NOT NULL,
  unit          VARCHAR(16) NOT NULL,
  location_id   BIGINT UNSIGNED NULL COMMENT '入库位置',
  purchase_price DECIMAL(12,2) NULL COMMENT '采购总价，选填',
  status        VARCHAR(16) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/PURCHASED/CANCELED',
  stocked       TINYINT(1) NOT NULL DEFAULT 0 COMMENT '已购买项是否已入库',
  pending_item_key BIGINT UNSIGNED GENERATED ALWAYS AS
    (IF(status = 'PENDING', item_id, NULL)) STORED COMMENT '待购买态的物品键，用于唯一约束',
  created_by    BIGINT UNSIGNED NOT NULL,
  purchased_by  BIGINT UNSIGNED NULL,
  purchased_at  DATETIME(3) NULL,
  note          VARCHAR(255) NOT NULL DEFAULT '',
  version       INT NOT NULL DEFAULT 0,
  created_at    DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at    DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_pending_item (family_id, pending_item_key)
    COMMENT '同一物品同时只能有一条待购买项，由数据库保证',
  KEY idx_family_status (family_id, status, created_at),
  CONSTRAINT ck_restock_qty CHECK (quantity > 0)
) ENGINE=InnoDB COMMENT='补货清单';

-- ---------- 通知 ----------
CREATE TABLE notification (
  id             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  family_id      BIGINT UNSIGNED NOT NULL,
  type           VARCHAR(24) NOT NULL COMMENT 'STOCK_LOW/STOCK_OUT/EXPIRY_SOON/EXPIRY_URGENT/EXPIRED/MEMBER/FAMILY/SUMMARY',
  level          VARCHAR(8)  NOT NULL DEFAULT 'FAMILY' COMMENT 'FAMILY/PERSONAL',
  target_user_id BIGINT UNSIGNED NULL COMMENT 'PERSONAL 级必填',
  item_id        BIGINT UNSIGNED NULL,
  title          VARCHAR(64) NOT NULL,
  content        VARCHAR(255) NOT NULL,
  dedupe_key     VARCHAR(128) NULL COMMENT 'STOCK:{itemId}:{logId} / SUMMARY:{userId}:{date}',
  created_at     DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_dedupe (dedupe_key),
  KEY idx_family_time (family_id, created_at),
  KEY idx_family_type (family_id, type, created_at)
) ENGINE=InnoDB COMMENT='通知内容，家庭级共享';

CREATE TABLE notification_read (
  id              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  notification_id BIGINT UNSIGNED NOT NULL,
  user_id         BIGINT UNSIGNED NOT NULL,
  read_at         DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_notification_user (notification_id, user_id),
  KEY idx_user (user_id, read_at)
) ENGINE=InnoDB COMMENT='成员级已读';

CREATE TABLE notification_preference (
  id                  BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  family_id           BIGINT UNSIGNED NOT NULL,
  user_id             BIGINT UNSIGNED NOT NULL,
  stock_alert         TINYINT(1) NOT NULL DEFAULT 1,
  expiry_alert        TINYINT(1) NOT NULL DEFAULT 1,
  family_alert        TINYINT(1) NOT NULL DEFAULT 1,
  expiry_window_days  INT NOT NULL DEFAULT 30 COMMENT '7/15/30，仅影响本人通知',
  subscribe_enabled   TINYINT(1) NOT NULL DEFAULT 0,
  daily_summary_hour  TINYINT UNSIGNED NOT NULL DEFAULT 9 COMMENT '0-23',
  updated_at          DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_family_user (family_id, user_id)
) ENGINE=InnoDB COMMENT='个人提醒偏好';

CREATE TABLE subscribe_message_log (
  id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  family_id     BIGINT UNSIGNED NOT NULL,
  user_id       BIGINT UNSIGNED NOT NULL,
  template_code VARCHAR(64) NOT NULL COMMENT '模板 A 库存 / B 过期 / C 家庭动态',
  status        VARCHAR(16) NOT NULL DEFAULT 'UNUSED' COMMENT 'UNUSED/USED/FAILED',
  authorized_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  used_at       DATETIME(3) NULL,
  msg_id        VARCHAR(64) NULL COMMENT '微信返回 msgid',
  PRIMARY KEY (id),
  KEY idx_quota (family_id, user_id, template_code, status, authorized_at)
) ENGINE=InnoDB COMMENT='一次性订阅额度，一次授权一条';

-- ---------- 审计 ----------
CREATE TABLE audit_log (
  id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  family_id   BIGINT UNSIGNED NOT NULL,
  user_id     BIGINT UNSIGNED NOT NULL,
  action      VARCHAR(32) NOT NULL COMMENT 'UPDATE_ITEM/ARCHIVE/RESTORE/DELETE/MOVE_LOCATION/MEMBER_JOIN/...',
  target_type VARCHAR(24) NOT NULL COMMENT 'ITEM/CATEGORY/LOCATION/MEMBER/FAMILY',
  target_id   BIGINT UNSIGNED NULL,
  before_data JSON NULL,
  after_data  JSON NULL,
  created_at  DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  KEY idx_family_time (family_id, created_at),
  KEY idx_family_target (family_id, target_type, target_id)
) ENGINE=InnoDB COMMENT='非库存类操作审计';
