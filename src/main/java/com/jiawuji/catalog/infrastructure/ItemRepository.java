package com.jiawuji.catalog.infrastructure;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.SimpleJdbcInsert;
import org.springframework.stereotype.Repository;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class ItemRepository {

    private static final String EFFECTIVE_EXPIRY_EXPR = """
            CASE
              WHEN i.expiry_date IS NOT NULL AND i.opened_date IS NOT NULL AND COALESCE(i.opened_shelf_days, 0) > 0
                THEN LEAST(i.expiry_date, DATE_ADD(i.opened_date, INTERVAL i.opened_shelf_days DAY))
              WHEN i.opened_date IS NOT NULL AND COALESCE(i.opened_shelf_days, 0) > 0
                THEN DATE_ADD(i.opened_date, INTERVAL i.opened_shelf_days DAY)
              ELSE i.expiry_date
            END
            """;

    private static final String SELECT_BASE = """
            SELECT i.id, i.family_id, i.category_id, c.name AS category_name, i.name, i.brand,
                   i.specification, i.note, i.unit, i.min_quantity, i.target_quantity,
                   i.default_usage_amount, i.enable_stock_alert, i.enable_auto_restock,
                   i.enable_expiry_alert, i.purchase_date, i.purchase_price, i.production_date,
                   i.shelf_life_days, i.expiry_date, i.opened_date, i.opened_shelf_days,
                   i.enable_replace_alert, i.replace_cycle_days, i.last_replaced_date,
                   i.status, i.created_by, i.created_at, i.updated_at,
                   COALESCE(s.quantity, 0) AS quantity, s.location_id,
                   l.name AS location_name, l.path AS location_raw_path
              FROM item i
              JOIN category c ON c.id = i.category_id AND c.family_id = i.family_id
              LEFT JOIN stock s ON s.item_id = i.id AND s.family_id = i.family_id
              LEFT JOIN location l ON l.id = s.location_id AND l.family_id = i.family_id
            """;

    private final JdbcTemplate jdbc;
    private final SimpleJdbcInsert insert;

    public ItemRepository(JdbcTemplate jdbc, DataSource dataSource) {
        this.jdbc = jdbc;
        this.insert = new SimpleJdbcInsert(dataSource)
                .withTableName("item")
                .usingColumns("family_id", "category_id", "name", "brand", "specification",
                        "note", "unit", "min_quantity", "target_quantity",
                        "default_usage_amount", "enable_stock_alert", "enable_auto_restock",
                        "enable_expiry_alert", "purchase_date", "purchase_price",
                        "production_date", "shelf_life_days", "expiry_date", "opened_date",
                        "opened_shelf_days", "enable_replace_alert", "replace_cycle_days",
                        "last_replaced_date", "status", "created_by")
                .usingGeneratedKeyColumns("id");
    }

    public long create(long familyId, ItemData data, long createdBy) {
        Map<String, Object> params = new HashMap<>();
        params.put("family_id", familyId);
        params.put("category_id", data.categoryId());
        params.put("name", data.name());
        params.put("brand", nullToEmpty(data.brand()));
        params.put("specification", nullToEmpty(data.specification()));
        params.put("note", nullToEmpty(data.note()));
        params.put("unit", data.unit());
        params.put("min_quantity", data.minQuantity());
        params.put("target_quantity", data.targetQuantity());
        params.put("default_usage_amount", data.defaultUsageAmount() == null
                ? BigDecimal.ONE : data.defaultUsageAmount());
        params.put("enable_stock_alert", data.enableStockAlert() == null || data.enableStockAlert());
        params.put("enable_auto_restock", data.enableAutoRestock() != null && data.enableAutoRestock());
        params.put("enable_expiry_alert", data.enableExpiryAlert() != null && data.enableExpiryAlert());
        params.put("purchase_date", data.purchaseDate());
        params.put("purchase_price", data.purchasePrice());
        params.put("production_date", data.productionDate());
        params.put("shelf_life_days", data.shelfLifeDays());
        params.put("expiry_date", data.expiryDate());
        params.put("opened_date", data.openedDate());
        params.put("opened_shelf_days", data.openedShelfDays());
        params.put("enable_replace_alert", data.enableReplaceAlert() != null && data.enableReplaceAlert());
        params.put("replace_cycle_days", data.replaceCycleDays());
        params.put("last_replaced_date", data.lastReplacedDate());
        params.put("status", "ACTIVE");
        params.put("created_by", createdBy);
        return insert.executeAndReturnKey(params).longValue();
    }

    public Optional<ItemRow> find(long familyId, long id) {
        return jdbc.query(SELECT_BASE + " WHERE i.family_id = ? AND i.id = ?",
                ItemRow.MAPPER, familyId, id).stream().findFirst();
    }

    public List<ItemRow> list(long familyId, ItemFilter filter, int offset, int limit) {
        List<Object> args = new ArrayList<>();
        String where = buildWhere(familyId, filter, args);
        args.add(limit);
        args.add(offset);
        return jdbc.query(SELECT_BASE + where + orderBy(filter.sort()) + " LIMIT ? OFFSET ?",
                ItemRow.MAPPER, args.toArray());
    }

    public long count(long familyId, ItemFilter filter) {
        List<Object> args = new ArrayList<>();
        String where = buildWhere(familyId, filter, args);
        Long total = jdbc.queryForObject("""
                SELECT COUNT(*)
                  FROM item i
                  LEFT JOIN stock s ON s.item_id = i.id AND s.family_id = i.family_id
                """ + where, Long.class, args.toArray());
        return total == null ? 0 : total;
    }

    public void update(long familyId, long id, ItemData data) {
        jdbc.update("""
                UPDATE item
                   SET category_id = ?, name = ?, brand = ?, specification = ?,
                       note = ?, unit = ?, min_quantity = ?, target_quantity = ?,
                       default_usage_amount = ?, enable_stock_alert = ?, enable_auto_restock = ?,
                       enable_expiry_alert = ?, purchase_date = ?, purchase_price = ?,
                       production_date = ?, shelf_life_days = ?, expiry_date = ?, opened_date = ?,
                       opened_shelf_days = ?, enable_replace_alert = ?, replace_cycle_days = ?,
                       last_replaced_date = ?
                 WHERE family_id = ? AND id = ?
                """, data.categoryId(), data.name(), nullToEmpty(data.brand()),
                nullToEmpty(data.specification()),
                nullToEmpty(data.note()), data.unit(),
                data.minQuantity(), data.targetQuantity(),
                data.defaultUsageAmount() == null ? BigDecimal.ONE : data.defaultUsageAmount(),
                data.enableStockAlert() == null || data.enableStockAlert(),
                data.enableAutoRestock() != null && data.enableAutoRestock(),
                data.enableExpiryAlert() != null && data.enableExpiryAlert(),
                data.purchaseDate(), data.purchasePrice(), data.productionDate(),
                data.shelfLifeDays(), data.expiryDate(), data.openedDate(),
                data.openedShelfDays(),
                data.enableReplaceAlert() != null && data.enableReplaceAlert(),
                data.replaceCycleDays(), data.lastReplacedDate(), familyId, id);
    }

    public void markOpened(long familyId, long id, LocalDate openedDate, Integer openedShelfDays,
                           boolean enableExpiryAlert) {
        jdbc.update("""
                UPDATE item
                   SET opened_date = ?,
                       opened_shelf_days = COALESCE(?, opened_shelf_days),
                       enable_expiry_alert = CASE WHEN ? THEN 1 ELSE enable_expiry_alert END
                 WHERE family_id = ? AND id = ?
                """, openedDate, openedShelfDays, enableExpiryAlert, familyId, id);
    }

    public void markReplaced(long familyId, long id, LocalDate replacedDate) {
        jdbc.update("""
                UPDATE item
                   SET last_replaced_date = ?
                 WHERE family_id = ? AND id = ?
                """, replacedDate, familyId, id);
    }

    public void updateStatus(long familyId, long id, String status) {
        jdbc.update("UPDATE item SET status = ? WHERE family_id = ? AND id = ?",
                status, familyId, id);
    }

    /** 入库时刷新采购批次信息，未提供的字段保持原值。 */
    public void updatePurchaseInfo(long familyId, long id, BigDecimal purchasePrice, LocalDate expiryDate) {
        jdbc.update("""
                UPDATE item
                   SET purchase_price = COALESCE(?, purchase_price),
                       purchase_date = COALESCE(?, purchase_date),
                       expiry_date = COALESCE(?, expiry_date)
                 WHERE family_id = ? AND id = ?
                """, purchasePrice, purchasePrice == null ? null : LocalDate.now(),
                expiryDate, familyId, id);
    }

    private String buildWhere(long familyId, ItemFilter filter, List<Object> args) {
        StringBuilder where = new StringBuilder(" WHERE i.family_id = ? ");
        args.add(familyId);
        if (filter.includeArchived()) {
            where.append(" AND i.status <> 'DELETED' ");
        } else {
            where.append(" AND i.status = 'ACTIVE' ");
        }
        if (filter.keyword() != null && !filter.keyword().isBlank()) {
            where.append(" AND (i.name LIKE ? OR i.brand LIKE ? OR i.specification LIKE ?) ");
            String like = "%" + filter.keyword().trim() + "%";
            args.add(like);
            args.add(like);
            args.add(like);
        }
        if (filter.categoryId() != null) {
            where.append(" AND i.category_id = ? ");
            args.add(filter.categoryId());
        }
        if (filter.locationId() != null) {
            where.append(" AND s.location_id = ? ");
            args.add(filter.locationId());
        }
        String stockStatus = filter.stockStatus() == null ? null : filter.stockStatus().toUpperCase();
        if ("NORMAL".equals(stockStatus)) {
            where.append(" AND COALESCE(s.quantity, 0) > COALESCE(i.min_quantity, 0) ");
        } else if ("LOW".equals(stockStatus)) {
            where.append(" AND COALESCE(s.quantity, 0) > 0 "
                    + "AND COALESCE(s.quantity, 0) <= COALESCE(i.min_quantity, 0) ");
        } else if ("OUT".equals(stockStatus)) {
            where.append(" AND COALESCE(s.quantity, 0) <= 0 ");
        }
        return where.toString();
    }

    private String orderBy(String sort) {
        String normalized = sort == null ? "recent" : sort.trim();
        return switch (normalized) {
            case "name" -> " ORDER BY i.name ASC, i.id ASC ";
            case "low" -> " ORDER BY CASE WHEN COALESCE(s.quantity, 0) <= 0 THEN 0 "
                    + "WHEN COALESCE(s.quantity, 0) <= COALESCE(i.min_quantity, 0) THEN 1 ELSE 2 END, "
                    + "i.name ASC ";
            case "expiry" -> " ORDER BY (" + EFFECTIVE_EXPIRY_EXPR + " IS NULL), "
                    + EFFECTIVE_EXPIRY_EXPR + " ASC, i.name ASC ";
            default -> " ORDER BY i.created_at DESC, i.id DESC ";
        };
    }

    private String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    public record ItemData(long categoryId, String name, String brand, String specification,
                           String note, String unit, BigDecimal minQuantity,
                           BigDecimal targetQuantity, BigDecimal defaultUsageAmount,
                           Boolean enableStockAlert, Boolean enableAutoRestock,
                           Boolean enableExpiryAlert, LocalDate purchaseDate,
                           BigDecimal purchasePrice, LocalDate productionDate,
                           Integer shelfLifeDays, LocalDate expiryDate, LocalDate openedDate,
                           Integer openedShelfDays, Boolean enableReplaceAlert,
                           Integer replaceCycleDays, LocalDate lastReplacedDate) {
    }

    public record ItemFilter(String keyword, Long categoryId, Long locationId, String stockStatus,
                             boolean includeArchived, String sort) {
    }

    public record ItemRow(long id, long familyId, long categoryId, String categoryName, String name,
                          String brand, String specification, String note,
                          String unit, BigDecimal minQuantity, BigDecimal targetQuantity,
                          BigDecimal defaultUsageAmount, boolean enableStockAlert,
                          boolean enableAutoRestock, boolean enableExpiryAlert,
                          LocalDate purchaseDate, BigDecimal purchasePrice, LocalDate productionDate,
                          Integer shelfLifeDays, LocalDate expiryDate, LocalDate openedDate,
                          Integer openedShelfDays, boolean enableReplaceAlert,
                          Integer replaceCycleDays, LocalDate lastReplacedDate,
                          String status, long createdBy, LocalDateTime createdAt,
                          LocalDateTime updatedAt, BigDecimal quantity, Long locationId,
                          String locationName, String locationRawPath) {
        static final RowMapper<ItemRow> MAPPER = (rs, rowNum) -> new ItemRow(
                rs.getLong("id"),
                rs.getLong("family_id"),
                rs.getLong("category_id"),
                rs.getString("category_name"),
                rs.getString("name"),
                rs.getString("brand"),
                rs.getString("specification"),
                rs.getString("note"),
                rs.getString("unit"),
                rs.getBigDecimal("min_quantity"),
                rs.getBigDecimal("target_quantity"),
                rs.getBigDecimal("default_usage_amount"),
                rs.getBoolean("enable_stock_alert"),
                rs.getBoolean("enable_auto_restock"),
                rs.getBoolean("enable_expiry_alert"),
                rs.getObject("purchase_date", LocalDate.class),
                rs.getBigDecimal("purchase_price"),
                rs.getObject("production_date", LocalDate.class),
                rs.getObject("shelf_life_days", Integer.class),
                rs.getObject("expiry_date", LocalDate.class),
                rs.getObject("opened_date", LocalDate.class),
                rs.getObject("opened_shelf_days", Integer.class),
                rs.getBoolean("enable_replace_alert"),
                rs.getObject("replace_cycle_days", Integer.class),
                rs.getObject("last_replaced_date", LocalDate.class),
                rs.getString("status"),
                rs.getLong("created_by"),
                rs.getObject("created_at", LocalDateTime.class),
                rs.getObject("updated_at", LocalDateTime.class),
                rs.getBigDecimal("quantity"),
                rs.getObject("location_id", Long.class),
                rs.getString("location_name"),
                rs.getString("location_raw_path"));
    }
}
