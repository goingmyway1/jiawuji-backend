package com.jiawuji.catalog.controller;

import com.jiawuji.activity.application.AuditLogService;
import com.jiawuji.catalog.application.ItemApplicationService;
import com.jiawuji.catalog.application.ItemApplicationService.ItemCommand;
import com.jiawuji.catalog.application.ItemApplicationService.ItemDetail;
import com.jiawuji.catalog.application.ItemApplicationService.ItemSummary;
import com.jiawuji.catalog.application.ItemLifecycleApplicationService;
import com.jiawuji.catalog.infrastructure.ItemRepository.ItemFilter;
import com.jiawuji.common.context.UserContext;
import com.jiawuji.common.web.PageResult;
import com.jiawuji.common.web.Result;
import com.jiawuji.family.application.FamilyApplicationService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.LocalDate;

@RestController
@RequestMapping("/api/v1/items")
public class ItemController {

    private static final String IDEMPOTENCY_HEADER = "Idempotency-Key";

    private final ItemApplicationService itemApplicationService;
    private final ItemLifecycleApplicationService itemLifecycleApplicationService;
    private final FamilyApplicationService familyApplicationService;
    private final AuditLogService auditLogService;

    public ItemController(ItemApplicationService itemApplicationService,
                          ItemLifecycleApplicationService itemLifecycleApplicationService,
                          FamilyApplicationService familyApplicationService,
                          AuditLogService auditLogService) {
        this.itemApplicationService = itemApplicationService;
        this.itemLifecycleApplicationService = itemLifecycleApplicationService;
        this.familyApplicationService = familyApplicationService;
        this.auditLogService = auditLogService;
    }

    @GetMapping
    public Result<PageResult<ItemSummary>> list(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Long categoryId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Long locationId,
            @RequestParam(defaultValue = "false") boolean includeArchived,
            @RequestParam(required = false) String sort,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        long familyId = currentFamilyId();
        ItemFilter filter = new ItemFilter(keyword, categoryId, locationId, status, includeArchived, sort);
        return Result.ok(itemApplicationService.list(familyId, filter, page, size));
    }

    @PostMapping
    public Result<ItemDetail> create(@Valid @RequestBody ItemRequest request) {
        FamilyApplicationService.Membership membership =
                familyApplicationService.requireMembership(UserContext.require());
        ItemDetail detail = itemApplicationService.create(membership.familyId(), UserContext.require(),
                toCommand(request, true));
        record(membership.familyId(), "CREATE_ITEM", detail.id());
        return Result.ok(detail);
    }

    @GetMapping("/{id}")
    public Result<ItemDetail> detail(@PathVariable long id) {
        return Result.ok(itemApplicationService.detail(currentFamilyId(), id));
    }

    @PutMapping("/{id}")
    public Result<ItemDetail> update(@PathVariable long id, @Valid @RequestBody ItemRequest request) {
        long familyId = currentFamilyId();
        ItemDetail detail = itemApplicationService.update(familyId, id, toCommand(request, false));
        record(familyId, "UPDATE_ITEM", id);
        return Result.ok(detail);
    }

    /** 标记今日开封并设置开封后有效天数（PAO）。 */
    @PostMapping("/{id}/open")
    public Result<ItemDetail> markOpened(@PathVariable long id,
                                         @RequestBody(required = false) OpenItemRequest request) {
        long familyId = currentFamilyId();
        LocalDate openedDate = request == null ? null : request.openedDate();
        Integer openedShelfDays = request == null ? null : request.openedShelfDays();
        ItemDetail detail = itemApplicationService.markOpened(familyId, id, openedDate, openedShelfDays);
        record(familyId, "UPDATE_ITEM", id);
        return Result.ok(detail);
    }

    /** 耗材换新重置周期，可选扣减 1 件备用库存。 */
    @PostMapping("/{id}/replace")
    public Result<ItemDetail> replace(
            @PathVariable long id,
            @RequestHeader(name = IDEMPOTENCY_HEADER, required = false) String idemKey,
            @RequestBody(required = false) ReplaceItemRequest request) {
        long userId = UserContext.require();
        long familyId = familyApplicationService.requireMembership(userId).familyId();
        LocalDate replacedDate = request == null ? null : request.replacedDate();
        boolean deduct = request != null && Boolean.TRUE.equals(request.deductStock());
        ItemDetail detail = itemLifecycleApplicationService.replace(familyId, userId, id,
                replacedDate, deduct, idemKey);
        record(familyId, "UPDATE_ITEM", id);
        return Result.ok(detail);
    }

    @PostMapping("/{id}/archive")
    public Result<Void> archive(@PathVariable long id) {
        long familyId = currentFamilyId();
        itemApplicationService.archive(familyId, id);
        record(familyId, "ARCHIVE_ITEM", id);
        return Result.ok();
    }

    @PostMapping("/{id}/restore")
    public Result<Void> restore(@PathVariable long id) {
        long familyId = currentFamilyId();
        itemApplicationService.restore(familyId, id);
        record(familyId, "RESTORE_ITEM", id);
        return Result.ok();
    }

    /** 软删除，仅管理员或物品创建者。 */
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable long id) {
        FamilyApplicationService.Membership membership =
                familyApplicationService.requireMembership(UserContext.require());
        itemApplicationService.delete(membership.familyId(), id, UserContext.require(), membership.role());
        record(membership.familyId(), "DELETE_ITEM", id);
        return Result.ok();
    }

    private void record(long familyId, String action, long itemId) {
        auditLogService.record(familyId, UserContext.require(), action, "ITEM", itemId);
    }

    private long currentFamilyId() {
        return familyApplicationService.requireMembership(UserContext.require()).familyId();
    }

    private ItemCommand toCommand(ItemRequest request, boolean create) {
        return new ItemCommand(request.categoryId(), request.name(), request.brand(),
                request.specification(), request.note(), request.unit(),
                request.minQuantity(), request.targetQuantity(), request.defaultUsageAmount(),
                request.enableStockAlert(), request.enableAutoRestock(), request.enableExpiryAlert(),
                request.purchaseDate(), request.purchasePrice(), request.productionDate(),
                request.shelfLifeDays(), request.expiryDate(), request.openedDate(),
                request.openedShelfDays(), request.enableReplaceAlert(), request.replaceCycleDays(),
                request.lastReplacedDate(),
                create ? request.initialQuantity() : null, create ? request.locationId() : null);
    }

    public record ItemRequest(
            @NotNull(message = "分类不能为空") Long categoryId,
            @NotBlank(message = "物品名称不能为空") @Size(max = 64, message = "物品名称过长") String name,
            @Size(max = 64, message = "品牌过长") String brand,
            @Size(max = 64, message = "规格过长") String specification,
            @Size(max = 255, message = "备注过长") String note,
            @NotBlank(message = "单位不能为空") @Size(max = 16, message = "单位过长") String unit,
            BigDecimal minQuantity,
            BigDecimal targetQuantity,
            BigDecimal defaultUsageAmount,
            Boolean enableStockAlert,
            Boolean enableAutoRestock,
            Boolean enableExpiryAlert,
            LocalDate purchaseDate,
            BigDecimal purchasePrice,
            LocalDate productionDate,
            Integer shelfLifeDays,
            LocalDate expiryDate,
            LocalDate openedDate,
            Integer openedShelfDays,
            Boolean enableReplaceAlert,
            Integer replaceCycleDays,
            LocalDate lastReplacedDate,
            BigDecimal initialQuantity,
            Long locationId) {
    }

    public record OpenItemRequest(LocalDate openedDate, Integer openedShelfDays) {
    }

    public record ReplaceItemRequest(LocalDate replacedDate, Boolean deductStock) {
    }
}
