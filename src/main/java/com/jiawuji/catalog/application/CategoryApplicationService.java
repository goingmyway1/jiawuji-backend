package com.jiawuji.catalog.application;

import com.jiawuji.catalog.infrastructure.CategoryRepository;
import com.jiawuji.catalog.infrastructure.CategoryRepository.CategoryRow;
import com.jiawuji.common.context.UserContext;
import com.jiawuji.common.error.BizException;
import com.jiawuji.common.error.ErrorCode;
import com.jiawuji.common.security.ContentSecurityChecker;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class CategoryApplicationService {

    private final CategoryRepository categoryRepository;
    private final ContentSecurityChecker contentSecurityChecker;

    public CategoryApplicationService(CategoryRepository categoryRepository,
                                      ContentSecurityChecker contentSecurityChecker) {
        this.categoryRepository = categoryRepository;
        this.contentSecurityChecker = contentSecurityChecker;
    }

    public List<CategoryView> list(long familyId) {
        return categoryRepository.list(familyId).stream().map(this::toView).toList();
    }

    @Transactional
    public CategoryView create(long familyId, String name, String iconKey, Integer sortOrder) {
        contentSecurityChecker.check(name, UserContext.require());
        String safeName = requireName(name);
        String safeIcon = normalizeIcon(iconKey);
        int order = sortOrder == null ? categoryRepository.maxSortOrder(familyId) + 1 : sortOrder;
        try {
            long id = categoryRepository.create(familyId, safeName, safeIcon, order);
            return categoryRepository.find(familyId, id).map(this::toView)
                    .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "分类创建失败"));
        } catch (DuplicateKeyException ex) {
            throw new BizException(ErrorCode.CATEGORY_NAME_DUPLICATE);
        }
    }

    @Transactional
    public CategoryView update(long familyId, long id, String name, String iconKey, Integer sortOrder) {
        contentSecurityChecker.check(name, UserContext.require());
        CategoryRow current = require(familyId, id);
        if (current.isProtected()) {
            throw new BizException(ErrorCode.CATEGORY_PROTECTED);
        }
        String safeName = name == null ? current.name() : requireName(name);
        String safeIcon = iconKey == null ? current.iconKey() : normalizeIcon(iconKey);
        int order = sortOrder == null ? current.sortOrder() : sortOrder;
        try {
            categoryRepository.update(familyId, id, safeName, safeIcon, order);
        } catch (DuplicateKeyException ex) {
            throw new BizException(ErrorCode.CATEGORY_NAME_DUPLICATE);
        }
        return categoryRepository.find(familyId, id).map(this::toView)
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "分类不存在"));
    }

    @Transactional
    public void delete(long familyId, long id) {
        CategoryRow current = require(familyId, id);
        if (current.isProtected()) {
            throw new BizException(ErrorCode.CATEGORY_PROTECTED);
        }
        if (categoryRepository.countItems(familyId, id) > 0) {
            throw new BizException(ErrorCode.CATEGORY_NOT_EMPTY);
        }
        categoryRepository.delete(familyId, id);
    }

    private CategoryRow require(long familyId, long id) {
        return categoryRepository.find(familyId, id)
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "分类不存在"));
    }

    private String requireName(String name) {
        if (name == null || name.isBlank()) {
            throw new BizException(ErrorCode.PARAM_INVALID, "分类名称不能为空");
        }
        String trimmed = name.trim();
        if (trimmed.length() > 32) {
            throw new BizException(ErrorCode.PARAM_INVALID, "分类名称过长");
        }
        return trimmed;
    }

    private String normalizeIcon(String iconKey) {
        if (iconKey == null || iconKey.isBlank()) {
            return "other";
        }
        String trimmed = iconKey.trim();
        if (trimmed.length() > 32) {
            throw new BizException(ErrorCode.PARAM_INVALID, "图标标识过长");
        }
        return trimmed;
    }

    private CategoryView toView(CategoryRow row) {
        return new CategoryView(row.id(), row.name(), row.iconKey(), row.sortOrder(),
                row.isDefault(), row.isProtected(), row.itemCount());
    }

    public record CategoryView(long id, String name, String iconKey, int sortOrder,
                               boolean isDefault, boolean isProtected, long itemCount) {
    }
}
