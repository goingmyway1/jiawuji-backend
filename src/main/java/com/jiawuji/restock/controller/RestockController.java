package com.jiawuji.restock.controller;

import com.jiawuji.common.context.UserContext;
import com.jiawuji.common.web.Result;
import com.jiawuji.family.application.FamilyApplicationService;
import com.jiawuji.restock.application.RestockApplicationService;
import com.jiawuji.restock.application.RestockApplicationService.BatchCreateResult;
import com.jiawuji.restock.application.RestockApplicationService.CreateCommand;
import com.jiawuji.restock.application.RestockApplicationService.PurchaseResponse;
import com.jiawuji.restock.application.RestockApplicationService.RestockView;
import com.jiawuji.restock.application.RestockApplicationService.UpdateCommand;
import com.jiawuji.restock.application.RestockPurchaseProcessor.PurchaseItem;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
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
import java.util.List;

@RestController
@RequestMapping("/api/v1/restock")
public class RestockController {

    private static final String IDEMPOTENCY_HEADER = "Idempotency-Key";

    private final RestockApplicationService restockApplicationService;
    private final FamilyApplicationService familyApplicationService;

    public RestockController(RestockApplicationService restockApplicationService,
                             FamilyApplicationService familyApplicationService) {
        this.restockApplicationService = restockApplicationService;
        this.familyApplicationService = familyApplicationService;
    }

    @GetMapping
    public Result<List<RestockView>> list(@RequestParam(required = false) String status) {
        return Result.ok(restockApplicationService.list(currentFamilyId(), status));
    }

    @PostMapping
    public Result<RestockView> create(@Valid @RequestBody CreateRestockRequest request) {
        long userId = UserContext.require();
        return Result.ok(restockApplicationService.create(currentFamilyId(), userId,
                new CreateCommand(request.itemId(), request.name(), request.quantity(),
                        request.unit(), request.locationId(), request.purchasePrice(), request.note())));
    }

    @PostMapping("/batch")
    public Result<BatchCreateResult> batchCreate(@Valid @RequestBody BatchCreateRestockRequest request) {
        long userId = UserContext.require();
        List<CreateCommand> commands = request.items().stream()
                .map(item -> new CreateCommand(item.itemId(), item.name(), item.quantity(),
                        item.unit(), item.locationId(), item.purchasePrice(), item.note()))
                .toList();
        return Result.ok(restockApplicationService.batchCreate(currentFamilyId(), userId, commands));
    }

    @PutMapping("/{id}")
    public Result<RestockView> update(@PathVariable long id,
                                      @Valid @RequestBody UpdateRestockRequest request) {
        return Result.ok(restockApplicationService.update(currentFamilyId(), id,
                new UpdateCommand(request.quantity(), request.purchasePrice(), request.locationId(),
                        request.note())));
    }

    @PostMapping("/{id}/cancel")
    public Result<RestockView> cancel(@PathVariable long id) {
        return Result.ok(restockApplicationService.cancel(currentFamilyId(), id));
    }

    /** 批量采购：STOCK 直接入库，MARK_ONLY 仅标记已购买。 */
    @PostMapping("/purchase")
    public Result<PurchaseResponse> purchase(
            @RequestHeader(name = IDEMPOTENCY_HEADER, required = false) String idemKey,
            @Valid @RequestBody PurchaseRequest request) {
        long userId = UserContext.require();
        List<PurchaseItem> items = request.items() == null ? List.of() : request.items().stream()
                .map(item -> new PurchaseItem(item.id(), item.quantity(), item.purchasePrice(),
                        item.locationId()))
                .toList();
        return Result.ok(restockApplicationService.purchase(currentFamilyId(), userId,
                request.mode(), items, idemKey));
    }

    /** 已购未入库项补入库。 */
    @PostMapping("/{id}/stock")
    public Result<RestockView> stock(
            @PathVariable long id,
            @RequestHeader(name = IDEMPOTENCY_HEADER, required = false) String idemKey) {
        long userId = UserContext.require();
        return Result.ok(restockApplicationService.stock(currentFamilyId(), userId, id, idemKey));
    }

    private long currentFamilyId() {
        return familyApplicationService.requireMembership(UserContext.require()).familyId();
    }

    public record CreateRestockRequest(
            Long itemId,
            @Size(max = 64, message = "物品名称过长") String name,
            @NotNull(message = "采购数量不能为空") BigDecimal quantity,
            @Size(max = 16, message = "单位过长") String unit,
            Long locationId,
            BigDecimal purchasePrice,
            @Size(max = 255, message = "备注过长") String note) {
    }

    public record BatchCreateRestockRequest(
            @NotEmpty(message = "请选择要添加的补货项") @Valid List<CreateRestockRequest> items) {
    }

    public record UpdateRestockRequest(BigDecimal quantity, BigDecimal purchasePrice,
                                       Long locationId,
                                       @Size(max = 255, message = "备注过长") String note) {
    }

    public record PurchaseRequest(String mode, @Valid List<PurchaseItemRequest> items) {
    }

    public record PurchaseItemRequest(Long id, BigDecimal quantity, BigDecimal purchasePrice,
                                      Long locationId) {
    }
}
