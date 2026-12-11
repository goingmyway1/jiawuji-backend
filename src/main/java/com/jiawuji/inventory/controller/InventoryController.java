package com.jiawuji.inventory.controller;

import com.jiawuji.common.context.UserContext;
import com.jiawuji.common.web.PageResult;
import com.jiawuji.common.web.Result;
import com.jiawuji.family.application.FamilyApplicationService;
import com.jiawuji.inventory.application.InventoryCommandService;
import com.jiawuji.inventory.application.InventoryCommandService.CommandResult;
import com.jiawuji.inventory.application.InventoryLogQueryService;
import com.jiawuji.inventory.application.InventoryLogQueryService.LogView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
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
public class InventoryController {

    private static final String IDEMPOTENCY_HEADER = "Idempotency-Key";

    private final InventoryCommandService inventoryCommandService;
    private final InventoryLogQueryService inventoryLogQueryService;
    private final FamilyApplicationService familyApplicationService;

    public InventoryController(InventoryCommandService inventoryCommandService,
                               InventoryLogQueryService inventoryLogQueryService,
                               FamilyApplicationService familyApplicationService) {
        this.inventoryCommandService = inventoryCommandService;
        this.inventoryLogQueryService = inventoryLogQueryService;
        this.familyApplicationService = familyApplicationService;
    }

    /** 使用：不传 amount 时按物品默认使用量扣减。 */
    @PostMapping("/{id}/usage")
    public Result<CommandResult> use(@PathVariable long id,
                                     @RequestHeader(name = IDEMPOTENCY_HEADER, required = false) String idemKey,
                                     @Valid @RequestBody UsageRequest request) {
        long userId = UserContext.require();
        return Result.ok(inventoryCommandService.use(currentFamilyId(), userId, id,
                request.amount(), request.note(), idemKey));
    }

    /** 5 秒内撤销使用，生成 REVERSAL 流水。 */
    @PostMapping("/{id}/usage/{logId}/undo")
    public Result<CommandResult> undo(@PathVariable long id, @PathVariable long logId,
                                      @RequestHeader(name = IDEMPOTENCY_HEADER, required = false) String idemKey) {
        long userId = UserContext.require();
        return Result.ok(inventoryCommandService.undo(currentFamilyId(), userId, id, logId, idemKey));
    }

    @PostMapping("/{id}/inbound")
    public Result<CommandResult> inbound(@PathVariable long id,
                                         @RequestHeader(name = IDEMPOTENCY_HEADER, required = false) String idemKey,
                                         @Valid @RequestBody InboundRequest request) {
        long userId = UserContext.require();
        return Result.ok(inventoryCommandService.inbound(currentFamilyId(), userId, id,
                request.amount(), request.locationId(), request.purchasePrice(), request.expiryDate(),
                request.note(), idemKey, "INBOUND"));
    }

    @PostMapping("/{id}/adjust")
    public Result<CommandResult> adjust(@PathVariable long id,
                                        @RequestHeader(name = IDEMPOTENCY_HEADER, required = false) String idemKey,
                                        @Valid @RequestBody AdjustRequest request) {
        long userId = UserContext.require();
        return Result.ok(inventoryCommandService.adjust(currentFamilyId(), userId, id,
                request.targetQuantity(), request.reason(), idemKey));
    }

    @PostMapping("/{id}/discard")
    public Result<CommandResult> discard(@PathVariable long id,
                                         @RequestHeader(name = IDEMPOTENCY_HEADER, required = false) String idemKey,
                                         @Valid @RequestBody DiscardRequest request) {
        long userId = UserContext.require();
        return Result.ok(inventoryCommandService.discard(currentFamilyId(), userId, id,
                request.amount(), request.reason(), idemKey));
    }

    /** mode：USE / DISCARD / MARK。 */
    @PostMapping("/{id}/expire-handle")
    public Result<CommandResult> expireHandle(
            @PathVariable long id,
            @RequestHeader(name = IDEMPOTENCY_HEADER, required = false) String idemKey,
            @Valid @RequestBody ExpireRequest request) {
        long userId = UserContext.require();
        return Result.ok(inventoryCommandService.expireHandle(currentFamilyId(), userId, id,
                request.amount(), request.mode(), idemKey));
    }

    @PutMapping("/{id}/location")
    public Result<CommandResult> move(
            @PathVariable long id,
            @RequestHeader(name = IDEMPOTENCY_HEADER, required = false) String idemKey,
            @Valid @RequestBody MoveRequest request) {
        long userId = UserContext.require();
        return Result.ok(inventoryCommandService.move(currentFamilyId(), userId, id,
                request.locationId(), idemKey));
    }

    @GetMapping("/{id}/logs")
    public Result<PageResult<LogView>> logs(@PathVariable long id,
                                            @RequestParam(defaultValue = "1") int page,
                                            @RequestParam(defaultValue = "20") int size) {
        return Result.ok(inventoryLogQueryService.page(currentFamilyId(), id, page, size));
    }

    private long currentFamilyId() {
        return familyApplicationService.requireMembership(UserContext.require()).familyId();
    }

    public record UsageRequest(BigDecimal amount, @Size(max = 255, message = "备注过长") String note) {
    }

    public record InboundRequest(
            @NotNull(message = "入库数量不能为空") BigDecimal amount,
            Long locationId,
            BigDecimal purchasePrice,
            LocalDate expiryDate,
            @Size(max = 255, message = "备注过长") String note) {
    }

    public record AdjustRequest(
            @NotNull(message = "目标数量不能为空") BigDecimal targetQuantity,
            @Size(max = 255, message = "原因过长") String reason) {
    }

    public record DiscardRequest(
            @NotNull(message = "丢弃数量不能为空") BigDecimal amount,
            @NotBlank(message = "丢弃原因不能为空") @Size(max = 255, message = "原因过长") String reason) {
    }

    public record ExpireRequest(BigDecimal amount, String mode) {
    }

    public record MoveRequest(Long locationId) {
    }
}
