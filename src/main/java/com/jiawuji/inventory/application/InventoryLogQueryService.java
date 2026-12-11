package com.jiawuji.inventory.application;

import com.jiawuji.common.web.PageResult;
import com.jiawuji.inventory.infrastructure.InventoryLogRepository;
import com.jiawuji.inventory.infrastructure.InventoryLogRepository.LogRow;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/** 库存流水只读查询，供物品详情与流水页复用。 */
@Service
public class InventoryLogQueryService {

    private final InventoryLogRepository inventoryLogRepository;

    public InventoryLogQueryService(InventoryLogRepository inventoryLogRepository) {
        this.inventoryLogRepository = inventoryLogRepository;
    }

    public List<LogView> recent(long familyId, long itemId, int limit) {
        return inventoryLogRepository.recent(familyId, itemId, limit).stream()
                .map(InventoryLogQueryService::toView)
                .toList();
    }

    public PageResult<LogView> page(long familyId, long itemId, int page, int size) {
        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(size, 1), 100);
        long total = inventoryLogRepository.count(familyId, itemId);
        List<LogView> list = inventoryLogRepository.page(familyId, itemId,
                        (safePage - 1) * safeSize, safeSize).stream()
                .map(InventoryLogQueryService::toView)
                .toList();
        return PageResult.of(list, total, safePage, safeSize);
    }

    public boolean hasLogs(long familyId, long itemId) {
        return inventoryLogRepository.hasLogs(familyId, itemId);
    }

    private static LogView toView(LogRow row) {
        return new LogView(row.id(), row.action(), row.quantity(), row.beforeQuantity(),
                row.afterQuantity(), row.unit(), row.fromLocationId(), row.toLocationId(),
                row.userId(), row.note(), row.createdAt());
    }

    public record LogView(long id, String action, BigDecimal quantity, BigDecimal beforeQuantity,
                          BigDecimal afterQuantity, String unit, Long fromLocationId,
                          Long toLocationId, long userId, String note, LocalDateTime createdAt) {
    }
}
