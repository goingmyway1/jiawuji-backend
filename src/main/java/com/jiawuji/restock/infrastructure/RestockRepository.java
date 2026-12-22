package com.jiawuji.restock.infrastructure;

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
public class RestockRepository {

    private static final String COLUMNS = """
            id, family_id, item_id, name, source, quantity, unit, location_id, purchase_price,
            status, stocked, created_by, purchased_by, purchased_at, note, created_at, updated_at
            """;

    private final JdbcTemplate jdbc;
    private final SimpleJdbcInsert insert;

    public RestockRepository(JdbcTemplate jdbc, DataSource dataSource) {
        this.jdbc = jdbc;
        this.insert = new SimpleJdbcInsert(dataSource)
                .withTableName("shopping_list_item")
                .usingColumns("family_id", "item_id", "name", "source", "quantity", "unit",
                        "location_id", "purchase_price", "status", "stocked", "created_by", "note")
                .usingGeneratedKeyColumns("id");
    }

    public long create(long familyId, Long itemId, String name, String source, BigDecimal quantity,
                       String unit, Long locationId, BigDecimal purchasePrice, long createdBy,
                       String note) {
        Map<String, Object> params = new HashMap<>();
        params.put("family_id", familyId);
        params.put("item_id", itemId);
        params.put("name", name);
        params.put("source", source);
        params.put("quantity", quantity);
        params.put("unit", unit);
        params.put("location_id", locationId);
        params.put("purchase_price", purchasePrice);
        params.put("status", "PENDING");
        params.put("stocked", 0);
        params.put("created_by", createdBy);
        params.put("note", note == null ? "" : note);
        return insert.executeAndReturnKey(params).longValue();
    }

    public List<RestockRow> list(long familyId, String status) {
        if (status == null || status.isBlank()) {
            return jdbc.query("SELECT " + COLUMNS + " FROM shopping_list_item "
                    + "WHERE family_id = ? ORDER BY status, created_at DESC",
                    RestockRow.MAPPER, familyId);
        }
        return jdbc.query("SELECT " + COLUMNS + " FROM shopping_list_item "
                        + "WHERE family_id = ? AND status = ? ORDER BY created_at DESC",
                RestockRow.MAPPER, familyId, status.trim());
    }

    public Optional<RestockRow> find(long familyId, long id) {
        return jdbc.query("SELECT " + COLUMNS + " FROM shopping_list_item "
                + "WHERE family_id = ? AND id = ?", RestockRow.MAPPER, familyId, id).stream().findFirst();
    }

    public int update(long familyId, long id, BigDecimal quantity, BigDecimal purchasePrice,
                      Long locationId, String note) {
        return jdbc.update("""
                UPDATE shopping_list_item
                   SET quantity = ?, purchase_price = ?, location_id = ?, note = ?, version = version + 1
                 WHERE family_id = ? AND id = ? AND status = 'PENDING'
                """, quantity, purchasePrice, locationId, note == null ? "" : note, familyId, id);
    }

    public int cancel(long familyId, long id) {
        return jdbc.update("UPDATE shopping_list_item SET status = 'CANCELED', version = version + 1 "
                + "WHERE family_id = ? AND id = ? AND status = 'PENDING'", familyId, id);
    }

    /** 标记已购买；stocked 表示已同步入库。 */
    public int markPurchased(long familyId, long id, long purchasedBy, BigDecimal purchasePrice,
                             BigDecimal quantity, Long locationId, boolean stocked) {
        return jdbc.update("""
                UPDATE shopping_list_item
                   SET status = 'PURCHASED', purchased_by = ?, purchased_at = NOW(3),
                       stocked = ?, purchase_price = ?, quantity = ?, location_id = ?, version = version + 1
                 WHERE family_id = ? AND id = ? AND status = 'PENDING'
                """, purchasedBy, stocked ? 1 : 0, purchasePrice, quantity, locationId, familyId, id);
    }

    public int markStocked(long familyId, long id) {
        return jdbc.update("UPDATE shopping_list_item SET stocked = 1, version = version + 1 "
                + "WHERE family_id = ? AND id = ? AND status = 'PURCHASED' AND stocked = 0", familyId, id);
    }

    /** 用户手动编辑后 version 会递增，保留用户确认过的待购项。 */
    public void cancelUntouchedAuto(long familyId, long itemId) {
        jdbc.update("""
                UPDATE shopping_list_item SET status = 'CANCELED', version = version + 1
                 WHERE family_id = ? AND item_id = ? AND status = 'PENDING'
                   AND source = 'AUTO' AND version = 0
                """, familyId, itemId);
    }

    /** 物品归档/删除时取消待购项；onlyAuto 为 true 时只取消系统自动生成的。 */
    public int cancelPendingByItem(long familyId, long itemId, boolean onlyAuto) {
        if (onlyAuto) {
            return jdbc.update("UPDATE shopping_list_item SET status = 'CANCELED', version = version + 1 "
                            + "WHERE family_id = ? AND item_id = ? AND status = 'PENDING' AND source = 'AUTO'",
                    familyId, itemId);
        }
        return jdbc.update("UPDATE shopping_list_item SET status = 'CANCELED', version = version + 1 "
                        + "WHERE family_id = ? AND item_id = ? AND status = 'PENDING'",
                familyId, itemId);
    }

    public record RestockRow(long id, long familyId, Long itemId, String name, String source,
                             BigDecimal quantity, String unit, Long locationId,
                             BigDecimal purchasePrice, String status, boolean stocked,
                             long createdBy, Long purchasedBy, LocalDateTime purchasedAt, String note,
                             LocalDateTime createdAt, LocalDateTime updatedAt) {
        static final RowMapper<RestockRow> MAPPER = (rs, rowNum) -> new RestockRow(
                rs.getLong("id"),
                rs.getLong("family_id"),
                rs.getObject("item_id", Long.class),
                rs.getString("name"),
                rs.getString("source"),
                rs.getBigDecimal("quantity"),
                rs.getString("unit"),
                rs.getObject("location_id", Long.class),
                rs.getBigDecimal("purchase_price"),
                rs.getString("status"),
                rs.getBoolean("stocked"),
                rs.getLong("created_by"),
                rs.getObject("purchased_by", Long.class),
                rs.getObject("purchased_at", LocalDateTime.class),
                rs.getString("note"),
                rs.getObject("created_at", LocalDateTime.class),
                rs.getObject("updated_at", LocalDateTime.class));
    }
}
