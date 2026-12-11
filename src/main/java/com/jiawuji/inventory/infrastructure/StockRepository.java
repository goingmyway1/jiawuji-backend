package com.jiawuji.inventory.infrastructure;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.SimpleJdbcInsert;
import org.springframework.stereotype.Repository;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

@Repository
public class StockRepository {

    private static final String COLUMNS = "id, family_id, item_id, location_id, quantity, version";

    private final JdbcTemplate jdbc;
    private final SimpleJdbcInsert insert;

    public StockRepository(JdbcTemplate jdbc, DataSource dataSource) {
        this.jdbc = jdbc;
        this.insert = new SimpleJdbcInsert(dataSource)
                .withTableName("stock")
                .usingColumns("family_id", "item_id", "location_id", "quantity")
                .usingGeneratedKeyColumns("id");
    }

    public long create(long familyId, long itemId, Long locationId) {
        Map<String, Object> params = new HashMap<>();
        params.put("family_id", familyId);
        params.put("item_id", itemId);
        params.put("location_id", locationId);
        params.put("quantity", BigDecimal.ZERO);
        return insert.executeAndReturnKey(params).longValue();
    }

    public Optional<StockRow> findByItemId(long familyId, long itemId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM stock WHERE family_id = ? AND item_id = ?",
                StockRow.MAPPER, familyId, itemId).stream().findFirst();
    }

    /** 事务内锁单物品库存行，后续条件更新才对并发安全。 */
    public Optional<StockRow> lockByItemId(long familyId, long itemId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM stock "
                        + "WHERE family_id = ? AND item_id = ? FOR UPDATE",
                StockRow.MAPPER, familyId, itemId).stream().findFirst();
    }

    public int deduct(long stockId, long familyId, BigDecimal amount) {
        return jdbc.update("""
                UPDATE stock SET quantity = quantity - ?, version = version + 1
                 WHERE id = ? AND family_id = ? AND quantity >= ?
                """, amount, stockId, familyId, amount);
    }

    public int add(long stockId, long familyId, BigDecimal amount) {
        return jdbc.update("UPDATE stock SET quantity = quantity + ?, version = version + 1 "
                + "WHERE id = ? AND family_id = ?", amount, stockId, familyId);
    }

    public int setQuantity(long stockId, long familyId, BigDecimal quantity) {
        return jdbc.update("UPDATE stock SET quantity = ?, version = version + 1 "
                + "WHERE id = ? AND family_id = ?", quantity, stockId, familyId);
    }

    public int updateLocation(long familyId, long itemId, Long locationId) {
        return jdbc.update("UPDATE stock SET location_id = ?, version = version + 1 "
                + "WHERE family_id = ? AND item_id = ?", locationId, familyId, itemId);
    }

    public record StockRow(long id, long familyId, long itemId, Long locationId,
                           BigDecimal quantity, int version) {
        static final RowMapper<StockRow> MAPPER = (rs, rowNum) -> new StockRow(
                rs.getLong("id"),
                rs.getLong("family_id"),
                rs.getLong("item_id"),
                rs.getObject("location_id", Long.class),
                rs.getBigDecimal("quantity"),
                rs.getInt("version"));
    }
}
