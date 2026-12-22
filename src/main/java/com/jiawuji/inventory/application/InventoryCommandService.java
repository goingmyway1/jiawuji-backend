package com.jiawuji.inventory.application;

import com.jiawuji.catalog.application.ItemApplicationService;
import com.jiawuji.catalog.application.ItemApplicationService.ItemSnapshot;
import com.jiawuji.common.error.BizException;
import com.jiawuji.common.error.ErrorCode;
import com.jiawuji.common.util.QuantityPolicy;
import com.jiawuji.common.web.IdempotencyKeys;
import com.jiawuji.config.AppProperties;
import com.jiawuji.inventory.domain.StockState;
import com.jiawuji.inventory.infrastructure.InventoryLogRepository;
import com.jiawuji.inventory.infrastructure.InventoryLogRepository.LogData;
import com.jiawuji.inventory.infrastructure.InventoryLogRepository.LogRow;
import com.jiawuji.inventory.infrastructure.StockRepository;
import com.jiawuji.inventory.infrastructure.StockRepository.StockRow;
import com.jiawuji.location.application.LocationQueryService;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Set;

/** 库存变更唯一入口：所有数量变化都锁库存行、条件更新并写一条流水。 */
@Service
public class InventoryCommandService {

    private static final Set<String> UNDOABLE_ACTIONS =
            Set.of("USE", "DISCARD", "EXPIRED", "INBOUND", "ADJUST");

    private final ItemApplicationService itemApplicationService;
    private final StockRepository stockRepository;
    private final InventoryLogRepository inventoryLogRepository;
    private final LocationQueryService locationQueryService;
    private final ApplicationEventPublisher eventPublisher;
    private final AppProperties properties;

    public InventoryCommandService(ItemApplicationService itemApplicationService,
                                   StockRepository stockRepository,
                                   InventoryLogRepository inventoryLogRepository,
                                   LocationQueryService locationQueryService,
                                   ApplicationEventPublisher eventPublisher,
                                   AppProperties properties) {
        this.itemApplicationService = itemApplicationService;
        this.stockRepository = stockRepository;
        this.inventoryLogRepository = inventoryLogRepository;
        this.locationQueryService = locationQueryService;
        this.eventPublisher = eventPublisher;
        this.properties = properties;
    }

    /** 使用：未传数量时取物品默认使用量。 */
    @Transactional
    public CommandResult use(long familyId, long userId, long itemId, BigDecimal amount,
                             String note, String idemKey) {
        String key = IdempotencyKeys.require(idemKey);
        LogRow replay = inventoryLogRepository.findByIdempotencyKey(familyId, key).orElse(null);
        if (replay != null) {
            return replayResult(familyId, replay);
        }
        ItemSnapshot item = itemApplicationService.requireSnapshot(familyId, itemId);
        BigDecimal usage = amount == null ? item.defaultUsageAmount() : amount;
        QuantityPolicy.requireUsageAmount(usage, item.unit());

        StockRow stock = lockStock(familyId, itemId);
        replay = inventoryLogRepository.findByIdempotencyKey(familyId, key).orElse(null);
        if (replay != null) {
            return replayResult(familyId, replay);
        }
        if (stock.quantity().compareTo(usage) < 0) {
            throw new BizException(ErrorCode.STOCK_NOT_ENOUGH);
        }
        int updated = stockRepository.deduct(stock.id(), familyId, usage);
        if (updated == 0) {
            throw new BizException(ErrorCode.STOCK_NOT_ENOUGH);
        }
        BigDecimal after = stock.quantity().subtract(usage);
        long logId = writeLog(new LogData(familyId, itemId, stock.id(), "USE", usage,
                stock.quantity(), after, item.unit(), stock.locationId(), stock.locationId(),
                userId, note, key));
        publish(familyId, itemId, logId, stock.quantity(), after, item, "USE");
        return new CommandResult(logId, itemId, item.name(), after, item.unit(),
                StockState.of(after, item.minQuantity()).name());
    }

    /** 入库：source=PURCHASE 时自动补货监听器跳过，避免刚买完又生成待购项。 */
    @Transactional
    public CommandResult inbound(long familyId, long userId, long itemId, BigDecimal amount,
                                 Long locationId, BigDecimal purchasePrice, LocalDate expiryDate,
                                 String note, String idemKey, String source) {
        String key = IdempotencyKeys.require(idemKey);
        LogRow replay = inventoryLogRepository.findByIdempotencyKey(familyId, key).orElse(null);
        if (replay != null) {
            return replayResult(familyId, replay);
        }
        ItemSnapshot item = itemApplicationService.requireSnapshot(familyId, itemId);
        QuantityPolicy.requirePositive(amount, item.unit());
        locationQueryService.requireIfPresent(familyId, locationId);

        StockRow stock = lockStock(familyId, itemId);
        replay = inventoryLogRepository.findByIdempotencyKey(familyId, key).orElse(null);
        if (replay != null) {
            return replayResult(familyId, replay);
        }
        BigDecimal before = stock.quantity();
        stockRepository.add(stock.id(), familyId, amount);
        Long newLocation = locationId == null ? stock.locationId() : locationId;
        if (locationId != null) {
            stockRepository.updateLocation(familyId, itemId, locationId);
        }
        BigDecimal after = before.add(amount);
        long logId = writeLog(new LogData(familyId, itemId, stock.id(), "INBOUND", amount,
                before, after, item.unit(), stock.locationId(), newLocation, userId, note, key));
        itemApplicationService.updatePurchaseInfo(familyId, itemId, purchasePrice, expiryDate);
        publish(familyId, itemId, logId, before, after, item, source == null ? "INBOUND" : source);
        return new CommandResult(logId, itemId, item.name(), after, item.unit(),
                StockState.of(after, item.minQuantity()).name());
    }

    /** 盘点调整：直接设定目标数量，必须填写原因。 */
    @Transactional
    public CommandResult adjust(long familyId, long userId, long itemId, BigDecimal targetQuantity,
                                String reason, String idemKey) {
        if (reason == null || reason.isBlank()) {
            throw new BizException(ErrorCode.ADJUST_REASON_REQUIRED);
        }
        String key = IdempotencyKeys.require(idemKey);
        LogRow replay = inventoryLogRepository.findByIdempotencyKey(familyId, key).orElse(null);
        if (replay != null) {
            return replayResult(familyId, replay);
        }
        ItemSnapshot item = itemApplicationService.requireSnapshot(familyId, itemId);
        QuantityPolicy.requireNonNegative(targetQuantity, item.unit());

        StockRow stock = lockStock(familyId, itemId);
        replay = inventoryLogRepository.findByIdempotencyKey(familyId, key).orElse(null);
        if (replay != null) {
            return replayResult(familyId, replay);
        }
        BigDecimal before = stock.quantity();
        stockRepository.setQuantity(stock.id(), familyId, targetQuantity);
        long logId = writeLog(new LogData(familyId, itemId, stock.id(), "ADJUST",
                targetQuantity.subtract(before).abs(), before, targetQuantity, item.unit(),
                stock.locationId(), stock.locationId(), userId, reason.trim(), key));
        publish(familyId, itemId, logId, before, targetQuantity, item, "ADJUST");
        return new CommandResult(logId, itemId, item.name(), targetQuantity, item.unit(),
                StockState.of(targetQuantity, item.minQuantity()).name());
    }

    /** 丢弃：报损，必须填写原因。 */
    @Transactional
    public CommandResult discard(long familyId, long userId, long itemId, BigDecimal amount,
                                 String reason, String idemKey) {
        if (reason == null || reason.isBlank()) {
            throw new BizException(ErrorCode.PARAM_INVALID, "丢弃必须填写原因");
        }
        String key = IdempotencyKeys.require(idemKey);
        LogRow replay = inventoryLogRepository.findByIdempotencyKey(familyId, key).orElse(null);
        if (replay != null) {
            return replayResult(familyId, replay);
        }
        ItemSnapshot item = itemApplicationService.requireSnapshot(familyId, itemId);
        QuantityPolicy.requirePositive(amount, item.unit());

        StockRow stock = lockStock(familyId, itemId);
        replay = inventoryLogRepository.findByIdempotencyKey(familyId, key).orElse(null);
        if (replay != null) {
            return replayResult(familyId, replay);
        }
        if (stock.quantity().compareTo(amount) < 0) {
            throw new BizException(ErrorCode.STOCK_NOT_ENOUGH);
        }
        stockRepository.deduct(stock.id(), familyId, amount);
        BigDecimal after = stock.quantity().subtract(amount);
        long logId = writeLog(new LogData(familyId, itemId, stock.id(), "DISCARD", amount,
                stock.quantity(), after, item.unit(), stock.locationId(), stock.locationId(),
                userId, reason.trim(), key));
        publish(familyId, itemId, logId, stock.quantity(), after, item, "DISCARD");
        return new CommandResult(logId, itemId, item.name(), after, item.unit(),
                StockState.of(after, item.minQuantity()).name());
    }

    /**
     * 过期处理：MARK 仅记录不扣减，USE 记录为过期后仍使用，DISCARD 记录为过期丢弃。
     */
    @Transactional
    public CommandResult expireHandle(long familyId, long userId, long itemId, BigDecimal amount,
                                      String mode, String idemKey) {
        String key = IdempotencyKeys.require(idemKey);
        LogRow replay = inventoryLogRepository.findByIdempotencyKey(familyId, key).orElse(null);
        if (replay != null) {
            return replayResult(familyId, replay);
        }
        ItemSnapshot item = itemApplicationService.requireSnapshot(familyId, itemId);
        String normalized = mode == null || mode.isBlank() ? "DISCARD" : mode.trim().toUpperCase(Locale.ROOT);

        StockRow stock = lockStock(familyId, itemId);
        replay = inventoryLogRepository.findByIdempotencyKey(familyId, key).orElse(null);
        if (replay != null) {
            return replayResult(familyId, replay);
        }
        BigDecimal before = stock.quantity();
        BigDecimal after = before;
        String note;
        if ("MARK".equals(normalized)) {
            note = "过期标记";
        } else if ("USE".equals(normalized) || "DISCARD".equals(normalized)) {
            QuantityPolicy.requirePositive(amount, item.unit());
            if (before.compareTo(amount) < 0) {
                throw new BizException(ErrorCode.STOCK_NOT_ENOUGH);
            }
            stockRepository.deduct(stock.id(), familyId, amount);
            after = before.subtract(amount);
            note = "USE".equals(normalized) ? "过期处理：仍使用" : "过期处理：丢弃";
        } else {
            throw new BizException(ErrorCode.PARAM_INVALID, "不支持的处理方式：" + mode);
        }
        long logId = writeLog(new LogData(familyId, itemId, stock.id(), "EXPIRED",
                before.subtract(after).abs(), before, after, item.unit(), stock.locationId(),
                stock.locationId(), userId, note, key));
        publish(familyId, itemId, logId, before, after, item, "EXPIRED");
        return new CommandResult(logId, itemId, item.name(), after, item.unit(),
                StockState.of(after, item.minQuantity()).name());
    }

    /** 位置移动：数量不变，流水记录原位置与新位置。 */
    @Transactional
    public CommandResult move(long familyId, long userId, long itemId, Long locationId, String idemKey) {
        locationQueryService.requireIfPresent(familyId, locationId);
        ItemSnapshot item = itemApplicationService.requireSnapshot(familyId, itemId);
        StockRow stock = lockStock(familyId, itemId);
        if (java.util.Objects.equals(stock.locationId(), locationId)) {
            return new CommandResult(0L, itemId, item.name(), stock.quantity(), item.unit(),
                    StockState.of(stock.quantity(), item.minQuantity()).name());
        }
        stockRepository.updateLocation(familyId, itemId, locationId);
        long logId = writeLog(new LogData(familyId, itemId, stock.id(), "MOVE", BigDecimal.ZERO,
                stock.quantity(), stock.quantity(), item.unit(), stock.locationId(), locationId,
                userId, "移动位置", idemKey));
        publish(familyId, itemId, logId, stock.quantity(), stock.quantity(), item, "MOVE");
        return new CommandResult(logId, itemId, item.name(), stock.quantity(), item.unit(),
                StockState.of(stock.quantity(), item.minQuantity()).name());
    }

    /** 5 秒内撤销，追加反向流水，不删除原流水。 */
    @Transactional
    public CommandResult undo(long familyId, long userId, long itemId, long logId, String idemKey) {
        // 先锁定库存，再读取流水，避免并发撤销读取锁等待前的旧快照。
        StockRow stock = lockStock(familyId, itemId);
        String marker = "撤销流水#" + logId;
        String key = idemKey == null ? null : IdempotencyKeys.require(idemKey);
        LogRow prior = inventoryLogRepository.findReversal(familyId, itemId, logId).orElse(null);
        if (prior != null) {
            if (key != null && key.equals(prior.idempotencyKey()) && prior.userId() == userId) {
                return replayResult(familyId, prior);
            }
            throw new BizException(ErrorCode.DUPLICATE_REQUEST, "该流水已撤销");
        }
        LogRow original = inventoryLogRepository.find(familyId, itemId, logId)
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "库存流水不存在"));
        if (!UNDOABLE_ACTIONS.contains(original.action())) {
            throw new BizException(ErrorCode.PARAM_INVALID, "该类型流水不支持撤销");
        }
        LocalDateTime deadline = original.createdAt()
                .plusSeconds(properties.getInventory().getUndoWindowSeconds());
        if (deadline.isBefore(LocalDateTime.now())) {
            throw new BizException(ErrorCode.UNDO_WINDOW_EXPIRED);
        }
        ItemSnapshot item = itemApplicationService.requireSnapshot(familyId, itemId);
        BigDecimal before = stock.quantity();
        BigDecimal after;
        switch (original.action()) {
            case "INBOUND" -> {
                if (before.compareTo(original.quantity()) < 0) {
                    throw new BizException(ErrorCode.STOCK_NOT_ENOUGH, "当前库存不足以撤销该入库");
                }
                stockRepository.deduct(stock.id(), familyId, original.quantity());
                after = before.subtract(original.quantity());
            }
            case "ADJUST" -> {
                if (inventoryLogRepository.hasLaterChange(familyId, itemId, logId)) {
                    throw new BizException(ErrorCode.UNDO_STOCK_CHANGED);
                }
                stockRepository.setQuantity(stock.id(), familyId, original.beforeQuantity());
                after = original.beforeQuantity();
            }
            default -> {
                stockRepository.add(stock.id(), familyId, original.quantity());
                after = before.add(original.quantity());
            }
        }
        long reversalId = writeLog(new LogData(familyId, itemId, stock.id(), "REVERSAL",
                original.quantity(), before, after, item.unit(), stock.locationId(),
                stock.locationId(), userId, marker, key), logId);
        publish(familyId, itemId, reversalId, before, after, item, "UNDO");
        return new CommandResult(reversalId, itemId, item.name(), after, item.unit(),
                StockState.of(after, item.minQuantity()).name());
    }

    private StockRow lockStock(long familyId, long itemId) {
        return stockRepository.lockByItemId(familyId, itemId)
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "库存记录不存在"));
    }

    private long writeLog(LogData data) {
        return writeLog(data, null);
    }

    private long writeLog(LogData data, Long reversalOfLogId) {
        try {
            return inventoryLogRepository.create(data, reversalOfLogId);
        } catch (DuplicateKeyException ex) {
            throw new BizException(ErrorCode.DUPLICATE_REQUEST);
        }
    }

    private CommandResult replayResult(long familyId, LogRow log) {
        ItemSnapshot item = itemApplicationService.requireSnapshot(familyId, log.itemId());
        return new CommandResult(log.id(), log.itemId(), item.name(), log.afterQuantity(),
                log.unit(), StockState.of(log.afterQuantity(), item.minQuantity()).name());
    }

    private void publish(long familyId, long itemId, long logId, BigDecimal before, BigDecimal after,
                         ItemSnapshot item, String source) {
        eventPublisher.publishEvent(new StockChangedEvent(familyId, itemId, logId,
                StockState.of(before, item.minQuantity()).name(),
                StockState.of(after, item.minQuantity()).name(), source));
    }

    public record CommandResult(long logId, long itemId, String itemName, BigDecimal quantity,
                                String unit, String stockState) {
    }
}
