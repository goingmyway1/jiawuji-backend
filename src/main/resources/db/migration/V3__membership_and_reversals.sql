-- 保留退出和移除历史；同一用户只允许一条有效关系。
ALTER TABLE family_member
  ADD COLUMN active_user_id BIGINT UNSIGNED GENERATED ALWAYS AS
    (IF(status = 'ACTIVE', user_id, NULL)) STORED,
  ADD UNIQUE KEY uk_active_user (active_user_id);

-- 旧流水保留原样，新撤销直接关联原流水。
ALTER TABLE inventory_log
  ADD COLUMN reversal_of_log_id BIGINT UNSIGNED NULL,
  ADD UNIQUE KEY uk_reversal_of_log (reversal_of_log_id);
