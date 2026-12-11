package com.jiawuji.activity.infrastructure;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** 非库存类操作审计，只追加。 */
@Repository
public class AuditLogRepository {

    private final JdbcTemplate jdbc;

    public AuditLogRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(long familyId, long userId, String action, String targetType, Long targetId) {
        jdbc.update("""
                INSERT INTO audit_log(family_id, user_id, action, target_type, target_id)
                VALUES (?, ?, ?, ?, ?)
                """, familyId, userId, action, targetType, targetId);
    }
}
