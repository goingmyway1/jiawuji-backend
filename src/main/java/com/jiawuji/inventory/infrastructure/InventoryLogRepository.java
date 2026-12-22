package com.jiawuji.inventory.infrastructure;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.SimpleJdbcInsert;
import org.springframework.stereotype.Repository;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class InventoryLogRepository {

    private static final String COLUMNS = """
            id, family_id, item_id, stock_id, action, quantity, before_quantity, after_quantity,
            unit_snapshot, from_location_id, to_location_id, user_id, note, idempotency_key, created_at
            """;

    private final JdbcTemplate jdbc;
    private final SimpleJdbcInsert insert;

    public InventoryLogRepository(JdbcTemplate jdbc, DataSource dataSource) {
        this.jdbc = jdbc;
        this.insert = new SimpleJdbcInsert(dataSource)
                .withTableName("inventory_log")
                .usingColumns("family_id", "item_id", "stock_id", "action", "quantity",
                        "before_quantity", "after_quantity", "unit_snapshot", "from_location_id",
                        "to_location_id", "user_id", "note", "idempotency_key", "reversal_of_log_id")
                .usingGeneratedKeyColumns("id");
    }

    public long create(LogData data) {
        return create(data, null);
    }

    public long create(LogData data, Long reversalOfLogId) {
        Map<String, Object> params = new HashMap<>();
        params.put("reversal_of_log_id", reversalOfLogId);
        params.put("family_id", data.familyId());
        params.put("item_id", data.itemId());
        params.put("stock_id", data.stockId());
        params.put("action", data.action());
        params.put("quantity", data.quantity());
        params.put("before_quantity", data.beforeQuantity());
        params.put("after_quantity", data.afterQuantity());
        params.put("unit_snapshot", data.unit());
        params.put("from_location_id", data.fromLocationId());
        params.put("to_location_id", data.toLocationId());
        params.put("user_id", data.userId());
        params.put("note", data.note() == null ? "" : data.note());
        params.put("idempotency_key", data.idempotencyKey());
        return insert.executeAndReturnKey(params).longValue();
    }

    public Optional<LogRow> findByIdempotencyKey(long familyId, String key) {
        return jdbc.query("SELECT " + COLUMNS + " FROM inventory_log "
                        + "WHERE family_id = ? AND idempotency_key = ?",
                LogRow.MAPPER, familyId, key).stream().findFirst();
    }

    public Optional<LogRow> find(long familyId, long itemId, long id) {
        return jdbc.query("SELECT " + COLUMNS + " FROM inventory_log "
                        + "WHERE family_id = ? AND item_id = ? AND id = ?",
                LogRow.MAPPER, familyId, itemId, id).stream().findFirst();
    }

    public List<LogRow> recent(long familyId, long itemId, int limit) {
        return jdbc.query("SELECT " + COLUMNS + " FROM inventory_log "
                        + "WHERE family_id = ? AND item_id = ? ORDER BY id DESC LIMIT ?",
                LogRow.MAPPER, familyId, itemId, limit);
    }

    public List<LogRow> page(long familyId, long itemId, int offset, int limit) {
        return jdbc.query("SELECT " + COLUMNS + " FROM inventory_log "
                        + "WHERE family_id = ? AND item_id = ? ORDER BY id DESC LIMIT ? OFFSET ?",
                LogRow.MAPPER, familyId, itemId, limit, offset);
    }

    public long count(long familyId, long itemId) {
        Long count = jdbc.queryForObject("SELECT COUNT(*) FROM inventory_log "
                        + "WHERE family_id = ? AND item_id = ?",
                Long.class, familyId, itemId);
        return count == null ? 0 : count;
    }

    public boolean hasLogs(long familyId, long itemId) {
        return count(familyId, itemId) > 0;
    }

    public boolean hasLaterChange(long familyId, long itemId, long logId) {
        return !jdbc.queryForList("SELECT id FROM inventory_log WHERE family_id = ? AND item_id = ? "
                        + "AND id > ? AND (before_quantity <> after_quantity OR action = 'ADJUST') LIMIT 1",
                Long.class, familyId, itemId, logId).isEmpty();
    }

    public Optional<LogRow> findReversal(long familyId, long itemId, long logId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM inventory_log "
                        + "WHERE family_id = ? AND item_id = ? AND reversal_of_log_id = ?",
                LogRow.MAPPER, familyId, itemId, logId).stream().findFirst();
    }

    public record LogData(long familyId, long itemId, long stockId, String action,
                          BigDecimal quantity, BigDecimal beforeQuantity, BigDecimal afterQuantity,
                          String unit, Long fromLocationId, Long toLocationId, long userId,
                          String note, String idempotencyKey) {
    }

    public record LogRow(long id, long familyId, long itemId, long stockId, String action,
                         BigDecimal quantity, BigDecimal beforeQuantity, BigDecimal afterQuantity,
                         String unit, Long fromLocationId, Long toLocationId, long userId,
                         String note, String idempotencyKey, LocalDateTime createdAt) {
        static final RowMapper<LogRow> MAPPER = (rs, rowNum) -> new LogRow(
                rs.getLong("id"),
                rs.getLong("family_id"),
                rs.getLong("item_id"),
                rs.getLong("stock_id"),
                rs.getString("action"),
                rs.getBigDecimal("quantity"),
                rs.getBigDecimal("before_quantity"),
                rs.getBigDecimal("after_quantity"),
                rs.getString("unit_snapshot"),
                rs.getObject("from_location_id", Long.class),
                rs.getObject("to_location_id", Long.class),
                rs.getLong("user_id"),
                rs.getString("note"),
                rs.getString("idempotency_key"),
                rs.getObject("created_at", LocalDateTime.class));
    }
}
