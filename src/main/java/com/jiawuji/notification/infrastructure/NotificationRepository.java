package com.jiawuji.notification.infrastructure;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 站内通知、成员级已读、个人提醒偏好与一次性订阅额度。 */
@Repository
public class NotificationRepository {

    private static final String EFFECTIVE_EXPIRY_EXPR = """
            CASE
              WHEN expiry_date IS NOT NULL AND opened_date IS NOT NULL AND COALESCE(opened_shelf_days, 0) > 0
                THEN LEAST(expiry_date, DATE_ADD(opened_date, INTERVAL opened_shelf_days DAY))
              WHEN opened_date IS NOT NULL AND COALESCE(opened_shelf_days, 0) > 0
                THEN DATE_ADD(opened_date, INTERVAL opened_shelf_days DAY)
              ELSE expiry_date
            END
            """;

    private final JdbcTemplate jdbc;

    public NotificationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean insert(long familyId, String type, String level, Long targetUserId, Long itemId,
                          String title, String content, String dedupeKey) {
        return jdbc.update("""
                INSERT IGNORE INTO notification(family_id, type, level, target_user_id, item_id,
                                                title, content, dedupe_key)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, familyId, type, level, targetUserId, itemId, title, content, dedupeKey) > 0;
    }

    public List<NotificationRow> page(long familyId, long userId, String filter, int offset, int limit) {
        List<Object> args = new ArrayList<>();
        args.add(userId);
        args.add(familyId);
        args.add(userId);
        String sql = baseSelect() + filterClause(filter, args)
                + " ORDER BY n.created_at DESC, n.id DESC LIMIT ? OFFSET ?";
        args.add(limit);
        args.add(offset);
        return jdbc.query(sql, NotificationRow.MAPPER, args.toArray());
    }

    public long count(long familyId, long userId, String filter) {
        List<Object> args = new ArrayList<>();
        args.add(userId);
        args.add(familyId);
        args.add(userId);
        Long count = jdbc.queryForObject("SELECT COUNT(*) " + fromClause() + filterClause(filter, args),
                Long.class, args.toArray());
        return count == null ? 0 : count;
    }

    public long unreadCount(long familyId, long userId) {
        Long count = jdbc.queryForObject("""
                SELECT COUNT(*)
                  FROM notification n
                  LEFT JOIN notification_read r ON r.notification_id = n.id AND r.user_id = ?
                 WHERE n.family_id = ? AND (n.level = 'FAMILY' OR n.target_user_id = ?)
                   AND r.id IS NULL
                """, Long.class, userId, familyId, userId);
        return count == null ? 0 : count;
    }

    public Optional<NotificationRow> find(long familyId, long id) {
        return jdbc.query("""
                SELECT n.id, n.type, n.level, n.target_user_id, n.item_id, n.title, n.content,
                       n.created_at, 0 AS is_read
                  FROM notification n
                 WHERE n.family_id = ? AND n.id = ?
                """, NotificationRow.MAPPER, familyId, id).stream().findFirst();
    }

    public void markRead(long notificationId, long userId) {
        jdbc.update("INSERT IGNORE INTO notification_read(notification_id, user_id) VALUES (?, ?)",
                notificationId, userId);
    }

    public void markAllRead(long familyId, long userId) {
        jdbc.update("""
                INSERT IGNORE INTO notification_read(notification_id, user_id)
                SELECT n.id, ? FROM notification n
                 WHERE n.family_id = ? AND (n.level = 'FAMILY' OR n.target_user_id = ?)
                """, userId, familyId, userId);
    }

    public Optional<PreferenceRow> preference(long familyId, long userId) {
        return jdbc.query("""
                SELECT stock_alert, expiry_alert, family_alert, expiry_window_days,
                       subscribe_enabled, daily_summary_hour
                  FROM notification_preference
                 WHERE family_id = ? AND user_id = ?
                """, PreferenceRow.MAPPER, familyId, userId).stream().findFirst();
    }

    public void upsertPreference(long familyId, long userId, PreferenceRow row) {
        jdbc.update("""
                INSERT INTO notification_preference(family_id, user_id, stock_alert, expiry_alert,
                        family_alert, expiry_window_days, subscribe_enabled, daily_summary_hour)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE
                    stock_alert = VALUES(stock_alert),
                    expiry_alert = VALUES(expiry_alert),
                    family_alert = VALUES(family_alert),
                    expiry_window_days = VALUES(expiry_window_days),
                    subscribe_enabled = VALUES(subscribe_enabled),
                    daily_summary_hour = VALUES(daily_summary_hour)
                """, familyId, userId, row.stockAlert(), row.expiryAlert(), row.familyAlert(),
                row.expiryWindowDays(), row.subscribeEnabled(), row.dailySummaryHour());
    }

    public Map<String, Integer> quotas(long familyId, long userId) {
        Map<String, Integer> quotas = new HashMap<>();
        jdbc.query("""
                SELECT template_code, COUNT(*) AS total
                  FROM subscribe_message_log
                 WHERE family_id = ? AND user_id = ? AND status = 'UNUSED'
                 GROUP BY template_code
                """, rs -> {
            quotas.put(rs.getString("template_code"), rs.getInt("total"));
        }, familyId, userId);
        return quotas;
    }

    public void addSubscription(long familyId, long userId, String templateCode) {
        jdbc.update("""
                INSERT INTO subscribe_message_log(family_id, user_id, template_code, status)
                VALUES (?, ?, ?, 'UNUSED')
                """, familyId, userId, templateCode);
    }

    public boolean anyStockAlertEnabled(long familyId) {
        return anyAlertEnabled(familyId, "stock_alert");
    }

    public boolean anyFamilyAlertEnabled(long familyId) {
        return anyAlertEnabled(familyId, "family_alert");
    }

    private boolean anyAlertEnabled(long familyId, String column) {
        String sql = "SELECT COUNT(*) FROM family_member fm "
                + "LEFT JOIN notification_preference np "
                + "ON np.family_id = fm.family_id AND np.user_id = fm.user_id "
                + "WHERE fm.family_id = ? AND fm.status = 'ACTIVE' "
                + "AND COALESCE(np." + column + ", 1) = 1";
        Long count = jdbc.queryForObject(sql, Long.class, familyId);
        return count != null && count > 0;
    }

    public List<ExpiryTarget> expiryTargets(long familyId) {
        return jdbc.query("""
                SELECT fm.user_id, COALESCE(np.expiry_alert, 1) AS expiry_alert,
                       COALESCE(np.expiry_window_days, 30) AS window_days
                  FROM family_member fm
                  LEFT JOIN notification_preference np
                         ON np.family_id = fm.family_id AND np.user_id = fm.user_id
                 WHERE fm.family_id = ? AND fm.status = 'ACTIVE'
                """, ExpiryTarget.MAPPER, familyId);
    }

    public List<Long> familyIdsWithExpiryItems() {
        return jdbc.queryForList("SELECT DISTINCT family_id FROM item "
                + "WHERE status = 'ACTIVE' AND enable_expiry_alert = 1 AND ("
                + EFFECTIVE_EXPIRY_EXPR + ") IS NOT NULL", Long.class);
    }

    public List<ExpiryItem> expiryItems(long familyId, LocalDate from, LocalDate to) {
        return jdbc.query("SELECT id, name, unit, (" + EFFECTIVE_EXPIRY_EXPR + ") AS expiry_date "
                + "FROM item WHERE family_id = ? AND status = 'ACTIVE' AND enable_expiry_alert = 1 "
                + "AND (" + EFFECTIVE_EXPIRY_EXPR + ") BETWEEN ? AND ?",
                ExpiryItem.MAPPER, familyId, from, to);
    }

    public List<ExpiryItem> expiredItems(long familyId, LocalDate today) {
        return jdbc.query("SELECT id, name, unit, (" + EFFECTIVE_EXPIRY_EXPR + ") AS expiry_date "
                + "FROM item WHERE family_id = ? AND status = 'ACTIVE' AND enable_expiry_alert = 1 "
                + "AND (" + EFFECTIVE_EXPIRY_EXPR + ") < ?",
                ExpiryItem.MAPPER, familyId, today);
    }

    public List<Long> familyIdsWithReplaceItems() {
        return jdbc.queryForList("""
                SELECT DISTINCT family_id FROM item
                 WHERE status = 'ACTIVE' AND enable_replace_alert = 1
                   AND COALESCE(replace_cycle_days, 0) > 0
                   AND last_replaced_date IS NOT NULL
                """, Long.class);
    }

    public List<ReplaceDueItem> replaceDueItems(long familyId, LocalDate cutoffDate) {
        return jdbc.query("""
                SELECT id, name,
                       DATE_ADD(last_replaced_date, INTERVAL replace_cycle_days DAY) AS next_replace_date
                  FROM item
                 WHERE family_id = ? AND status = 'ACTIVE' AND enable_replace_alert = 1
                   AND COALESCE(replace_cycle_days, 0) > 0
                   AND last_replaced_date IS NOT NULL
                   AND DATE_ADD(last_replaced_date, INTERVAL replace_cycle_days DAY) <= ?
                """, ReplaceDueItem.MAPPER, familyId, cutoffDate);
    }

    public Optional<ItemInfo> itemInfo(long familyId, long itemId) {
        return jdbc.query("SELECT id, name, unit FROM item WHERE family_id = ? AND id = ?",
                ItemInfo.MAPPER, familyId, itemId).stream().findFirst();
    }

    public Optional<StockInfo> stockInfo(long familyId, long itemId) {
        return jdbc.query("""
                SELECT s.quantity, l.name AS location_name
                  FROM stock s
                  LEFT JOIN location l ON l.id = s.location_id AND l.family_id = s.family_id
                 WHERE s.family_id = ? AND s.item_id = ?
                """, StockInfo.MAPPER, familyId, itemId).stream().findFirst();
    }

    public Optional<ExpiryInfo> expiryInfo(long familyId, long itemId) {
        return jdbc.query("""
                SELECT i.name, i.note,
                       CASE
                         WHEN i.expiry_date IS NOT NULL AND i.opened_date IS NOT NULL AND COALESCE(i.opened_shelf_days, 0) > 0
                           THEN LEAST(i.expiry_date, DATE_ADD(i.opened_date, INTERVAL i.opened_shelf_days DAY))
                         WHEN i.opened_date IS NOT NULL AND COALESCE(i.opened_shelf_days, 0) > 0
                           THEN DATE_ADD(i.opened_date, INTERVAL i.opened_shelf_days DAY)
                         ELSE i.expiry_date
                       END AS expiry_date,
                       COALESCE(s.quantity, 0) AS quantity
                  FROM item i
                  LEFT JOIN stock s ON s.item_id = i.id AND s.family_id = i.family_id
                 WHERE i.family_id = ? AND i.id = ?
                """, ExpiryInfo.MAPPER, familyId, itemId).stream().findFirst();
    }

    public Optional<String> familyName(long familyId) {
        return jdbc.queryForList("SELECT name FROM family WHERE id = ?", String.class, familyId)
                .stream().findFirst();
    }

    /** 已授权订阅且开启对应提醒的成员，openid 为空时无法下发。 */
    public List<Subscriber> subscribers(long familyId) {
        return jdbc.query("""
                SELECT fm.user_id, u.openid,
                       COALESCE(NULLIF(u.nickname, ''), fm.nickname_snapshot, '') AS nickname,
                       COALESCE(np.stock_alert, 1) AS stock_alert,
                       COALESCE(np.expiry_alert, 1) AS expiry_alert,
                       COALESCE(np.family_alert, 1) AS family_alert,
                       COALESCE(np.subscribe_enabled, 0) AS subscribe_enabled
                  FROM family_member fm
                  JOIN app_user u ON u.id = fm.user_id
                  LEFT JOIN notification_preference np
                         ON np.family_id = fm.family_id AND np.user_id = fm.user_id
                 WHERE fm.family_id = ? AND fm.status = 'ACTIVE'
                   AND u.status = 'ACTIVE' AND u.openid <> ''
                """, Subscriber.MAPPER, familyId);
    }

    public Optional<Subscriber> subscriber(long familyId, long userId) {
        return subscribers(familyId).stream()
                .filter(subscriber -> subscriber.userId() == userId)
                .findFirst();
    }

    /** 占用一条一次性订阅额度；并发下用条件更新保证不会重复使用。 */
    public Optional<Long> claimQuota(long familyId, long userId, String templateCode) {
        List<Long> ids = jdbc.queryForList("""
                SELECT id FROM subscribe_message_log
                 WHERE family_id = ? AND user_id = ? AND template_code = ? AND status = 'UNUSED'
                 ORDER BY authorized_at, id LIMIT 1
                """, Long.class, familyId, userId, templateCode);
        if (ids.isEmpty()) {
            return Optional.empty();
        }
        long id = ids.getFirst();
        int updated = jdbc.update("""
                UPDATE subscribe_message_log SET status = 'USED', used_at = NOW()
                 WHERE id = ? AND status = 'UNUSED'
                """, id);
        return updated > 0 ? Optional.of(id) : Optional.empty();
    }

    public void quotaSent(long quotaId, String msgId) {
        jdbc.update("UPDATE subscribe_message_log SET msg_id = ? WHERE id = ?", msgId, quotaId);
    }

    public void quotaFailed(long quotaId) {
        jdbc.update("UPDATE subscribe_message_log SET status = 'FAILED' WHERE id = ?", quotaId);
    }

    public int usedToday(long userId) {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM subscribe_message_log
                 WHERE user_id = ? AND status = 'USED' AND used_at >= CURDATE()
                """, Integer.class, userId);
        return count == null ? 0 : count;
    }

    private String baseSelect() {
        return """
                SELECT n.id, n.type, n.level, n.target_user_id, n.item_id, n.title, n.content,
                       n.created_at, (r.id IS NOT NULL) AS is_read
                  FROM notification n
                  LEFT JOIN notification_read r ON r.notification_id = n.id AND r.user_id = ?
                """;
    }

    private String fromClause() {
        return """
                  FROM notification n
                  LEFT JOIN notification_read r ON r.notification_id = n.id AND r.user_id = ?
                """;
    }

    private String filterClause(String filter, List<Object> args) {
        StringBuilder sql = new StringBuilder(
                " WHERE n.family_id = ? AND (n.level = 'FAMILY' OR n.target_user_id = ?)");
        switch (filter == null ? "" : filter.toUpperCase()) {
            case "STOCK" -> sql.append(" AND n.type IN ('STOCK_LOW', 'STOCK_OUT')");
            case "EXPIRY" -> sql.append(" AND n.type IN ('EXPIRY_SOON', 'EXPIRY_URGENT', 'EXPIRED', 'REPLACE_DUE')");
            case "FAMILY" -> sql.append(" AND n.type IN ('MEMBER', 'FAMILY', 'SUMMARY')");
            default -> {
            }
        }
        return sql.toString();
    }

    public record NotificationRow(long id, String type, String level, Long targetUserId, Long itemId,
                                  String title, String content, LocalDateTime createdAt,
                                  boolean isRead) {
        static final RowMapper<NotificationRow> MAPPER = (rs, rowNum) -> new NotificationRow(
                rs.getLong("id"),
                rs.getString("type"),
                rs.getString("level"),
                rs.getObject("target_user_id", Long.class),
                rs.getObject("item_id", Long.class),
                rs.getString("title"),
                rs.getString("content"),
                rs.getObject("created_at", LocalDateTime.class),
                rs.getBoolean("is_read"));
    }

    public record PreferenceRow(boolean stockAlert, boolean expiryAlert, boolean familyAlert,
                                int expiryWindowDays, boolean subscribeEnabled,
                                int dailySummaryHour) {
        public static final PreferenceRow DEFAULT = new PreferenceRow(true, true, true, 30, false, 9);
        static final RowMapper<PreferenceRow> MAPPER = (rs, rowNum) -> new PreferenceRow(
                rs.getBoolean("stock_alert"),
                rs.getBoolean("expiry_alert"),
                rs.getBoolean("family_alert"),
                rs.getInt("expiry_window_days"),
                rs.getBoolean("subscribe_enabled"),
                rs.getInt("daily_summary_hour"));
    }

    public record ExpiryTarget(long userId, boolean expiryAlert, int windowDays) {
        static final RowMapper<ExpiryTarget> MAPPER = (rs, rowNum) -> new ExpiryTarget(
                rs.getLong("user_id"),
                rs.getBoolean("expiry_alert"),
                rs.getInt("window_days"));
    }

    public record ExpiryItem(long id, String name, String unit, LocalDate expiryDate) {
        static final RowMapper<ExpiryItem> MAPPER = (rs, rowNum) -> new ExpiryItem(
                rs.getLong("id"),
                rs.getString("name"),
                rs.getString("unit"),
                rs.getObject("expiry_date", LocalDate.class));
    }

    public record ReplaceDueItem(long id, String name, LocalDate nextReplaceDate) {
        static final RowMapper<ReplaceDueItem> MAPPER = (rs, rowNum) -> new ReplaceDueItem(
                rs.getLong("id"),
                rs.getString("name"),
                rs.getObject("next_replace_date", LocalDate.class));
    }

    public record ItemInfo(long id, String name, String unit) {
        static final RowMapper<ItemInfo> MAPPER = (rs, rowNum) -> new ItemInfo(
                rs.getLong("id"), rs.getString("name"), rs.getString("unit"));
    }

    public record StockInfo(BigDecimal quantity, String locationName) {
        static final RowMapper<StockInfo> MAPPER = (rs, rowNum) -> new StockInfo(
                rs.getBigDecimal("quantity"), rs.getString("location_name"));
    }

    public record ExpiryInfo(String name, String note, LocalDate expiryDate, BigDecimal quantity) {
        static final RowMapper<ExpiryInfo> MAPPER = (rs, rowNum) -> new ExpiryInfo(
                rs.getString("name"),
                rs.getString("note"),
                rs.getObject("expiry_date", LocalDate.class),
                rs.getBigDecimal("quantity"));
    }

    public record Subscriber(long userId, String openid, String nickname, boolean stockAlert,
                             boolean expiryAlert, boolean familyAlert, boolean subscribeEnabled) {
        static final RowMapper<Subscriber> MAPPER = (rs, rowNum) -> new Subscriber(
                rs.getLong("user_id"),
                rs.getString("openid"),
                rs.getString("nickname"),
                rs.getBoolean("stock_alert"),
                rs.getBoolean("expiry_alert"),
                rs.getBoolean("family_alert"),
                rs.getBoolean("subscribe_enabled"));
    }
}
