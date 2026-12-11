package com.jiawuji.activity.application;

import com.jiawuji.activity.infrastructure.ActivityRepository;
import com.jiawuji.activity.infrastructure.ActivityRepository.ActivityRow;
import com.jiawuji.common.web.PageResult;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/** 操作历史查询：库存流水 + 审计日志，按时间倒序合并分页。 */
@Service
public class ActivityQueryService {

    private final ActivityRepository activityRepository;

    public ActivityQueryService(ActivityRepository activityRepository) {
        this.activityRepository = activityRepository;
    }

    public PageResult<ActivityView> page(long familyId, Integer days, Long memberId, String group,
                                         Long itemId, int page, int size) {
        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(size, 1), 100);
        LocalDateTime since = days != null && days > 0
                ? LocalDateTime.now().minusDays(days)
                : null;
        String safeGroup = group == null || group.isBlank() ? null : group.trim().toUpperCase();
        long total = activityRepository.count(familyId, since, memberId, safeGroup, itemId);
        List<ActivityView> list = activityRepository.page(familyId, since, memberId, safeGroup,
                        itemId, (safePage - 1) * safeSize, safeSize).stream()
                .map(ActivityQueryService::toView)
                .toList();
        return PageResult.of(list, total, safePage, safeSize);
    }

    private static ActivityView toView(ActivityRow row) {
        return new ActivityView(row.id(), row.source(), row.action(), row.group(), row.userId(),
                row.userName(), row.userAvatar(), row.itemId(), row.targetName(), row.targetId(),
                row.targetType(), row.beforeQuantity(), row.afterQuantity(), row.unit(),
                row.note(), row.createdAt());
    }

    public record ActivityView(long id, String source, String action, String group, long userId,
                               String userName, String userAvatar, Long itemId, String targetName,
                               Long targetId, String targetType, BigDecimal beforeQuantity,
                               BigDecimal afterQuantity, String unit, String note,
                               LocalDateTime createdAt) {
    }
}
