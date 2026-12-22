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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

@Service
public class LocationApplicationService {

    private static final int MAX_DEPTH = 5;
    private static final Set<String> TYPES =
            Set.of("ROOM", "AREA", "CABINET", "DRAWER", "BOX", "FRIDGE", "OTHER");
    private static final Map<String, List<TemplateNode>> SPACE_TEMPLATES = buildTemplates();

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
        return views(familyId, rows);
    }

    public List<LocationView> tree(long familyId) {
        return views(familyId, locationRepository.listAll(familyId));
    }

    private List<LocationView> views(long familyId, List<LocationRow> rows) {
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
                pathNames(familyId, row), row.depth(), row.description(),
                row.sortOrder(), stats.itemCount(), stats.lowCount(), stats.outCount(),
                childViews.size(), childViews, items);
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
        long id = locationRepository.create(familyId, parentId, name, type, depth,
                description, sortOrder);
        locationRepository.updatePath(familyId, id, parentPath + id + "/");
        LocationRow created = require(familyId, id);
        return toView(created, 0, 0);
    }

    /** 按户型空间模板一键初始化房间与收纳容器树。 */
    @Transactional
    public ApplyTemplateResult applyTemplate(long familyId, String templateKey, boolean skipExisting) {
        String normalizedKey = templateKey == null ? "" : templateKey.trim().toLowerCase(Locale.ROOT);
        List<TemplateNode> roots = SPACE_TEMPLATES.get(normalizedKey);
        if (roots == null) {
            throw new BizException(ErrorCode.PARAM_INVALID, "不支持的户型空间模板：" + templateKey);
        }
        int createdCount = insertTemplateNodes(familyId, null, "/", 1, roots, skipExisting);
        return new ApplyTemplateResult(normalizedKey, createdCount);
    }

    private int insertTemplateNodes(long familyId, Long parentId, String parentPath, int depth,
                                    List<TemplateNode> nodes, boolean skipExisting) {
        if (nodes == null || nodes.isEmpty() || depth > MAX_DEPTH) {
            return 0;
        }
        int created = 0;
        for (int index = 0; index < nodes.size(); index++) {
            TemplateNode node = nodes.get(index);
            long nodeId;
            String nodePath;
            Optional<LocationRow> existing = skipExisting
                    ? locationRepository.findByParentAndName(familyId, parentId, node.name())
                    : Optional.empty();
            if (existing.isPresent()) {
                nodeId = existing.get().id();
                nodePath = existing.get().path();
            } else {
                nodeId = locationRepository.create(familyId, parentId, node.name(), node.type(),
                        depth, node.description(), index * 10);
                nodePath = parentPath + nodeId + "/";
                locationRepository.updatePath(familyId, nodeId, nodePath);
                created += 1;
            }
            created += insertTemplateNodes(familyId, nodeId, nodePath, depth + 1,
                    node.children(), skipExisting);
        }
        return created;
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
        boolean parentChanged = !Objects.equals(current.parentId(), newParentId);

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
                row.depth(), row.description(), row.sortOrder(),
                itemCount, childCount);
    }

    private LocationItemView toItemView(LocationItemRow row) {
        BigDecimal quantity = row.quantity() == null ? BigDecimal.ZERO : row.quantity();
        BigDecimal min = row.minQuantity() == null ? BigDecimal.ZERO : row.minQuantity();
        String status = quantity.signum() <= 0 ? "OUT"
                : quantity.compareTo(min) <= 0 ? "LOW" : "NORMAL";
        return new LocationItemView(row.itemId(), row.name(), quantity, row.unit(), status,
                row.expiryDate());
    }

    private static Map<String, List<TemplateNode>> buildTemplates() {
        Map<String, List<TemplateNode>> map = new LinkedHashMap<>();

        map.put("minimal_rental", List.of(
                room("卧室", "起居与衣物区", List.of(
                        leaf("衣柜", "CABINET", "日常衣物与床品"),
                        leaf("床头抽屉", "DRAWER", "随手杂物与充电器")
                )),
                room("厨房角落", "简餐与饮品区", List.of(
                        leaf("冰箱", "FRIDGE", "果蔬与饮品冷藏"),
                        leaf("调料架", "AREA", "油盐酱醋与干货")
                )),
                room("卫浴", "洗漱清洁区", List.of(
                        leaf("洗漱台", "AREA", "牙膏洁面与护肤"),
                        leaf("日化囤货篮", "BOX", "抽纸与清洁备品")
                ))
        ));

        map.put("solo_studio", List.of(
                room("玄关", "进出门随手区", List.of(
                        leaf("鞋柜上层", "CABINET", "钥匙口罩与雨伞")
                )),
                room("客厅", "休闲与常用区", List.of(
                        leaf("茶几抽屉", "DRAWER", "工具剪刀与备用电池"),
                        leaf("家庭医药箱", "BOX", "常备药与创可贴")
                )),
                room("厨房", "烹饪与囤粮区", List.of(
                        leaf("冰箱冷藏", "FRIDGE", "鲜奶酱料与蔬果"),
                        leaf("冰箱冷冻", "FRIDGE", "速冻食品与肉类"),
                        leaf("吊柜干货", "CABINET", "面条五谷与保鲜膜"),
                        leaf("水槽下柜", "CABINET", "洗洁精与垃圾袋")
                )),
                room("卫生间", "洗护与家政区", List.of(
                        leaf("镜柜", "CABINET", "护肤个护与棉签"),
                        leaf("洗衣机旁", "AREA", "洗衣液与柔顺剂")
                ))
        ));

        List<TemplateNode> coupleRooms = List.of(
                room("玄关", "入户收纳区", List.of(
                        leaf("玄关柜", "CABINET", "快递刀口罩与鞋护")
                )),
                room("客厅", "公共生活区", List.of(
                        leaf("电视柜抽屉", "DRAWER", "数码线材与说明书"),
                        leaf("家庭药箱", "BOX", "感冒退烧与外伤护理"),
                        leaf("零食茶饮柜", "CABINET", "咖啡茶叶与零食")
                )),
                room("主卧", "衣物与床品区", List.of(
                        leaf("主衣柜", "CABINET", "当季常穿衣物"),
                        leaf("换季收纳箱", "BOX", "床底换季被褥衣物")
                )),
                room("厨房", "下厨与食品储存", List.of(
                        leaf("冰箱冷藏", "FRIDGE", "牛奶鸡蛋与调味酱"),
                        leaf("冰箱冷冻", "FRIDGE", "肉类海鲜与速冻"),
                        leaf("干货调料抽屉", "DRAWER", "香料干货与烘焙"),
                        leaf("水槽清洁柜", "CABINET", "厨房湿巾与清洁剂")
                )),
                room("卫生间", "个护与日化囤货", List.of(
                        leaf("护肤镜柜", "CABINET", "早晚护肤与隐形护理"),
                        leaf("日化囤货柜", "CABINET", "卷纸洗发水与牙刷头")
                ))
        );
        map.put("couple_nest", coupleRooms);

        List<TemplateNode> familyKids = new ArrayList<>(coupleRooms);
        familyKids.add(room("儿童房", "宝宝衣物与玩具区", List.of(
                leaf("玩具收纳箱", "BOX", "积木拼图与玩偶"),
                leaf("绘本书架", "CABINET", "童书绘本与文具"),
                leaf("宝宝衣物抽屉", "DRAWER", "贴身衣物与袜子")
        )));
        familyKids.add(room("母婴专区", "喂养与外出备品", List.of(
                leaf("奶粉辅食柜", "CABINET", "奶粉米粉与营养品"),
                leaf("母婴囤货箱", "BOX", "纸尿裤棉柔巾与湿巾")
        )));
        map.put("family_kids", List.copyOf(familyKids));

        return Map.copyOf(map);
    }

    private static TemplateNode room(String name, String description, List<TemplateNode> children) {
        return new TemplateNode(name, "ROOM", description, children);
    }

    private static TemplateNode leaf(String name, String type, String description) {
        return new TemplateNode(name, type, description, List.of());
    }

    private record TemplateNode(String name, String type, String description,
                                List<TemplateNode> children) {
    }

    public record ApplyTemplateResult(String templateKey, int createdCount) {
    }

    public record CreateCommand(Long parentId, String name, String type, String description,
                                Integer sortOrder) {
    }

    /** parentId 为 null 表示不变更父级，传 0 表示移动到顶层。 */
    public record UpdateCommand(Long parentId, String name, String type, String description,
                                Integer sortOrder) {
    }

    public record LocationView(long id, Long parentId, String name, String type, String path,
                               int depth, String description, int sortOrder,
                               int itemCount, int childCount) {
    }

    public record LocationItemView(long itemId, String name, BigDecimal quantity, String unit,
                                   String status, LocalDate expiryDate) {
    }

    public record DetailView(long id, Long parentId, String name, String type, String path,
                             List<String> pathNames, int depth, String description,
                             int sortOrder, int itemCount, int lowCount, int outCount,
                             int childCount, List<LocationView> children,
                             List<LocationItemView> items) {
    }
}
