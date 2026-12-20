package com.jiawuji.restock.application;

import com.jiawuji.catalog.application.ItemApplicationService;
import com.jiawuji.catalog.application.ItemApplicationService.ItemSnapshot;
import com.jiawuji.common.context.UserContext;
import com.jiawuji.common.error.BizException;
import com.jiawuji.common.error.ErrorCode;
import com.jiawuji.common.security.ContentSecurityChecker;
import com.jiawuji.common.util.QuantityPolicy;
import com.jiawuji.common.web.IdempotencyKeys;
import com.jiawuji.inventory.application.InventoryCommandService;
import com.jiawuji.location.application.LocationQueryService;
import com.jiawuji.restock.application.RestockPurchaseProcessor.PurchaseItem;
import com.jiawuji.restock.application.RestockPurchaseProcessor.PurchaseOutcome;
import com.jiawuji.restock.infrastructure.RestockRepository;
import com.jiawuji.restock.infrastructure.RestockRepository.RestockRow;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@Service
public class RestockApplicationService {

    private final RestockRepository restockRepository;
    private final ItemApplicationService itemApplicationService;
    private final LocationQueryService locationQueryService;
    private final RestockPurchaseProcessor purchaseProcessor;
    private final InventoryCommandService inventoryCommandService;
    private final ContentSecurityChecker contentSecurityChecker;

    public RestockApplicationService(RestockRepository restockRepository,
                                     ItemApplicationService itemApplicationService,
                                     LocationQueryService locationQueryService,
                                     RestockPurchaseProcessor purchaseProcessor,
                                     InventoryCommandService inventoryCommandService,
                                     ContentSecurityChecker contentSecurityChecker) {
        this.restockRepository = restockRepository;
        this.itemApplicationService = itemApplicationService;
        this.locationQueryService = locationQueryService;
        this.purchaseProcessor = purchaseProcessor;
        this.inventoryCommandService = inventoryCommandService;
        this.contentSecurityChecker = contentSecurityChecker;
    }

    public List<RestockView> list(long familyId, String status) {
        return restockRepository.list(familyId, status).stream().map(this::toView).toList();
    }

    /** 手动添加：关联物品时名称与单位以物品为准，临时项需自带名称与单位。 */
    @Transactional
    public RestockView create(long familyId, long userId, CreateCommand command) {
        BigDecimal quantity = command.quantity();
        if (quantity == null) {
            throw new BizException(ErrorCode.PARAM_INVALID, "采购数量不能为空");
        }
        String name;
        String unit;
        Long locationId = command.locationId();
        if (command.itemId() != null) {
            ItemSnapshot item = itemApplicationService.requireSnapshot(familyId, command.itemId());
            name = item.name();
            unit = item.unit();
            if (locationId == null) {
                locationId = item.locationId();
            }
        } else {
            name = requireText(command.name(), 64, "物品名称不能为空");
            unit = requireText(command.unit(), 16, "单位不能为空");
        }
        contentSecurityChecker.check(name, userId);
        contentSecurityChecker.check(command.note(), userId);
        QuantityPolicy.requirePositive(quantity, unit);
        locationQueryService.requireIfPresent(familyId, locationId);
        try {
            long id = restockRepository.create(familyId, command.itemId(), name, "MANUAL", quantity,
                    unit, locationId, command.purchasePrice(), userId, command.note());
            return toView(require(familyId, id));
        } catch (DuplicateKeyException ex) {
            throw new BizException(ErrorCode.RESTOCK_DUPLICATE, "该物品已存在待购买项，可合并到已有项");
        }
    }

    /** 常备清单缺项一键批量加入待购：已存在于待购清单的同名/同物品项自动跳过。 */
    @Transactional
    public BatchCreateResult batchCreate(long familyId, long userId, List<CreateCommand> commands) {
        if (commands == null || commands.isEmpty()) {
            throw new BizException(ErrorCode.PARAM_INVALID, "请选择要添加的补货项");
        }
        if (commands.size() > 50) {
            throw new BizException(ErrorCode.PARAM_INVALID, "单次批量添加不超过 50 项");
        }
        List<RestockRow> pending = restockRepository.list(familyId, "PENDING");
        Set<Long> existingItemIds = new HashSet<>();
        Set<String> existingNames = new HashSet<>();
        for (RestockRow row : pending) {
            if (row.itemId() != null) {
                existingItemIds.add(row.itemId());
            }
            if (row.name() != null) {
                existingNames.add(row.name().trim().toLowerCase(Locale.ROOT));
            }
        }
        int created = 0;
        int skipped = 0;
        for (CreateCommand cmd : commands) {
            if (cmd.itemId() != null && existingItemIds.contains(cmd.itemId())) {
                skipped += 1;
                continue;
            }
            String normName = cmd.name() == null ? "" : cmd.name().trim().toLowerCase(Locale.ROOT);
            if (cmd.itemId() == null && !normName.isEmpty() && existingNames.contains(normName)) {
                skipped += 1;
                continue;
            }
            try {
                RestockView view = create(familyId, userId, cmd);
                created += 1;
                if (view.itemId() != null) {
                    existingItemIds.add(view.itemId());
                }
                existingNames.add(view.name().trim().toLowerCase(Locale.ROOT));
            } catch (BizException ex) {
                if (ex.getErrorCode() == ErrorCode.RESTOCK_DUPLICATE) {
                    skipped += 1;
                } else {
                    throw ex;
                }
            }
        }
        return new BatchCreateResult(created, skipped);
    }

    @Transactional
    public RestockView update(long familyId, long id, UpdateCommand command) {
        RestockRow row = require(familyId, id);
        if (!"PENDING".equals(row.status())) {
            throw new BizException(ErrorCode.RESTOCK_STATUS_ILLEGAL);
        }
        BigDecimal quantity = command.quantity() == null ? row.quantity() : command.quantity();
        QuantityPolicy.requirePositive(quantity, row.unit());
        BigDecimal purchasePrice = command.purchasePrice() == null
                ? row.purchasePrice() : command.purchasePrice();
        Long locationId = command.locationId() == null ? row.locationId() : command.locationId();
        locationQueryService.requireIfPresent(familyId, locationId);
        String note = command.note() == null ? row.note() : command.note();
        contentSecurityChecker.check(note, UserContext.require());
        if (restockRepository.update(familyId, id, quantity, purchasePrice, locationId, note) == 0) {
            throw new BizException(ErrorCode.RESTOCK_STATUS_ILLEGAL);
        }
        return toView(require(familyId, id));
    }

    @Transactional
    public RestockView cancel(long familyId, long id) {
        require(familyId, id);
        if (restockRepository.cancel(familyId, id) == 0) {
            throw new BizException(ErrorCode.RESTOCK_STATUS_ILLEGAL);
        }
        return toView(require(familyId, id));
    }

    /** 已购未入库项补入库。 */
    @Transactional
    public RestockView stock(long familyId, long userId, long id, String idemKey) {
        String key = IdempotencyKeys.require(idemKey);
        RestockRow row = require(familyId, id);
        if (!"PURCHASED".equals(row.status()) || row.stocked()) {
            throw new BizException(ErrorCode.RESTOCK_STATUS_ILLEGAL);
        }
        if (row.itemId() == null) {
            throw new BizException(ErrorCode.RESTOCK_ITEM_INCOMPLETE);
        }
        inventoryCommandService.inbound(familyId, userId, row.itemId(), row.quantity(),
                row.locationId(), row.purchasePrice(), null, "补货入库",
                RestockPurchaseProcessor.composeKey(key, row.id()), "PURCHASE");
        if (restockRepository.markStocked(familyId, id) == 0) {
            throw new BizException(ErrorCode.RESTOCK_STATUS_ILLEGAL);
        }
        return toView(require(familyId, id));
    }

    /** 批量采购：逐项独立事务，部分失败返回失败清单，不整体回滚。 */
    public PurchaseResponse purchase(long familyId, long userId, String mode, List<PurchaseItem> items,
                                     String idemKey) {
        String key = IdempotencyKeys.require(idemKey);
        String normalized = mode == null ? "" : mode.trim().toUpperCase(Locale.ROOT);
        if (!"STOCK".equals(normalized) && !"MARK_ONLY".equals(normalized)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "采购模式只支持 STOCK 或 MARK_ONLY");
        }
        if (items == null || items.isEmpty()) {
            throw new BizException(ErrorCode.PARAM_INVALID, "请选择需要处理的补货项");
        }
        List<PurchaseOutcome> success = new ArrayList<>();
        List<PurchaseFailure> failed = new ArrayList<>();
        for (PurchaseItem item : items) {
            if (item.id() == null) {
                failed.add(new PurchaseFailure(null, ErrorCode.PARAM_INVALID.getCode(),
                        "补货项 ID 不能为空"));
                continue;
            }
            try {
                success.add(purchaseProcessor.purchaseOne(familyId, userId, normalized, item, key));
            } catch (BizException ex) {
                failed.add(new PurchaseFailure(item.id(), ex.getErrorCode().getCode(), ex.getMessage()));
            } catch (RuntimeException ex) {
                failed.add(new PurchaseFailure(item.id(), 500, "处理失败，请稍后重试"));
            }
        }
        return new PurchaseResponse(success, failed);
    }

    private RestockRow require(long familyId, long id) {
        return restockRepository.find(familyId, id)
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "补货项不存在"));
    }

    private String requireText(String value, int maxLength, String message) {
        if (value == null || value.isBlank()) {
            throw new BizException(ErrorCode.PARAM_INVALID, message);
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new BizException(ErrorCode.PARAM_INVALID, message);
        }
        return trimmed;
    }

    private RestockView toView(RestockRow row) {
        return new RestockView(row.id(), row.itemId(), row.name(), row.source(), row.quantity(),
                row.unit(), row.locationId(), row.purchasePrice(), row.status(), row.stocked(),
                row.createdBy(), row.purchasedBy(), row.purchasedAt(), row.note(),
                row.createdAt(), row.updatedAt());
    }

    public record CreateCommand(Long itemId, String name, BigDecimal quantity, String unit,
                                Long locationId, BigDecimal purchasePrice, String note) {
    }

    public record BatchCreateResult(int createdCount, int skippedCount) {
    }

    public record UpdateCommand(BigDecimal quantity, BigDecimal purchasePrice, Long locationId,
                                String note) {
    }

    public record PurchaseResponse(List<PurchaseOutcome> success, List<PurchaseFailure> failed) {
    }

    public record PurchaseFailure(Long id, int code, String message) {
    }

    public record RestockView(long id, Long itemId, String name, String source, BigDecimal quantity,
                              String unit, Long locationId, BigDecimal purchasePrice, String status,
                              boolean stocked, long createdBy, Long purchasedBy,
                              LocalDateTime purchasedAt, String note, LocalDateTime createdAt,
                              LocalDateTime updatedAt) {
    }
}
