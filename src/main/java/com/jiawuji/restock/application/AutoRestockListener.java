package com.jiawuji.restock.application;

import com.jiawuji.catalog.application.ItemApplicationService;
import com.jiawuji.catalog.application.ItemStatusChangedEvent;
import com.jiawuji.catalog.application.ItemApplicationService.ItemSnapshot;
import com.jiawuji.common.error.BizException;
import com.jiawuji.inventory.application.StockChangedEvent;
import com.jiawuji.inventory.domain.StockState;
import com.jiawuji.restock.infrastructure.RestockRepository;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;

/**
 * 自动补货监听：库存跌到偏低/缺货且开启自动补货时生成待购项。
 * 采购入库（source=PURCHASE）不触发，避免刚买完又提醒。
 */
@Component
public class AutoRestockListener {

    private static final long SYSTEM_USER = 0L;

    private final RestockRepository restockRepository;
    private final ItemApplicationService itemApplicationService;

    public AutoRestockListener(RestockRepository restockRepository,
                               ItemApplicationService itemApplicationService) {
        this.restockRepository = restockRepository;
        this.itemApplicationService = itemApplicationService;
    }

    @EventListener
    public void onStockChanged(StockChangedEvent event) {
        if (event.isPurchase()) {
            return;
        }
        if (StockState.NORMAL.name().equals(event.afterState())) {
            restockRepository.cancelUntouchedAuto(event.familyId(), event.itemId());
            return;
        }
        evaluate(event.familyId(), event.itemId());
    }

    /** 归档只取消自动待购项，删除取消全部待购项。 */
    @EventListener
    public void onItemStatusChanged(ItemStatusChangedEvent event) {
        if ("ARCHIVED".equals(event.status())) {
            restockRepository.cancelPendingByItem(event.familyId(), event.itemId(), true);
        } else if ("DELETED".equals(event.status())) {
            restockRepository.cancelPendingByItem(event.familyId(), event.itemId(), false);
        }
    }

    private void evaluate(long familyId, long itemId) {
        ItemSnapshot item;
        try {
            item = itemApplicationService.requireSnapshot(familyId, itemId);
        } catch (BizException ex) {
            return;
        }
        if (!"ACTIVE".equals(item.status()) || !item.enableAutoRestock()) {
            return;
        }
        if (StockState.of(item.quantity(), item.minQuantity()) == StockState.NORMAL) {
            return;
        }
        BigDecimal suggested = suggestQuantity(item);
        try {
            restockRepository.create(familyId, itemId, item.name(), "AUTO", suggested, item.unit(),
                    item.locationId(), null, SYSTEM_USER, "库存低于最低库存自动生成");
        } catch (DuplicateKeyException ignored) {
            // 已有待购项，唯一索引保证不会重复
        }
    }

    private BigDecimal suggestQuantity(ItemSnapshot item) {
        BigDecimal current = item.quantity() == null ? BigDecimal.ZERO : item.quantity();
        if (item.targetQuantity() != null) {
            BigDecimal diff = item.targetQuantity().subtract(current);
            return diff.signum() > 0 ? diff : BigDecimal.ONE;
        }
        return BigDecimal.ONE;
    }
}
