package com.jiawuji.activity.infrastructure;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** 操作历史：库存流水与审计日志的只读合并查询。 */
@Repository
public class ActivityRepository {

    private static final String UNION_SQL = """
            SELECT * FROM (
                SELECT il.id AS id, 'STOCK' AS source, il.action AS action, 'STOCK' AS group_key,
                       il.user_id AS user_id,
                       COALESCE(NULLIF(u.nickname, ''), fm.nickname_snapshot) AS user_name,
                       fm.avatar_snapshot AS user_avatar,
                       il.item_id AS item_id, i.name AS target_name, il.item_id AS target_id,
                       'ITEM' AS target_type,
                       il.before_quantity AS before_quantity, il.after_quantity AS after_quantity,
                       il.unit_snapshot AS unit, il.note AS note, il.created_at AS created_at
                  FROM inventory_log il
                  LEFT JOIN item i ON i.id = il.item_id
                  LEFT JOIN family_member fm ON fm.family_id = il.family_id AND fm.user_id = il.user_id
                  LEFT JOIN app_user u ON u.id = il.user_id
                 WHERE il.family_id = ?
                UNION ALL
                SELECT al.id, 'AUDIT', al.action,
                       CASE al.target_type
                            WHEN 'ITEM' THEN 'ITEM'
                            WHEN 'CATEGORY' THEN 'CATEGORY'
                            WHEN 'LOCATION' THEN 'LOCATION'
                            WHEN 'MEMBER' THEN 'MEMBER'
                            WHEN 'FAMILY' THEN 'FAMILY'
                            ELSE 'OTHER'
                       END,
                       al.user_id,
                       COALESCE(NULLIF(u.nickname, ''), fm.nickname_snapshot),
                       fm.avatar_snapshot,
                       CASE WHEN al.target_type = 'ITEM' THEN al.target_id ELSE NULL END,
                       CASE al.target_type
                            WHEN 'ITEM' THEN (SELECT name FROM item WHERE id = al.target_id)
                            WHEN 'CATEGORY' THEN (SELECT name FROM category WHERE id = al.target_id)
                            WHEN 'LOCATION' THEN (SELECT name FROM location WHERE id = al.target_id)
                            WHEN 'FAMILY' THEN (SELECT name FROM family WHERE id = al.target_id)
                            WHEN 'MEMBER' THEN (SELECT COALESCE(NULLIF(u2.nickname, ''), fm2.nickname_snapshot)
                                                  FROM family_member fm2
                                                  LEFT JOIN app_user u2 ON u2.id = fm2.user_id
                                                 WHERE fm2.id = al.target_id)
                            ELSE NULL
                       END,
                       al.target_id, al.target_type,
                       NULL, NULL, '', '',
                       al.created_at
                  FROM audit_log al
                  LEFT JOIN family_member fm ON fm.family_id = al.family_id AND fm.user_id = al.user_id
                  LEFT JOIN app_user u ON u.id = al.user_id
                 WHERE al.family_id = ?
            ) t
            """;

    private final JdbcTemplate jdbc;

    public ActivityRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<ActivityRow> page(long familyId, LocalDateTime since, Long memberId, String group,
                                  Long itemId, int offset, int limit) {
        List<Object> args = new ArrayList<>();
        args.add(familyId);
        args.add(familyId);
        String sql = UNION_SQL + where(since, memberId, group, itemId, args)
                + " ORDER BY t.created_at DESC, t.id DESC LIMIT ? OFFSET ?";
        args.add(limit);
        args.add(offset);
        return jdbc.query(sql, ActivityRow.MAPPER, args.toArray());
    }

    public long count(long familyId, LocalDateTime since, Long memberId, String group, Long itemId) {
        List<Object> args = new ArrayList<>();
        args.add(familyId);
        args.add(familyId);
        String sql = "SELECT COUNT(*) FROM (" + UNION_SQL + where(since, memberId, group, itemId, args) + ") c";
        Long count = jdbc.queryForObject(sql, Long.class, args.toArray());
        return count == null ? 0 : count;
    }

    private String where(LocalDateTime since, Long memberId, String group, Long itemId, List<Object> args) {
        StringBuilder sql = new StringBuilder(" WHERE 1 = 1");
        if (since != null) {
            sql.append(" AND t.created_at >= ?");
            args.add(since);
        }
        if (memberId != null) {
            sql.append(" AND t.user_id = ?");
            args.add(memberId);
        }
        if (group != null && !group.isBlank()) {
            sql.append(" AND t.group_key = ?");
            args.add(group);
        }
        if (itemId != null) {
            sql.append(" AND t.item_id = ?");
            args.add(itemId);
        }
        return sql.toString();
    }

    public record ActivityRow(long id, String source, String action, String group, long userId,
                              String userName, String userAvatar, Long itemId, String targetName,
                              Long targetId, String targetType, BigDecimal beforeQuantity,
                              BigDecimal afterQuantity, String unit, String note,
                              LocalDateTime createdAt) {
        static final RowMapper<ActivityRow> MAPPER = (rs, rowNum) -> new ActivityRow(
                rs.getLong("id"),
                rs.getString("source"),
                rs.getString("action"),
                rs.getString("group_key"),
                rs.getLong("user_id"),
                rs.getString("user_name"),
                rs.getString("user_avatar"),
                rs.getObject("item_id", Long.class),
                rs.getString("target_name"),
                rs.getObject("target_id", Long.class),
                rs.getString("target_type"),
                rs.getBigDecimal("before_quantity"),
                rs.getBigDecimal("after_quantity"),
                rs.getString("unit"),
                rs.getString("note"),
                rs.getObject("created_at", LocalDateTime.class));
    }
}
