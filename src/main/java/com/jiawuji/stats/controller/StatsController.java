package com.jiawuji.stats.controller;

import com.jiawuji.common.context.UserContext;
import com.jiawuji.common.web.Result;
import com.jiawuji.family.application.FamilyApplicationService;
import com.jiawuji.stats.application.StatsApplicationService;
import com.jiawuji.stats.application.StatsApplicationService.Overview;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/stats")
public class StatsController {

    private final StatsApplicationService statsApplicationService;
    private final FamilyApplicationService familyApplicationService;

    public StatsController(StatsApplicationService statsApplicationService,
                           FamilyApplicationService familyApplicationService) {
        this.statsApplicationService = statsApplicationService;
        this.familyApplicationService = familyApplicationService;
    }

    /** range：MONTH / QUARTER / YEAR；itemId 为空时默认使用次数最多的物品。 */
    @GetMapping("/overview")
    public Result<Overview> overview(@RequestParam(defaultValue = "MONTH") String range,
                                     @RequestParam(required = false) Long itemId) {
        long familyId = familyApplicationService.requireMembership(UserContext.require()).familyId();
        return Result.ok(statsApplicationService.overview(familyId, range, itemId));
    }
}
