package com.jiawuji.catalog.application;

import com.jiawuji.catalog.application.ItemApplicationService.ItemDetail;
import com.jiawuji.catalog.application.ItemApplicationService.ItemSnapshot;
import com.jiawuji.catalog.infrastructure.ItemRepository;
import com.jiawuji.common.error.BizException;
import com.jiawuji.common.error.ErrorCode;
import com.jiawuji.inventory.application.InventoryCommandService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;

/** 耗材周期换新：支持更新上次换新日期并在同一事务内按需扣减备用库存。 */
@Service
public class ItemLifecycleApplicationService {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final ItemApplicationService itemApplicationService;
    private final ItemRepository itemRepository;
    private final InventoryCommandService inventoryCommandService;

    public ItemLifecycleApplicationService(ItemApplicationService itemApplicationService,
                                           ItemRepository itemRepository,
                                           InventoryCommandService inventoryCommandService) {
        this.itemApplicationService = itemApplicationService;
        this.itemRepository = itemRepository;
        this.inventoryCommandService = inventoryCommandService;
    }

    @Transactional
    public ItemDetail replace(long familyId, long userId, long itemId, LocalDate replacedDate,
                              boolean deductStock, String idemKey) {
        ItemSnapshot snapshot = itemApplicationService.requireSnapshot(familyId, itemId);
        if ("ARCHIVED".equals(snapshot.status())) {
            throw new BizException(ErrorCode.PARAM_INVALID, "已归档物品不可操作");
        }
        LocalDate targetDate = replacedDate == null ? LocalDate.now(ZONE) : replacedDate;
        itemRepository.markReplaced(familyId, itemId, targetDate);
        if (deductStock && snapshot.quantity() != null
                && snapshot.quantity().compareTo(BigDecimal.ONE) >= 0) {
            inventoryCommandService.use(familyId, userId, itemId, BigDecimal.ONE,
                    "耗材定期换新", idemKey);
        }
        return itemApplicationService.detail(familyId, itemId);
    }
}
