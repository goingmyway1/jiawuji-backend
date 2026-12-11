package com.jiawuji.location.application;

import com.jiawuji.common.context.UserContext;
import com.jiawuji.common.error.BizException;
import com.jiawuji.common.error.ErrorCode;
import com.jiawuji.common.security.ContentSecurityChecker;
import com.jiawuji.location.infrastructure.LocationRepository;
import com.jiawuji.location.infrastructure.LocationRepository.LocationItemRow;
import com.jiawuji.location.infrastructure.LocationRepository.LocationRow;
import com.jiawuji.location.infrastructure.LocationRepository.SubtreeStats;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
public class LocationApplicationService {

    private static final int MAX_DEPTH = 5;
    private static final Set<String> TYPES =
            Set.of("ROOM", "AREA", "CABINET", "DRAWER", "BOX", "FRIDGE", "OTHER");

    private final LocationRepository locationRepository;
    private final ContentSecurityChecker contentSecurityChecker;

    public LocationApplicationService(LocationRepository locationRepository,
                                      ContentSecurityChecker contentSecurityChecker) {
        this.locationRepository = locationRepository;
        this.contentSecurityChecker = contentSecurityChecker;
    }

    public List<LocationView> list(long familyId, String type, Long parentId) {
        String normalizedType = normalizeTypeFilter(type);
        List<LocationRow> rows = parentId == null
                ? locationRepository.listTopLevel(familyId, normalizedType)
                : locationRepository.listChildren(familyId, parentId, normalizedType);
        Map<Long, Integer> itemCounts = locationRepository.countItemsByLocation(familyId);
        Map<Long, Integer> childCounts = locationRepository.countChildrenByParent(familyId);
        return rows.stream()
                .map(row -> toView(row, itemCounts.getOrDefault(row.id(), 0),
                        childCounts.getOrDefault(row.id(), 0)))
                .toList();
    }

    public DetailView detail(long familyId, long id) {
        LocationRow row = require(familyId, id);
        SubtreeStats stats = locationRepository.subtreeStats(familyId, row.path());
        List<LocationRow> children = locationRepository.listChildren(familyId, id, null);
        Map<Long, Integer> itemCounts = locationRepository.countItemsByLocation(familyId);
        Map<Long, Integer> childCounts = locationRepository.countChildrenByParent(familyId);
        List<LocationView> childViews = children.stream()
                .map(child -> toView(child, itemCounts.getOrDefault(child.id(), 0),
                        childCounts.getOrDefault(child.id(), 0)))
                .toList();
        List<LocationItemView> items = locationRepository.listItems(familyId, id).stream()
                .map(this::toItemView)
                .toList();
        return new DetailView(row.id(), row.parentId(), row.name(), row.type(), row.path(),
                pathNames(familyId, row), row.depth(), row.description(), row.sortOrder(),
                stats.itemCount(), stats.lowCount(), stats.outCount(), childViews.size(),
                childViews, items);
    }

    @Transactional
    public LocationView create(long familyId, CreateCommand command) {
        long userId = UserContext.require();
        contentSecurityChecker.check(command.name(), userId);
        contentSecurityChecker.check(command.description(), userId);
        String name = requireName(command.name());
        String type = requireType(command.type());
        String description = normalizeDescription(command.description());
        int sortOrder = command.sortOrder() == null ? 0 : command.sortOrder();

        Long parentId = command.parentId();
        int depth = 1;
        String parentPath = "/";
        if (parentId != null) {
            LocationRow parent = require(familyId, parentId);
            depth = parent.depth() + 1;
            if (depth > MAX_DEPTH) {
                throw new BizException(ErrorCode.LOCATION_DEPTH_EXCEEDED);
            }
            parentPath = parent.path();
        }
        long id = locationRepository.create(familyId, parentId, name, type, depth, description, sortOrder);
        locationRepository.updatePath(familyId, id, parentPath + id + "/");
        LocationRow created = require(familyId, id);
        return toView(created, 0, 0);
    }

    @Transactional
    public LocationView update(long familyId, long id, UpdateCommand command) {
        long userId = UserContext.require();
        contentSecurityChecker.check(command.name(), userId);
        contentSecurityChecker.check(command.description(), userId);
        LocationRow current = require(familyId, id);
        String name = command.name() == null ? current.name() : requireName(command.name());
        String type = command.type() == null ? current.type() : requireType(command.type());
        String description = command.description() == null
                ? current.description() : normalizeDescription(command.description());
        int sortOrder = command.sortOrder() == null ? current.sortOrder() : command.sortOrder();

        Long newParentId = current.parentId();
        if (command.parentId() != null) {
            newParentId = command.parentId() == 0 ? null : command.parentId();
        }
        boolean parentChanged = !java.util.Objects.equals(current.parentId(), newParentId);

        if (parentChanged) {
            int newDepth = 1;
            String newParentPath = "/";
            if (newParentId != null) {
                LocationRow parent = require(familyId, newParentId);
                if (parent.id() == current.id() || parent.path().startsWith(current.path())) {
                    throw new BizException(ErrorCode.LOCATION_CYCLE);
                }
                newDepth = parent.depth() + 1;
                newParentPath = parent.path();
            }
            Integer maxDepth = locationRepository.maxDepthInSubtree(familyId, current.path());
            int subtreeHeight = (maxDepth == null ? current.depth() : maxDepth) - current.depth();
            if (newDepth + subtreeHeight > MAX_DEPTH) {
                throw new BizException(ErrorCode.LOCATION_DEPTH_EXCEEDED);
            }
            locationRepository.moveSubtree(familyId, id, newParentId, current.path(),
                    newParentPath + id + "/", newDepth - current.depth());
        }
        locationRepository.updateBasic(familyId, id, name, type, description, sortOrder);

        LocationRow updated = require(familyId, id);
        Map<Long, Integer> itemCounts = locationRepository.countItemsByLocation(familyId);
        return toView(updated, itemCounts.getOrDefault(id, 0),
                locationRepository.countChildren(familyId, id));
    }

    @Transactional
    public void delete(long familyId, long id, String strategy, Long targetLocationId) {
        require(familyId, id);
        if (locationRepository.countChildren(familyId, id) > 0) {
            throw new BizException(ErrorCode.LOCATION_HAS_CHILDREN);
        }
        int itemCount = locationRepository.countItems(familyId, id);
        if (itemCount > 0) {
            String normalized = strategy == null ? "" : strategy.trim().toUpperCase(Locale.ROOT);
            switch (normalized) {
                case "MOVE" -> {
                    if (targetLocationId == null) {
                        throw new BizException(ErrorCode.PARAM_INVALID, "MOVE 策略必须指定目标位置");
                    }
                    if (targetLocationId == id) {
                        throw new BizException(ErrorCode.PARAM_INVALID, "目标位置不能是自身");
                    }
                    require(familyId, targetLocationId);
                    locationRepository.moveItems(familyId, id, targetLocationId);
                }
                case "UNASSIGN" -> locationRepository.moveItems(familyId, id, null);
                default -> throw new BizException(ErrorCode.LOCATION_HAS_ITEMS);
            }
        }
        locationRepository.delete(familyId, id);
    }

    private LocationRow require(long familyId, long id) {
        return locationRepository.findById(familyId, id)
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "位置不存在"));
    }

    private String normalizeTypeFilter(String type) {
        if (type == null || type.isBlank()) {
            return null;
        }
        return requireType(type);
    }

    private String requireName(String name) {
        if (name == null || name.isBlank()) {
            throw new BizException(ErrorCode.PARAM_INVALID, "位置名称不能为空");
        }
        String trimmed = name.trim();
        if (trimmed.length() > 32) {
            throw new BizException(ErrorCode.PARAM_INVALID, "位置名称不能超过 32 个字符");
        }
        return trimmed;
    }

    private String requireType(String type) {
        if (type == null || type.isBlank()) {
            throw new BizException(ErrorCode.PARAM_INVALID, "位置类型不能为空");
        }
        String normalized = type.trim().toUpperCase(Locale.ROOT);
        if (!TYPES.contains(normalized)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "不支持的位置类型：" + type);
        }
        return normalized;
    }

    private String normalizeDescription(String description) {
        if (description == null) {
            return "";
        }
        String trimmed = description.trim();
        if (trimmed.length() > 255) {
            throw new BizException(ErrorCode.PARAM_INVALID, "位置描述不能超过 255 个字符");
        }
        return trimmed;
    }

    private List<String> pathNames(long familyId, LocationRow row) {
        List<Long> ids = new ArrayList<>();
        for (String part : row.path().split("/")) {
            if (!part.isBlank()) {
                ids.add(Long.parseLong(part));
            }
        }
        List<LocationRow> rows = locationRepository.findByIds(familyId, ids);
        List<String> names = new ArrayList<>();
        for (Long id : ids) {
            rows.stream().filter(r -> r.id() == id).findFirst().ifPresent(r -> names.add(r.name()));
        }
        return names;
    }

    private LocationView toView(LocationRow row, int itemCount, int childCount) {
        return new LocationView(row.id(), row.parentId(), row.name(), row.type(), row.path(),
                row.depth(), row.description(), row.sortOrder(), itemCount, childCount);
    }

    private LocationItemView toItemView(LocationItemRow row) {
        BigDecimal quantity = row.quantity() == null ? BigDecimal.ZERO : row.quantity();
        BigDecimal min = row.minQuantity() == null ? BigDecimal.ZERO : row.minQuantity();
        String status = quantity.signum() <= 0 ? "OUT"
                : quantity.compareTo(min) <= 0 ? "LOW" : "NORMAL";
        return new LocationItemView(row.itemId(), row.name(), quantity, row.unit(), status,
                row.expiryDate());
    }

    public record CreateCommand(Long parentId, String name, String type, String description,
                                Integer sortOrder) {
    }

    /** parentId 为 null 表示不变更父级，传 0 表示移动到顶层。 */
    public record UpdateCommand(Long parentId, String name, String type, String description,
                                Integer sortOrder) {
    }

    public record LocationView(long id, Long parentId, String name, String type, String path,
                               int depth, String description, int sortOrder, int itemCount,
                               int childCount) {
    }

    public record LocationItemView(long itemId, String name, BigDecimal quantity, String unit,
                                   String status, LocalDate expiryDate) {
    }

    public record DetailView(long id, Long parentId, String name, String type, String path,
                             List<String> pathNames, int depth, String description, int sortOrder,
                             int itemCount, int lowCount, int outCount, int childCount,
                             List<LocationView> children, List<LocationItemView> items) {
    }
}
