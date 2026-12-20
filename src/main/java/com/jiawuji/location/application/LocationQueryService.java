package com.jiawuji.location.application;

import com.jiawuji.common.error.BizException;
import com.jiawuji.common.error.ErrorCode;
import com.jiawuji.location.infrastructure.LocationRepository;
import com.jiawuji.location.infrastructure.LocationRepository.LocationRow;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 位置只读能力，供 catalog / inventory / restock 校验与展示路径。 */
@Service
public class LocationQueryService {

    private final LocationRepository locationRepository;

    public LocationQueryService(LocationRepository locationRepository) {
        this.locationRepository = locationRepository;
    }

    public LocationRow require(long familyId, long locationId) {
        return locationRepository.findById(familyId, locationId)
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "位置不存在"));
    }

    /** 位置可空；非空时必须在当前家庭内。 */
    public void requireIfPresent(long familyId, Long locationId) {
        if (locationId != null) {
            require(familyId, locationId);
        }
    }

    /** 面包屑名称，按根到叶顺序返回。 */
    public List<String> pathNames(long familyId, Long locationId) {
        if (locationId == null) {
            return List.of();
        }
        LocationRow row = require(familyId, locationId);
        List<Long> ids = parsePath(row.path());
        if (ids.isEmpty()) {
            return List.of();
        }
        List<LocationRow> rows = locationRepository.findByIds(familyId, ids);
        List<String> names = new ArrayList<>();
        for (Long id : ids) {
            rows.stream().filter(r -> r.id() == id).findFirst()
                    .ifPresent(r -> names.add(r.name()));
        }
        return names;
    }

    /** 批量解析多条物化路径（如 "/1/5/12/"），单次 IN 查询返回 path -> 节点名称链。 */
    public Map<String, List<String>> batchPathNames(long familyId, List<String> rawPaths) {
        if (rawPaths == null || rawPaths.isEmpty()) {
            return Map.of();
        }
        Map<String, List<Long>> parsedMap = new HashMap<>();
        Set<Long> allIds = new LinkedHashSet<>();
        for (String raw : rawPaths) {
            if (raw == null || raw.isBlank() || parsedMap.containsKey(raw)) {
                continue;
            }
            List<Long> ids = parsePath(raw);
            if (!ids.isEmpty()) {
                parsedMap.put(raw, ids);
                allIds.addAll(ids);
            }
        }
        if (allIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, String> nameById = new HashMap<>();
        for (LocationRow row : locationRepository.findByIds(familyId, new ArrayList<>(allIds))) {
            nameById.put(row.id(), row.name());
        }
        Map<String, List<String>> result = new HashMap<>();
        for (Map.Entry<String, List<Long>> entry : parsedMap.entrySet()) {
            List<String> names = new ArrayList<>(entry.getValue().size());
            for (Long id : entry.getValue()) {
                String name = nameById.get(id);
                if (name != null) {
                    names.add(name);
                }
            }
            result.put(entry.getKey(), List.copyOf(names));
        }
        return result;
    }

    private List<Long> parsePath(String path) {
        List<Long> ids = new ArrayList<>();
        if (path == null) {
            return ids;
        }
        for (String part : path.split("/")) {
            if (!part.isBlank()) {
                try {
                    ids.add(Long.parseLong(part));
                } catch (NumberFormatException ignored) {
                    // 物化路径只由数字组成，异常片段直接跳过
                }
            }
        }
        return ids;
    }
}
