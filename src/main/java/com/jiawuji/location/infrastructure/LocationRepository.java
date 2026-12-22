package com.jiawuji.location.infrastructure;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.SimpleJdbcInsert;
import org.springframework.stereotype.Repository;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class LocationRepository {

    private static final String COLUMNS =
            "id, family_id, parent_id, name, type, path, depth, description, sort_order";

    private static final String ITEM_COUNT_JOIN = """
            FROM stock s
            JOIN item i ON i.id = s.item_id AND i.family_id = s.family_id
            WHERE s.family_id = ? AND i.status <> 'DELETED'
            """;

    private final JdbcTemplate jdbc;
    private final SimpleJdbcInsert insert;

    public LocationRepository(JdbcTemplate jdbc, DataSource dataSource) {
        this.jdbc = jdbc;
        this.insert = new SimpleJdbcInsert(dataSource)
                .withTableName("location")
                .usingColumns("family_id", "parent_id", "name", "type", "path", "depth",
                        "description", "sort_order")
                .usingGeneratedKeyColumns("id");
    }

    /** 先占位插入拿到自增 ID，再由调用方补全物化路径。 */
    public long create(long familyId, Long parentId, String name, String type, int depth,
                       String description, int sortOrder) {
        Map<String, Object> params = new HashMap<>();
        params.put("family_id", familyId);
        params.put("parent_id", parentId);
        params.put("name", name);
        params.put("type", type);
        params.put("path", "");
        params.put("depth", depth);
        params.put("description", description == null ? "" : description);
        params.put("sort_order", sortOrder);
        return insert.executeAndReturnKey(params).longValue();
    }

    public void updatePath(long familyId, long id, String path) {
        jdbc.update("UPDATE location SET path = ? WHERE family_id = ? AND id = ?", path, familyId, id);
    }

    public Optional<LocationRow> findById(long familyId, long id) {
        return jdbc.query("SELECT " + COLUMNS + " FROM location WHERE family_id = ? AND id = ?",
                LocationRow.MAPPER, familyId, id).stream().findFirst();
    }

    public Optional<LocationRow> findByParentAndName(long familyId, Long parentId, String name) {
        if (parentId == null) {
            return jdbc.query("SELECT " + COLUMNS + " FROM location "
                            + "WHERE family_id = ? AND parent_id IS NULL AND name = ? LIMIT 1",
                    LocationRow.MAPPER, familyId, name).stream().findFirst();
        }
        return jdbc.query("SELECT " + COLUMNS + " FROM location "
                        + "WHERE family_id = ? AND parent_id = ? AND name = ? LIMIT 1",
                LocationRow.MAPPER, familyId, parentId, name).stream().findFirst();
    }

    public List<LocationRow> listAll(long familyId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM location "
                        + "WHERE family_id = ? ORDER BY parent_id, sort_order, id",
                LocationRow.MAPPER, familyId);
    }

    public List<LocationRow> listTopLevel(long familyId, String type) {
        if (type == null || type.isBlank()) {
            return jdbc.query("SELECT " + COLUMNS + " FROM location "
                    + "WHERE family_id = ? AND parent_id IS NULL ORDER BY sort_order, id",
                    LocationRow.MAPPER, familyId);
        }
        return jdbc.query("SELECT " + COLUMNS + " FROM location "
                        + "WHERE family_id = ? AND parent_id IS NULL AND type = ? ORDER BY sort_order, id",
                LocationRow.MAPPER, familyId, type);
    }

    public List<LocationRow> listChildren(long familyId, long parentId, String type) {
        if (type == null || type.isBlank()) {
            return jdbc.query("SELECT " + COLUMNS + " FROM location "
                            + "WHERE family_id = ? AND parent_id = ? ORDER BY sort_order, id",
                    LocationRow.MAPPER, familyId, parentId);
        }
        return jdbc.query("SELECT " + COLUMNS + " FROM location "
                        + "WHERE family_id = ? AND parent_id = ? AND type = ? ORDER BY sort_order, id",
                LocationRow.MAPPER, familyId, parentId, type);
    }

    public List<LocationRow> listDescendants(long familyId, String path, long excludeId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM location "
                        + "WHERE family_id = ? AND path LIKE CONCAT(?, '%') AND id <> ? ORDER BY path",
                LocationRow.MAPPER, familyId, path, excludeId);
    }

    public List<LocationRow> findByIds(long familyId, List<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        String placeholders = String.join(",", Collections.nCopies(ids.size(), "?"));
        List<Object> args = new ArrayList<>();
        args.add(familyId);
        args.addAll(ids);
        return jdbc.query("SELECT " + COLUMNS + " FROM location WHERE family_id = ? AND id IN ("
                + placeholders + ")", LocationRow.MAPPER, args.toArray());
    }

    public int countChildren(long familyId, long id) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM location WHERE family_id = ? AND parent_id = ?",
                Integer.class, familyId, id);
        return count == null ? 0 : count;
    }

    public int countItems(long familyId, long locationId) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) " + ITEM_COUNT_JOIN
                + " AND s.location_id = ?", Integer.class, familyId, locationId);
        return count == null ? 0 : count;
    }

    public Map<Long, Integer> countItemsByLocation(long familyId) {
        Map<Long, Integer> counts = new HashMap<>();
        jdbc.query("SELECT s.location_id AS location_id, COUNT(*) AS cnt " + ITEM_COUNT_JOIN
                        + " AND s.location_id IS NOT NULL GROUP BY s.location_id",
                rs -> {
                    counts.put(rs.getLong("location_id"), rs.getInt("cnt"));
                },
                familyId);
        return counts;
    }

    public Map<Long, Integer> countChildrenByParent(long familyId) {
        Map<Long, Integer> counts = new HashMap<>();
        jdbc.query("SELECT parent_id, COUNT(*) AS cnt FROM location "
                        + "WHERE family_id = ? AND parent_id IS NOT NULL GROUP BY parent_id",
                rs -> {
                    counts.put(rs.getLong("parent_id"), rs.getInt("cnt"));
                },
                familyId);
        return counts;
    }

    /** 子树（含自身）内物品数与状态统计。 */
    public SubtreeStats subtreeStats(long familyId, String path) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) AS item_count,
                       COALESCE(SUM(CASE WHEN s.quantity <= 0 THEN 1 ELSE 0 END), 0) AS out_count,
                       COALESCE(SUM(CASE WHEN s.quantity > 0
                                          AND s.quantity <= COALESCE(i.min_quantity, 0)
                                         THEN 1 ELSE 0 END), 0) AS low_count
                """ + ITEM_COUNT_JOIN + """
                  AND s.location_id IS NOT NULL
                  AND s.location_id IN (SELECT l.id FROM location l
                                         WHERE l.family_id = ? AND l.path LIKE CONCAT(?, '%'))
                """, (rs, rowNum) -> new SubtreeStats(
                rs.getInt("item_count"), rs.getInt("low_count"), rs.getInt("out_count")),
                familyId, familyId, path);
    }

    public List<LocationItemRow> listItems(long familyId, long locationId) {
        return jdbc.query("""
                SELECT i.id AS item_id, i.name, i.unit, s.quantity,
                       COALESCE(i.min_quantity, 0) AS min_quantity,
                       CASE
                         WHEN i.expiry_date IS NOT NULL AND i.opened_date IS NOT NULL AND COALESCE(i.opened_shelf_days, 0) > 0
                           THEN LEAST(i.expiry_date, DATE_ADD(i.opened_date, INTERVAL i.opened_shelf_days DAY))
                         WHEN i.opened_date IS NOT NULL AND COALESCE(i.opened_shelf_days, 0) > 0
                           THEN DATE_ADD(i.opened_date, INTERVAL i.opened_shelf_days DAY)
                         ELSE i.expiry_date
                       END AS expiry_date
                  FROM stock s
                  JOIN item i ON i.id = s.item_id AND i.family_id = s.family_id
                 WHERE s.family_id = ? AND s.location_id = ? AND i.status <> 'DELETED'
                 ORDER BY CASE WHEN s.quantity <= 0 THEN 0
                               WHEN s.quantity <= COALESCE(i.min_quantity, 0) THEN 1
                               ELSE 2 END,
                          i.name
                """, LocationItemRow.MAPPER, familyId, locationId);
    }

    public Integer maxDepthInSubtree(long familyId, String path) {
        return jdbc.queryForObject("SELECT MAX(depth) FROM location "
                + "WHERE family_id = ? AND path LIKE CONCAT(?, '%')", Integer.class, familyId, path);
    }

    /** 批量把子树 path 前缀替换为新路径，同时平移 depth。 */
    public void moveSubtree(long familyId, long id, Long newParentId, String oldPath,
                            String newPath, int depthDelta) {
        jdbc.update("""
                UPDATE location
                   SET path = CONCAT(?, SUBSTRING(path, ?)), depth = depth + ?
                 WHERE family_id = ? AND path LIKE CONCAT(?, '%') AND id <> ?
                """, newPath, oldPath.length() + 1, depthDelta, familyId, oldPath, id);
        jdbc.update("""
                UPDATE location
                   SET parent_id = ?, path = ?, depth = depth + ?
                 WHERE family_id = ? AND id = ?
                """, newParentId, newPath, depthDelta, familyId, id);
    }

    public void updateBasic(long familyId, long id, String name, String type, String description,
                            int sortOrder) {
        jdbc.update("""
                UPDATE location
                   SET name = ?, type = ?, description = ?, sort_order = ?
                 WHERE family_id = ? AND id = ?
                """, name, type, description, sortOrder, familyId, id);
    }

    public void moveItems(long familyId, long fromLocationId, Long toLocationId) {
        jdbc.update("UPDATE stock SET location_id = ? WHERE family_id = ? AND location_id = ?",
                toLocationId, familyId, fromLocationId);
    }

    public void delete(long familyId, long id) {
        jdbc.update("DELETE FROM location WHERE family_id = ? AND id = ?", familyId, id);
    }

    public record LocationRow(long id, long familyId, Long parentId, String name, String type,
                              String path, int depth, String description,
                              int sortOrder) {
        static final RowMapper<LocationRow> MAPPER = (rs, rowNum) -> new LocationRow(
                rs.getLong("id"),
                rs.getLong("family_id"),
                rs.getObject("parent_id", Long.class),
                rs.getString("name"),
                rs.getString("type"),
                rs.getString("path"),
                rs.getInt("depth"),
                rs.getString("description"),
                rs.getInt("sort_order"));
    }

    public record SubtreeStats(int itemCount, int lowCount, int outCount) {
    }

    public record LocationItemRow(long itemId, String name, String unit, BigDecimal quantity,
                                  BigDecimal minQuantity, LocalDate expiryDate) {
        static final RowMapper<LocationItemRow> MAPPER = (rs, rowNum) -> new LocationItemRow(
                rs.getLong("item_id"),
                rs.getString("name"),
                rs.getString("unit"),
                rs.getBigDecimal("quantity"),
                rs.getBigDecimal("min_quantity"),
                rs.getObject("expiry_date", LocalDate.class));
    }
}
