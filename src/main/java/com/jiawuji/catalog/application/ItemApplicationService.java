package com.jiawuji.catalog.application;

import com.jiawuji.catalog.infrastructure.CategoryRepository;
import com.jiawuji.catalog.infrastructure.ItemRepository;
import com.jiawuji.catalog.infrastructure.ItemRepository.ItemData;
import com.jiawuji.catalog.infrastructure.ItemRepository.ItemFilter;
import com.jiawuji.catalog.infrastructure.ItemRepository.ItemRow;
import com.jiawuji.common.context.UserContext;
import com.jiawuji.common.error.BizException;
import com.jiawuji.common.error.ErrorCode;
import com.jiawuji.common.security.ContentSecurityChecker;
import com.jiawuji.common.util.QuantityPolicy;
import com.jiawuji.common.web.PageResult;
import com.jiawuji.inventory.application.InventoryLogQueryService;
import com.jiawuji.inventory.application.InventoryLogQueryService.LogView;
import com.jiawuji.inventory.application.InventoryStockService;
import com.jiawuji.inventory.domain.StockState;
import com.jiawuji.location.application.LocationQueryService;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service
public class ItemApplicationService {

    private static final List<String> ADMIN_ROLES = List.of("OWNER", "ADMIN");
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final ItemRepository itemRepository;
    private final CategoryRepository categoryRepository;
    private final InventoryStockService inventoryStockService;
    private final InventoryLogQueryService inventoryLogQueryService;
    private final LocationQueryService locationQueryService;
    private final ApplicationEventPublisher eventPublisher;
    private final ContentSecurityChecker contentSecurityChecker;

    public ItemApplicationService(ItemRepository itemRepository,
                                  CategoryRepository categoryRepository,
                                  InventoryStockService inventoryStockService,
                                  InventoryLogQueryService inventoryLogQueryService,
                                  LocationQueryService locationQueryService,
                                  ApplicationEventPublisher eventPublisher,
                                  ContentSecurityChecker contentSecurityChecker) {
        this.itemRepository = itemRepository;
        this.categoryRepository = categoryRepository;
        this.inventoryStockService = inventoryStockService;
        this.inventoryLogQueryService = inventoryLogQueryService;
        this.locationQueryService = locationQueryService;
        this.eventPublisher = eventPublisher;
        this.contentSecurityChecker = contentSecurityChecker;
    }

    public PageResult<ItemSummary> list(long familyId, ItemFilter filter, int page, int size) {
        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(size, 1), 100);
        long total = itemRepository.count(familyId, filter);
        List<ItemRow> rows = itemRepository.list(familyId, filter,
                (safePage - 1) * safeSize, safeSize);
        Map<String, List<String>> pathNamesMap = locationQueryService.batchPathNames(
                familyId,
                rows.stream().map(ItemRow::locationRawPath).filter(Objects::nonNull).toList());
        List<ItemSummary> list = rows.stream()
                .map(row -> toSummary(row, resolvePathNames(row, pathNamesMap)))
                .toList();
        return PageResult.of(list, total, safePage, safeSize);
    }

    public ItemDetail detail(long familyId, long itemId) {
        ItemRow row = requireRow(familyId, itemId);
        List<LogView> recentLogs = inventoryLogQueryService.recent(familyId, itemId, 2);
        return toDetail(familyId, row, recentLogs);
    }

    @Transactional
    public ItemDetail create(long familyId, long userId, ItemCommand command) {
        contentSecurityChecker.check(command.name(), userId);
        ItemData data = validate(familyId, command);
        locationQueryService.requireIfPresent(familyId, command.locationId());
        BigDecimal initialQuantity = command.initialQuantity() == null
                ? BigDecimal.ZERO : command.initialQuantity();
        QuantityPolicy.requireNonNegative(initialQuantity, data.unit());

        long itemId = itemRepository.create(familyId, data, userId);
        inventoryStockService.createStock(familyId, itemId, command.locationId(),
                initialQuantity, data.unit(), userId);
        return detail(familyId, itemId);
    }

    @Transactional
    public ItemDetail update(long familyId, long itemId, ItemCommand command) {
        contentSecurityChecker.check(command.name(), UserContext.require());
        ItemRow current = requireRow(familyId, itemId);
        ItemData data = validate(familyId, command);
        if (!current.unit().equals(data.unit()) && inventoryLogQueryService.hasLogs(familyId, itemId)) {
            throw new BizException(ErrorCode.UNIT_LOCKED);
        }
        itemRepository.update(familyId, itemId, data);
        return detail(familyId, itemId);
    }

    /** 标记今日开封并设置开封后有效天数（PAO）。 */
    @Transactional
    public ItemDetail markOpened(long familyId, long itemId, LocalDate openedDate, Integer openedShelfDays) {
        ItemRow current = requireRow(familyId, itemId);
        if ("ARCHIVED".equals(current.status())) {
            throw new BizException(ErrorCode.PARAM_INVALID, "已归档物品不可操作");
        }
        if (openedShelfDays != null && openedShelfDays < 0) {
            throw new BizException(ErrorCode.PARAM_INVALID, "开封有效天数不能为负数");
        }
        LocalDate targetDate = openedDate == null ? LocalDate.now(ZONE) : openedDate;
        boolean enableAlert = openedShelfDays != null && openedShelfDays > 0;
        itemRepository.markOpened(familyId, itemId, targetDate, openedShelfDays, enableAlert);
        return detail(familyId, itemId);
    }

    /** 归档后不参与预警与自动补货，自动待购项由补货模块监听取消。 */
    @Transactional
    public void archive(long familyId, long itemId) {
        ItemRow current = requireRow(familyId, itemId);
        if (!"ARCHIVED".equals(current.status())) {
            itemRepository.updateStatus(familyId, itemId, "ARCHIVED");
            eventPublisher.publishEvent(new ItemStatusChangedEvent(familyId, itemId, "ARCHIVED"));
        }
    }

    @Transactional
    public void restore(long familyId, long itemId) {
        ItemRow current = requireRow(familyId, itemId);
        if ("ARCHIVED".equals(current.status())) {
            itemRepository.updateStatus(familyId, itemId, "ACTIVE");
            eventPublisher.publishEvent(new ItemStatusChangedEvent(familyId, itemId, "ACTIVE"));
        }
    }

    /** 软删除，仅管理员或创建者；关联待购项由补货模块监听取消。 */
    @Transactional
    public void delete(long familyId, long itemId, long userId, String role) {
        ItemRow current = requireRow(familyId, itemId);
        if (!ADMIN_ROLES.contains(role) && current.createdBy() != userId) {
            throw new BizException(ErrorCode.FORBIDDEN);
        }
        itemRepository.updateStatus(familyId, itemId, "DELETED");
        eventPublisher.publishEvent(new ItemStatusChangedEvent(familyId, itemId, "DELETED"));
    }

    /** 库存模块读取物品定义，返回操作所需快照。 */
    public ItemSnapshot requireSnapshot(long familyId, long itemId) {
        ItemRow row = requireRow(familyId, itemId);
        return new ItemSnapshot(row.id(), row.familyId(), row.categoryId(), row.name(), row.unit(),
                row.minQuantity(), row.targetQuantity(), row.defaultUsageAmount(),
                row.enableStockAlert(), row.enableAutoRestock(), row.status(), row.quantity(),
                row.locationId());
    }

    /** 入库时同步刷新采购价格与到期日期。 */
    public void updatePurchaseInfo(long familyId, long itemId, BigDecimal purchasePrice,
                                   LocalDate expiryDate) {
        itemRepository.updatePurchaseInfo(familyId, itemId, purchasePrice, expiryDate);
    }

    public static LocalDate computeEffectiveExpiry(LocalDate expiryDate, LocalDate openedDate,
                                                   Integer openedShelfDays) {
        LocalDate paoExpiry = (openedDate != null && openedShelfDays != null && openedShelfDays > 0)
                ? openedDate.plusDays(openedShelfDays)
                : null;
        if (expiryDate != null && paoExpiry != null) {
            return expiryDate.isBefore(paoExpiry) ? expiryDate : paoExpiry;
        }
        return expiryDate != null ? expiryDate : paoExpiry;
    }

    public static LocalDate computeNextReplaceDate(boolean enableReplaceAlert, LocalDate lastReplacedDate,
                                                   Integer replaceCycleDays) {
        if (!enableReplaceAlert || lastReplacedDate == null || replaceCycleDays == null
                || replaceCycleDays <= 0) {
            return null;
        }
        return lastReplacedDate.plusDays(replaceCycleDays);
    }

    private ItemRow requireRow(long familyId, long itemId) {
        ItemRow row = itemRepository.find(familyId, itemId)
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "物品不存在"));
        if ("DELETED".equals(row.status())) {
            throw new BizException(ErrorCode.NOT_FOUND, "物品已删除");
        }
        return row;
    }

    private ItemData validate(long familyId, ItemCommand command) {
        if (command.categoryId() == null) {
            throw new BizException(ErrorCode.PARAM_INVALID, "分类不能为空");
        }
        categoryRepository.find(familyId, command.categoryId())
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "分类不存在"));
        String name = requireText(command.name(), 64, "物品名称不能为空", "物品名称过长");
        String unit = requireText(command.unit(), 16, "单位不能为空", "单位过长");
        String brand = normalizeText(command.brand(), 64, "品牌过长");
        String specification = normalizeText(command.specification(), 64, "规格过长");
        String note = normalizeText(command.note(), 255, "备注过长");

        BigDecimal minQuantity = command.minQuantity();
        BigDecimal targetQuantity = command.targetQuantity();
        QuantityPolicy.requireNonNegative(minQuantity, unit);
        QuantityPolicy.requireNonNegative(targetQuantity, unit);
        if (minQuantity != null && targetQuantity != null && targetQuantity.compareTo(minQuantity) < 0) {
            throw new BizException(ErrorCode.PARAM_INVALID, "目标库存不能小于最低库存");
        }
        BigDecimal defaultUsageAmount = command.defaultUsageAmount() == null
                ? BigDecimal.ONE : command.defaultUsageAmount();
        QuantityPolicy.requireUsageAmount(defaultUsageAmount, unit);

        LocalDate expiryDate = command.expiryDate();
        if (expiryDate == null && command.productionDate() != null && command.shelfLifeDays() != null) {
            expiryDate = command.productionDate().plusDays(command.shelfLifeDays());
        }
        if (command.shelfLifeDays() != null && command.shelfLifeDays() < 0) {
            throw new BizException(ErrorCode.PARAM_INVALID, "保质期天数不能为负数");
        }
        if (command.openedShelfDays() != null && command.openedShelfDays() < 0) {
            throw new BizException(ErrorCode.PARAM_INVALID, "开封有效天数不能为负数");
        }
        LocalDate effectiveExpiry = computeEffectiveExpiry(expiryDate, command.openedDate(),
                command.openedShelfDays());
        boolean expiryAlert = command.enableExpiryAlert() != null && command.enableExpiryAlert();
        if (expiryAlert && effectiveExpiry == null) {
            throw new BizException(ErrorCode.PARAM_INVALID, "开启保质期管理后需填写到期日期或开封有效期");
        }
        if (command.purchasePrice() != null && command.purchasePrice().signum() < 0) {
            throw new BizException(ErrorCode.PARAM_INVALID, "购买价格不能为负数");
        }
        boolean replaceAlert = command.enableReplaceAlert() != null && command.enableReplaceAlert();
        if (command.replaceCycleDays() != null && command.replaceCycleDays() < 0) {
            throw new BizException(ErrorCode.PARAM_INVALID, "更换周期天数不能为负数");
        }
        if (replaceAlert && (command.replaceCycleDays() == null || command.replaceCycleDays() <= 0)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "开启定期更换提醒后请填写更换周期天数");
        }
        LocalDate lastReplacedDate = command.lastReplacedDate();
        if (replaceAlert && lastReplacedDate == null) {
            lastReplacedDate = LocalDate.now(ZONE);
        }
        return new ItemData(command.categoryId(), name, brand, specification, note, unit,
                minQuantity, targetQuantity, defaultUsageAmount, command.enableStockAlert(),
                command.enableAutoRestock(), command.enableExpiryAlert(), command.purchaseDate(),
                command.purchasePrice(), command.productionDate(), command.shelfLifeDays(),
                expiryDate, command.openedDate(), command.openedShelfDays(),
                replaceAlert, command.replaceCycleDays(), lastReplacedDate);
    }

    private String requireText(String value, int maxLength, String emptyMessage, String tooLongMessage) {
        if (value == null || value.isBlank()) {
            throw new BizException(ErrorCode.PARAM_INVALID, emptyMessage);
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new BizException(ErrorCode.PARAM_INVALID, tooLongMessage);
        }
        return trimmed;
    }

    private String normalizeText(String value, int maxLength, String tooLongMessage) {
        if (value == null) {
            return "";
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new BizException(ErrorCode.PARAM_INVALID, tooLongMessage);
        }
        return trimmed;
    }

    private List<String> resolvePathNames(ItemRow row, Map<String, List<String>> pathNamesMap) {
        if (row.locationRawPath() != null) {
            List<String> names = pathNamesMap.get(row.locationRawPath());
            if (names != null && !names.isEmpty()) {
                return names;
            }
        }
        return row.locationName() != null && !row.locationName().isBlank()
                ? List.of(row.locationName())
                : List.of();
    }

    private ItemSummary toSummary(ItemRow row, List<String> locationPath) {
        LocalDate effectiveExpiry = computeEffectiveExpiry(row.expiryDate(), row.openedDate(),
                row.openedShelfDays());
        LocalDate nextReplace = computeNextReplaceDate(row.enableReplaceAlert(),
                row.lastReplacedDate(), row.replaceCycleDays());
        return new ItemSummary(row.id(), row.name(), row.brand(), row.categoryId(),
                row.categoryName(), row.unit(), row.quantity(), row.minQuantity(),
                row.targetQuantity(), row.defaultUsageAmount(),
                StockState.of(row.quantity(), row.minQuantity()).name(), row.locationId(),
                row.locationName(), locationPath, row.expiryDate(), effectiveExpiry,
                row.openedDate() != null, row.openedDate(), row.openedShelfDays(),
                row.enableReplaceAlert(), row.replaceCycleDays(), row.lastReplacedDate(),
                nextReplace, row.status(), row.updatedAt());
    }

    private ItemDetail toDetail(long familyId, ItemRow row, List<LogView> recentLogs) {
        LocalDate effectiveExpiry = computeEffectiveExpiry(row.expiryDate(), row.openedDate(),
                row.openedShelfDays());
        LocalDate nextReplace = computeNextReplaceDate(row.enableReplaceAlert(),
                row.lastReplacedDate(), row.replaceCycleDays());
        return new ItemDetail(row.id(), row.categoryId(), row.categoryName(), row.name(), row.brand(),
                row.specification(), row.note(), row.unit(), row.minQuantity(),
                row.targetQuantity(), row.defaultUsageAmount(), row.enableStockAlert(),
                row.enableAutoRestock(), row.enableExpiryAlert(), row.purchaseDate(),
                row.purchasePrice(), row.productionDate(), row.shelfLifeDays(), row.expiryDate(),
                effectiveExpiry, row.openedDate() != null, row.openedDate(), row.openedShelfDays(),
                row.enableReplaceAlert(), row.replaceCycleDays(), row.lastReplacedDate(),
                nextReplace, row.status(), row.quantity(),
                StockState.of(row.quantity(), row.minQuantity()).name(), row.locationId(),
                row.locationName(), locationQueryService.pathNames(familyId, row.locationId()),
                recentLogs, row.createdBy(), row.createdAt(), row.updatedAt());
    }

    public record ItemCommand(Long categoryId, String name, String brand, String specification,
                              String note, String unit, BigDecimal minQuantity,
                              BigDecimal targetQuantity, BigDecimal defaultUsageAmount,
                              Boolean enableStockAlert, Boolean enableAutoRestock,
                              Boolean enableExpiryAlert, LocalDate purchaseDate,
                              BigDecimal purchasePrice, LocalDate productionDate,
                              Integer shelfLifeDays, LocalDate expiryDate, LocalDate openedDate,
                              Integer openedShelfDays, Boolean enableReplaceAlert,
                              Integer replaceCycleDays, LocalDate lastReplacedDate,
                              BigDecimal initialQuantity, Long locationId) {
    }

    public record ItemSnapshot(long id, long familyId, long categoryId, String name, String unit,
                               BigDecimal minQuantity, BigDecimal targetQuantity,
                               BigDecimal defaultUsageAmount, boolean enableStockAlert,
                               boolean enableAutoRestock, String status, BigDecimal quantity,
                               Long locationId) {
    }

    public record ItemSummary(long id, String name, String brand, long categoryId,
                              String categoryName, String unit, BigDecimal quantity,
                              BigDecimal minQuantity, BigDecimal targetQuantity,
                              BigDecimal defaultUsageAmount, String stockState, Long locationId,
                              String locationName, List<String> locationPath, LocalDate expiryDate,
                              LocalDate effectiveExpiryDate, boolean opened, LocalDate openedDate,
                              Integer openedShelfDays, boolean enableReplaceAlert,
                              Integer replaceCycleDays, LocalDate lastReplacedDate,
                              LocalDate nextReplaceDate, String status,
                              java.time.LocalDateTime updatedAt) {
    }

    public record ItemDetail(long id, long categoryId, String categoryName, String name, String brand,
                             String specification, String note, String unit,
                             BigDecimal minQuantity, BigDecimal targetQuantity,
                             BigDecimal defaultUsageAmount, boolean enableStockAlert,
                             boolean enableAutoRestock, boolean enableExpiryAlert,
                             LocalDate purchaseDate, BigDecimal purchasePrice,
                             LocalDate productionDate, Integer shelfLifeDays, LocalDate expiryDate,
                             LocalDate effectiveExpiryDate, boolean opened, LocalDate openedDate,
                             Integer openedShelfDays, boolean enableReplaceAlert,
                             Integer replaceCycleDays, LocalDate lastReplacedDate,
                             LocalDate nextReplaceDate, String status, BigDecimal quantity,
                             String stockState, Long locationId, String locationName,
                             List<String> locationPath, List<LogView> recentLogs,
                             long createdBy, java.time.LocalDateTime createdAt,
                             java.time.LocalDateTime updatedAt) {
    }
}
