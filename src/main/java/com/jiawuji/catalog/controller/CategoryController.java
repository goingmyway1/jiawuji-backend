package com.jiawuji.catalog.controller;

import com.jiawuji.activity.application.AuditLogService;
import com.jiawuji.catalog.application.CategoryApplicationService;
import com.jiawuji.catalog.application.CategoryApplicationService.CategoryView;
import com.jiawuji.common.context.UserContext;
import com.jiawuji.common.web.Result;
import com.jiawuji.family.application.FamilyApplicationService;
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
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/categories")
public class CategoryController {

    private final CategoryApplicationService categoryApplicationService;
    private final FamilyApplicationService familyApplicationService;
    private final AuditLogService auditLogService;

    public CategoryController(CategoryApplicationService categoryApplicationService,
                              FamilyApplicationService familyApplicationService,
                              AuditLogService auditLogService) {
        this.categoryApplicationService = categoryApplicationService;
        this.familyApplicationService = familyApplicationService;
        this.auditLogService = auditLogService;
    }

    @GetMapping
    public Result<List<CategoryView>> list() {
        return Result.ok(categoryApplicationService.list(currentFamilyId()));
    }

    @PostMapping
    public Result<CategoryView> create(@Valid @RequestBody CreateCategoryRequest request) {
        long familyId = currentFamilyId();
        CategoryView view = categoryApplicationService.create(familyId, request.name(),
                request.iconKey(), request.sortOrder());
        auditLogService.record(familyId, UserContext.require(), "CREATE_CATEGORY", "CATEGORY", view.id());
        return Result.ok(view);
    }

    @PutMapping("/{id}")
    public Result<CategoryView> update(@PathVariable long id,
                                       @Valid @RequestBody UpdateCategoryRequest request) {
        long familyId = currentFamilyId();
        CategoryView view = categoryApplicationService.update(familyId, id, request.name(),
                request.iconKey(), request.sortOrder());
        auditLogService.record(familyId, UserContext.require(), "UPDATE_CATEGORY", "CATEGORY", id);
        return Result.ok(view);
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable long id) {
        long familyId = currentFamilyId();
        categoryApplicationService.delete(familyId, id);
        auditLogService.record(familyId, UserContext.require(), "DELETE_CATEGORY", "CATEGORY", id);
        return Result.ok();
    }

    private long currentFamilyId() {
        return familyApplicationService.requireMembership(UserContext.require()).familyId();
    }

    public record CreateCategoryRequest(
            @NotBlank(message = "分类名称不能为空") @Size(max = 32, message = "分类名称过长") String name,
            @Size(max = 32, message = "图标标识过长") String iconKey,
            Integer sortOrder) {
    }

    public record UpdateCategoryRequest(
            @Size(max = 32, message = "分类名称过长") String name,
            @Size(max = 32, message = "图标标识过长") String iconKey,
            Integer sortOrder) {
    }
}
