package com.jiawuji.location.controller;

import com.jiawuji.activity.application.AuditLogService;
import com.jiawuji.common.context.UserContext;
import com.jiawuji.common.web.Result;
import com.jiawuji.family.application.FamilyApplicationService;
import com.jiawuji.location.application.LocationApplicationService;
import com.jiawuji.location.application.LocationApplicationService.ApplyTemplateResult;
import com.jiawuji.location.application.LocationApplicationService.DetailView;
import com.jiawuji.location.application.LocationApplicationService.LocationView;
import com.jiawuji.location.application.LocationWxacodeService;
import com.jiawuji.location.application.LocationWxacodeService.WxacodeView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/locations")
public class LocationController {

    private final LocationApplicationService locationApplicationService;
    private final LocationWxacodeService locationWxacodeService;
    private final FamilyApplicationService familyApplicationService;
    private final AuditLogService auditLogService;

    public LocationController(LocationApplicationService locationApplicationService,
                              LocationWxacodeService locationWxacodeService,
                              FamilyApplicationService familyApplicationService,
                              AuditLogService auditLogService) {
        this.locationApplicationService = locationApplicationService;
        this.locationWxacodeService = locationWxacodeService;
        this.familyApplicationService = familyApplicationService;
        this.auditLogService = auditLogService;
    }

    /** 全部节点按 parentId 关联，客户端一次取齐后构建位置树。 */
    @GetMapping("/tree")
    public Result<List<LocationView>> tree() {
        return Result.ok(locationApplicationService.tree(currentFamilyId()));
    }

    /** 顶层列表传 parentId 为空，下钻传 parentId。 */
    @GetMapping
    public Result<List<LocationView>> list(@RequestParam(required = false) String type,
                                           @RequestParam(required = false) Long parentId) {
        long familyId = currentFamilyId();
        return Result.ok(locationApplicationService.list(familyId, type, parentId));
    }

    @PostMapping
    public Result<LocationView> create(@Valid @RequestBody CreateLocationRequest request) {
        long familyId = currentFamilyId();
        LocationView view = locationApplicationService.create(familyId,
                new LocationApplicationService.CreateCommand(request.parentId(), request.name(),
                        request.type(), request.description(),
                        request.sortOrder()));
        auditLogService.record(familyId, UserContext.require(), "CREATE_LOCATION", "LOCATION", view.id());
        return Result.ok(view);
    }

    /** 按预设户型空间模板一键初始化房间与收纳容器。 */
    @PostMapping("/templates/apply")
    public Result<ApplyTemplateResult> applyTemplate(@Valid @RequestBody ApplyTemplateRequest request) {
        long userId = UserContext.require();
        long familyId = familyApplicationService.requireMembership(userId).familyId();
        boolean skipExisting = request.skipExisting() == null || request.skipExisting();
        ApplyTemplateResult result = locationApplicationService.applyTemplate(
                familyId, request.templateKey(), skipExisting);
        if (result.createdCount() > 0) {
            auditLogService.record(familyId, userId, "APPLY_LOCATION_TEMPLATE", "LOCATION", null);
        }
        return Result.ok(result);
    }

    @GetMapping("/{id}")
    public Result<DetailView> detail(@PathVariable long id) {
        return Result.ok(locationApplicationService.detail(currentFamilyId(), id));
    }

    /** 生成收纳箱主题配色小程序码（用于生成精美收纳标签贴纸）。 */
    @GetMapping("/{id}/wxacode")
    public Result<WxacodeView> wxacode(@PathVariable long id,
                                       @RequestParam(defaultValue = "cream") String theme) {
        return Result.ok(locationWxacodeService.generate(currentFamilyId(), id, theme));
    }

    /** parentId 传 0 表示移到顶层，不传则保持原父级。 */
    @PutMapping("/{id}")
    public Result<LocationView> update(@PathVariable long id,
                                       @Valid @RequestBody UpdateLocationRequest request) {
        long familyId = currentFamilyId();
        LocationView view = locationApplicationService.update(familyId, id,
                new LocationApplicationService.UpdateCommand(request.parentId(), request.name(),
                        request.type(), request.description(),
                        request.sortOrder()));
        auditLogService.record(familyId, UserContext.require(), "UPDATE_LOCATION", "LOCATION", id);
        return Result.ok(view);
    }

    /** 位置内有物品时需指定 MOVE + targetLocationId 或 UNASSIGN。 */
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable long id,
                               @RequestParam(required = false) String strategy,
                               @RequestParam(required = false) Long targetLocationId) {
        long familyId = currentFamilyId();
        locationApplicationService.delete(familyId, id, strategy, targetLocationId);
        auditLogService.record(familyId, UserContext.require(), "DELETE_LOCATION", "LOCATION", id);
        return Result.ok();
    }

    private long currentFamilyId() {
        return familyApplicationService.requireMembership(UserContext.require()).familyId();
    }

    public record CreateLocationRequest(
            Long parentId,
            @NotBlank(message = "位置名称不能为空") @Size(max = 32, message = "位置名称过长") String name,
            @NotBlank(message = "位置类型不能为空") String type,
            @Size(max = 255, message = "位置描述过长") String description,
            Integer sortOrder) {
    }

    public record UpdateLocationRequest(
            Long parentId,
            @Size(max = 32, message = "位置名称过长") String name,
            String type,
            @Size(max = 255, message = "位置描述过长") String description,
            Integer sortOrder) {
    }

    public record ApplyTemplateRequest(
            @NotBlank(message = "请选择空间模板") String templateKey,
            Boolean skipExisting) {
    }
}
