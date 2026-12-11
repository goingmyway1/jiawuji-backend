package com.jiawuji.inventory.application;

import com.jiawuji.inventory.infrastructure.InventoryLogRepository;
import com.jiawuji.inventory.infrastructure.StockRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

/** 物品创建时初始化库存行；初始数量大于 0 时同步补一条入库流水。 */
@Service
public class InventoryStockService {

    private final StockRepository stockRepository;
    private final InventoryLogRepository inventoryLogRepository;

    public InventoryStockService(StockRepository stockRepository,
                                 InventoryLogRepository inventoryLogRepository) {
        this.stockRepository = stockRepository;
        this.inventoryLogRepository = inventoryLogRepository;
    }

    @Transactional
    public long createStock(long familyId, long itemId, Long locationId, BigDecimal initialQuantity,
                            String unit, long userId) {
        long stockId = stockRepository.create(familyId, itemId, locationId);
        BigDecimal initial = initialQuantity == null ? BigDecimal.ZERO : initialQuantity;
        if (initial.signum() > 0) {
            stockRepository.add(stockId, familyId, initial);
            inventoryLogRepository.create(new InventoryLogRepository.LogData(
                    familyId, itemId, stockId, "INBOUND", initial, BigDecimal.ZERO, initial,
                    unit, null, locationId, userId, "创建物品初始化库存", null));
        }
        return stockId;
    }
}
