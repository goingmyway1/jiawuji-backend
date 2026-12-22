package com.jiawuji.catalog.infrastructure;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@Repository
public class HomeRepository {
    private static final String ACTIVE_ITEMS = """
              FROM item i LEFT JOIN stock s ON s.item_id = i.id AND s.family_id = i.family_id
             WHERE i.family_id = ? AND i.status = 'ACTIVE'
            """;
    private final JdbcTemplate jdbc;

    public HomeRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Counts counts(long familyId, LocalDate cutoff) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) AS total,
                       COUNT(CASE WHEN s.quantity > 0 AND s.quantity <= i.min_quantity THEN 1 END) AS low_count,
                       COUNT(CASE WHEN COALESCE(s.quantity,0) <= 0 THEN 1 END) AS out_count,
                       COUNT(CASE WHEN (%s) <= ? THEN 1 END) AS expiring,
                       (SELECT COUNT(*) FROM category WHERE family_id = ?) AS categories,
                       (SELECT COUNT(*) FROM location WHERE family_id = ?) AS locations,
                       (SELECT COUNT(*) FROM shopping_list_item WHERE family_id = ? AND status = 'PENDING') AS pending
                """.formatted(ItemRepository.EFFECTIVE_EXPIRY_EXPR) + ACTIVE_ITEMS,
                (rs, n) -> new Counts(rs.getLong("total"), rs.getLong("low_count"), rs.getLong("out_count"),
                        rs.getLong("expiring"), rs.getLong("categories"), rs.getLong("locations"), rs.getLong("pending")),
                cutoff, familyId, familyId, familyId, familyId);
    }

    public List<StockPreview> lowStock(long familyId) {
        return jdbc.query("SELECT i.name, i.unit, COALESCE(s.quantity,0) AS qty " + ACTIVE_ITEMS + """
                   AND COALESCE(s.quantity,0) <= COALESCE(i.min_quantity,0)
                 ORDER BY CASE WHEN COALESCE(s.quantity,0) <= 0 THEN 0 ELSE 1 END, i.name, i.id LIMIT 2
                """, (rs, n) -> new StockPreview(rs.getString("name"), rs.getString("unit"),
                rs.getBigDecimal("qty")), familyId);
    }

    public List<ExpiryPreview> expiring(long familyId, LocalDate cutoff) {
        return jdbc.query("""
                SELECT i.name, (%s) AS expires
                  FROM item i WHERE i.family_id = ? AND i.status = 'ACTIVE'
                HAVING expires <= ?
                 ORDER BY expires, i.name, i.id LIMIT 2
                """.formatted(ItemRepository.EFFECTIVE_EXPIRY_EXPR),
                (rs, n) -> new ExpiryPreview(rs.getString("name"), rs.getObject("expires", LocalDate.class)),
                familyId, cutoff);
    }

    public record Counts(long itemTotal, long lowCount, long outCount, long expiringCount,
                         long categoryCount, long locationCount, long pendingCount) {}
    public record StockPreview(String name, String unit, BigDecimal quantity) {}
    public record ExpiryPreview(String name, LocalDate effectiveExpiryDate) {}
}
