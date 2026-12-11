package com.jiawuji.stats.infrastructure;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/** 统计查询：全部基于家庭维度，只读。 */
@Repository
public class StatsRepository {

    private final JdbcTemplate jdbc;

    public StatsRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public BigDecimal spend(long familyId, LocalDate start, LocalDate end) {
        BigDecimal value = jdbc.queryForObject("""
                SELECT COALESCE(SUM(purchase_price), 0) FROM item
                 WHERE family_id = ? AND status <> 'DELETED'
                   AND purchase_date BETWEEN ? AND ?
                """, BigDecimal.class, familyId, start, end);
        return value == null ? BigDecimal.ZERO : value;
    }

    public long countActiveItems(long familyId) {
        Long count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM item WHERE family_id = ? AND status = 'ACTIVE'",
                Long.class, familyId);
        return count == null ? 0 : count;
    }

    public List<TopItemRow> topItems(long familyId, LocalDateTime since, int limit) {
        return jdbc.query("""
                SELECT il.item_id, i.name, i.unit, COUNT(*) AS use_count, SUM(il.quantity) AS total_quantity
                  FROM inventory_log il
                  JOIN item i ON i.id = il.item_id
                 WHERE il.family_id = ? AND il.action = 'USE' AND il.created_at >= ?
                 GROUP BY il.item_id, i.name, i.unit
                 ORDER BY use_count DESC, il.item_id
                 LIMIT ?
                """, TopItemRow.MAPPER, familyId, since, limit);
    }

    public Optional<ItemRef> findItem(long familyId, long itemId) {
        return jdbc.query("SELECT id, name, unit FROM item WHERE family_id = ? AND id = ?",
                ItemRef.MAPPER, familyId, itemId).stream().findFirst();
    }

    public List<TrendRow> trendByDay(long familyId, long itemId, LocalDateTime since) {
        return jdbc.query("""
                SELECT DATE(created_at) AS bucket, SUM(quantity) AS amount
                  FROM inventory_log
                 WHERE family_id = ? AND item_id = ? AND action = 'USE' AND created_at >= ?
                 GROUP BY DATE(created_at)
                 ORDER BY bucket
                """, TrendRow.MAPPER, familyId, itemId, since);
    }

    public List<TrendRow> trendByMonth(long familyId, long itemId, LocalDateTime since) {
        return jdbc.query("""
                SELECT DATE_FORMAT(created_at, '%Y-%m') AS bucket, SUM(quantity) AS amount
                  FROM inventory_log
                 WHERE family_id = ? AND item_id = ? AND action = 'USE' AND created_at >= ?
                 GROUP BY DATE_FORMAT(created_at, '%Y-%m')
                 ORDER BY bucket
                """, TrendRow.MAPPER, familyId, itemId, since);
    }

    public record TopItemRow(long itemId, String name, String unit, long count, BigDecimal quantity) {
        static final RowMapper<TopItemRow> MAPPER = (rs, rowNum) -> new TopItemRow(
                rs.getLong("item_id"),
                rs.getString("name"),
                rs.getString("unit"),
                rs.getLong("use_count"),
                rs.getBigDecimal("total_quantity"));
    }

    public record ItemRef(long id, String name, String unit) {
        static final RowMapper<ItemRef> MAPPER = (rs, rowNum) -> new ItemRef(
                rs.getLong("id"), rs.getString("name"), rs.getString("unit"));
    }

    public record TrendRow(String bucket, BigDecimal amount) {
        static final RowMapper<TrendRow> MAPPER = (rs, rowNum) -> new TrendRow(
                rs.getString("bucket"), rs.getBigDecimal("amount"));
    }
}
