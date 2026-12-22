package com.jiawuji.restock.application;

import com.jiawuji.common.error.BizException;
import com.jiawuji.common.error.ErrorCode;
import com.jiawuji.common.util.QuantityPolicy;
import com.jiawuji.inventory.application.InventoryCommandService;
import com.jiawuji.location.application.LocationQueryService;
import com.jiawuji.restock.infrastructure.RestockRepository;
import com.jiawuji.restock.infrastructure.RestockRepository.RestockRow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

/**
 * 单项采购处理器：每个补货项独立事务，一个失败不影响其他项。
 * 必须由此独立 Bean 调用，保证 @Transactional 代理生效。
 */
@Service
public class RestockPurchaseProcessor {

    private final LocationQueryService locationQueryService;
    private final RestockRepository restockRepository;
    private final InventoryCommandService inventoryCommandService;

    public RestockPurchaseProcessor(RestockRepository restockRepository,
                                    InventoryCommandService inventoryCommandService,
                                    LocationQueryService locationQueryService) {
        this.locationQueryService = locationQueryService;
        this.restockRepository = restockRepository;
        this.inventoryCommandService = inventoryCommandService;
    }

    @Transactional
    public PurchaseOutcome purchaseOne(long familyId, long userId, String mode, PurchaseItem request,
                                       String idemKey) {
        RestockRow row = restockRepository.find(familyId, request.id())
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "补货项不存在"));
        if (!"PENDING".equals(row.status())) {
            throw new BizException(ErrorCode.RESTOCK_STATUS_ILLEGAL);
        }
        BigDecimal quantity = request.quantity() == null ? row.quantity() : request.quantity();
        QuantityPolicy.requirePositive(quantity, row.unit());
        Long locationId = request.locationId() == null ? row.locationId() : request.locationId();
        BigDecimal purchasePrice = request.purchasePrice() == null
                ? row.purchasePrice() : request.purchasePrice();

        if ("STOCK".equals(mode)) {
            if (row.itemId() == null) {
                throw new BizException(ErrorCode.RESTOCK_ITEM_INCOMPLETE);
            }
            inventoryCommandService.inbound(familyId, userId, row.itemId(), quantity, locationId,
                    purchasePrice, null, "补货入库", composeKey(idemKey, row.id()), "PURCHASE");
            if (restockRepository.markPurchased(familyId, row.id(), userId, purchasePrice,
                    quantity, locationId, true) == 0) {
                throw new BizException(ErrorCode.RESTOCK_STATUS_ILLEGAL);
            }
            return new PurchaseOutcome(row.id(), row.itemId(), quantity, true);
        }
        if ("MARK_ONLY".equals(mode)) {
            locationQueryService.requireIfPresent(familyId, locationId);
            if (restockRepository.markPurchased(familyId, row.id(), userId, purchasePrice,
                    quantity, locationId, false) == 0) {
                throw new BizException(ErrorCode.RESTOCK_STATUS_ILLEGAL);
            }
            return new PurchaseOutcome(row.id(), row.itemId(), quantity, false);
        }
        throw new BizException(ErrorCode.PARAM_INVALID, "不支持的采购模式：" + mode);
    }

    /** 幂等键按补货项隔离，避免批量采购共用同一键。 */
    public static String composeKey(String idemKey, long restockId) {
        String base = idemKey == null || idemKey.isBlank() ? "restock" : idemKey.trim();
        String composed = restockId + ":" + base;
        return composed.length() > 64 ? composed.substring(0, 64) : composed;
    }

    public record PurchaseItem(Long id, BigDecimal quantity, BigDecimal purchasePrice,
                               Long locationId) {
    }

    public record PurchaseOutcome(long id, Long itemId, BigDecimal quantity, boolean stocked) {
    }
}
