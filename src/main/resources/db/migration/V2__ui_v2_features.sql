-- ============================================================
-- 家物记 · Flyway V2 功能扩展（开封保质期 PAO / 耗材周期换新）
-- ============================================================

ALTER TABLE item
  ADD COLUMN opened_shelf_days    INT        NULL     COMMENT '开封后有效天数（PAO）' AFTER opened_date,
  ADD COLUMN enable_replace_alert TINYINT(1) NOT NULL DEFAULT 0 COMMENT '是否开启耗材定期更换提醒' AFTER opened_shelf_days,
  ADD COLUMN replace_cycle_days   INT        NULL     COMMENT '建议更换周期天数（如牙刷头 90 天）' AFTER enable_replace_alert,
  ADD COLUMN last_replaced_date   DATE       NULL     COMMENT '上次换新日期' AFTER replace_cycle_days;
