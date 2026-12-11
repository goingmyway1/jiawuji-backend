package com.jiawuji.catalog.infrastructure;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.SimpleJdbcInsert;
import org.springframework.stereotype.Repository;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class CategoryRepository {

    /** 12 个系统预设分类，图标由 icon_key 决定，物品图标继承所属分类。 */
    private static final List<String[]> DEFAULTS = List.of(
            new String[]{"食品饮料", "food", "0"},
            new String[]{"厨房用品", "kitchen", "1"},
            new String[]{"清洁用品", "cleaning", "2"},
            new String[]{"卫生用品", "hygiene", "3"},
            new String[]{"日常用品", "daily", "4"},
            new String[]{"药品与护理", "medicine", "5"},
            new String[]{"宠物用品", "pet", "6"},
            new String[]{"母婴用品", "baby", "7"},
            new String[]{"工具与维修", "tools", "8"},
            new String[]{"电子产品", "electronics", "9"},
            new String[]{"衣物与收纳", "clothing", "10"}
    );

    private static final String COLUMNS =
            "id, family_id, name, icon_key, sort_order, is_default, is_protected";

    private final JdbcTemplate jdbc;
    private final SimpleJdbcInsert insert;

    public CategoryRepository(JdbcTemplate jdbc, DataSource dataSource) {
        this.jdbc = jdbc;
        this.insert = new SimpleJdbcInsert(dataSource)
                .withTableName("category")
                .usingColumns("family_id", "name", "icon_key", "sort_order", "is_default", "is_protected")
                .usingGeneratedKeyColumns("id");
    }

    /** 创建家庭时复制预设分类，「其他」为保护分类不可删除。 */
    public void seedDefaults(long familyId) {
        List<Object[]> rows = new ArrayList<>();
        for (String[] item : DEFAULTS) {
            rows.add(new Object[]{familyId, item[0], item[1], Integer.parseInt(item[2]), 1, 0});
        }
        rows.add(new Object[]{familyId, "其他", "other", DEFAULTS.size(), 1, 1});
        jdbc.batchUpdate("""
                INSERT INTO category(family_id, name, icon_key, sort_order, is_default, is_protected)
                VALUES (?, ?, ?, ?, ?, ?)
                """, rows);
    }

    public List<CategoryRow> list(long familyId) {
        return jdbc.query("""
                SELECT c.id, c.family_id, c.name, c.icon_key, c.sort_order, c.is_default, c.is_protected,
                       (SELECT COUNT(*) FROM item i
                         WHERE i.family_id = c.family_id AND i.category_id = c.id
                           AND i.status <> 'DELETED') AS item_count
                  FROM category c
                 WHERE c.family_id = ?
                 ORDER BY c.sort_order, c.id
                """, CategoryRow.MAPPER, familyId);
    }

    public Optional<CategoryRow> find(long familyId, long id) {
        return jdbc.query("""
                SELECT c.id, c.family_id, c.name, c.icon_key, c.sort_order, c.is_default, c.is_protected,
                       (SELECT COUNT(*) FROM item i
                         WHERE i.family_id = c.family_id AND i.category_id = c.id
                           AND i.status <> 'DELETED') AS item_count
                  FROM category c
                 WHERE c.family_id = ? AND c.id = ?
                """, CategoryRow.MAPPER, familyId, id).stream().findFirst();
    }

    public long create(long familyId, String name, String iconKey, int sortOrder) {
        Map<String, Object> params = new HashMap<>();
        params.put("family_id", familyId);
        params.put("name", name);
        params.put("icon_key", iconKey);
        params.put("sort_order", sortOrder);
        params.put("is_default", 0);
        params.put("is_protected", 0);
        return insert.executeAndReturnKey(params).longValue();
    }

    public void update(long familyId, long id, String name, String iconKey, int sortOrder) {
        jdbc.update("UPDATE category SET name = ?, icon_key = ?, sort_order = ? "
                + "WHERE family_id = ? AND id = ?", name, iconKey, sortOrder, familyId, id);
    }

    public void delete(long familyId, long id) {
        jdbc.update("DELETE FROM category WHERE family_id = ? AND id = ?", familyId, id);
    }

    public int countItems(long familyId, long categoryId) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM item "
                        + "WHERE family_id = ? AND category_id = ? AND status <> 'DELETED'",
                Integer.class, familyId, categoryId);
        return count == null ? 0 : count;
    }

    public int maxSortOrder(long familyId) {
        Integer max = jdbc.queryForObject("SELECT COALESCE(MAX(sort_order), -1) FROM category WHERE family_id = ?",
                Integer.class, familyId);
        return max == null ? -1 : max;
    }

    public record CategoryRow(long id, long familyId, String name, String iconKey, int sortOrder,
                              boolean isDefault, boolean isProtected, int itemCount) {
        static final RowMapper<CategoryRow> MAPPER = (rs, rowNum) -> new CategoryRow(
                rs.getLong("id"),
                rs.getLong("family_id"),
                rs.getString("name"),
                rs.getString("icon_key"),
                rs.getInt("sort_order"),
                rs.getBoolean("is_default"),
                rs.getBoolean("is_protected"),
                rs.getInt("item_count"));
    }
}
