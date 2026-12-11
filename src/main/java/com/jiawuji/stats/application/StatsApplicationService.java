package com.jiawuji.stats.application;

import com.jiawuji.stats.infrastructure.StatsRepository;
import com.jiawuji.stats.infrastructure.StatsRepository.ItemRef;
import com.jiawuji.stats.infrastructure.StatsRepository.TopItemRow;
import com.jiawuji.stats.infrastructure.StatsRepository.TrendRow;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 基础统计：支出、物品种类、使用排行、单物品消耗趋势。 */
@Service
public class StatsApplicationService {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter DAY_KEY = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter DAY_LABEL = DateTimeFormatter.ofPattern("MM-dd");

    private final StatsRepository statsRepository;

    public StatsApplicationService(StatsRepository statsRepository) {
        this.statsRepository = statsRepository;
    }

    public Overview overview(long familyId, String range, Long itemId) {
        Range safeRange = Range.of(range);
        LocalDate today = LocalDate.now(ZONE);
        LocalDate startDate = safeRange.start(today);
        LocalDateTime since = startDate.atStartOfDay();

        BigDecimal spend = statsRepository.spend(familyId, startDate, today);
        long itemCount = statsRepository.countActiveItems(familyId);
        List<TopItemRow> topRows = statsRepository.topItems(familyId, since, 5);
        List<TopItem> topItems = topRows.stream()
                .map(row -> new TopItem(row.itemId(), row.name(), row.unit(), row.count(), row.quantity()))
                .toList();

        Long selectedItemId = itemId;
        if (selectedItemId == null && !topRows.isEmpty()) {
            selectedItemId = topRows.get(0).itemId();
        }
        ItemRef item = selectedItemId == null
                ? null
                : statsRepository.findItem(familyId, selectedItemId).orElse(null);
        if (item == null) {
            selectedItemId = null;
        }

        List<TrendPoint> trend = item == null
                ? List.of()
                : buildTrend(familyId, item.id(), startDate, today, safeRange.monthly(), since);

        return new Overview(safeRange.name(), startDate.toString(), spend, true, itemCount, topItems,
                selectedItemId, item == null ? "" : item.name(), item == null ? "" : item.unit(), trend);
    }

    private List<TrendPoint> buildTrend(long familyId, long itemId, LocalDate startDate,
                                        LocalDate today, boolean monthly, LocalDateTime since) {
        List<TrendRow> rows = monthly
                ? statsRepository.trendByMonth(familyId, itemId, since)
                : statsRepository.trendByDay(familyId, itemId, since);
        Map<String, BigDecimal> values = new HashMap<>();
        for (TrendRow row : rows) {
            values.put(row.bucket(), row.amount() == null ? BigDecimal.ZERO : row.amount());
        }

        List<TrendPoint> points = new ArrayList<>();
        if (monthly) {
            YearMonth current = YearMonth.now(ZONE);
            YearMonth cursor = YearMonth.from(startDate);
            while (!cursor.isAfter(current)) {
                String bucket = cursor.toString();
                points.add(new TrendPoint(bucket, cursor.getMonthValue() + "月",
                        values.getOrDefault(bucket, BigDecimal.ZERO)));
                cursor = cursor.plusMonths(1);
            }
        } else {
            LocalDate cursor = startDate;
            while (!cursor.isAfter(today)) {
                String bucket = cursor.format(DAY_KEY);
                points.add(new TrendPoint(bucket, cursor.format(DAY_LABEL),
                        values.getOrDefault(bucket, BigDecimal.ZERO)));
                cursor = cursor.plusDays(1);
            }
        }
        return points;
    }

    public enum Range {
        MONTH, QUARTER, YEAR;

        static Range of(String value) {
            if (value == null) {
                return MONTH;
            }
            try {
                return Range.valueOf(value.trim().toUpperCase());
            } catch (IllegalArgumentException ex) {
                return MONTH;
            }
        }

        LocalDate start(LocalDate today) {
            return switch (this) {
                case MONTH -> today.minusDays(29);
                case QUARTER -> today.minusMonths(3).withDayOfMonth(1);
                case YEAR -> today.minusMonths(11).withDayOfMonth(1);
            };
        }

        boolean monthly() {
            return this != MONTH;
        }
    }

    public record Overview(String range, String startDate, BigDecimal spend, boolean spendIncomplete,
                           long itemCount, List<TopItem> topItems, Long selectedItemId,
                           String selectedItemName, String trendUnit, List<TrendPoint> trend) {
    }

    public record TopItem(long itemId, String name, String unit, long count, BigDecimal quantity) {
    }

    public record TrendPoint(String bucket, String label, BigDecimal amount) {
    }
}
