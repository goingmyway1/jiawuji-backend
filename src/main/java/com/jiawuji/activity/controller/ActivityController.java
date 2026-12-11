package com.jiawuji.activity.controller;

import com.jiawuji.activity.application.ActivityQueryService;
import com.jiawuji.activity.application.ActivityQueryService.ActivityView;
import com.jiawuji.common.context.UserContext;
import com.jiawuji.common.web.PageResult;
import com.jiawuji.common.web.Result;
import com.jiawuji.family.application.FamilyApplicationService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/activities")
public class ActivityController {

    private final ActivityQueryService activityQueryService;
    private final FamilyApplicationService familyApplicationService;

    public ActivityController(ActivityQueryService activityQueryService,
                              FamilyApplicationService familyApplicationService) {
        this.activityQueryService = activityQueryService;
        this.familyApplicationService = familyApplicationService;
    }

    /**
     * days 为空或 0 表示全部；group 取 STOCK/ITEM/CATEGORY/LOCATION/MEMBER/FAMILY。
     */
    @GetMapping
    public Result<PageResult<ActivityView>> page(
            @RequestParam(required = false) Integer days,
            @RequestParam(required = false) Long memberId,
            @RequestParam(required = false) String group,
            @RequestParam(required = false) Long itemId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        long familyId = familyApplicationService.requireMembership(UserContext.require()).familyId();
        return Result.ok(activityQueryService.page(familyId, days, memberId, group, itemId, page, size));
    }
}
