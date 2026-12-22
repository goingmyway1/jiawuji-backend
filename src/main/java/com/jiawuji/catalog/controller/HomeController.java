package com.jiawuji.catalog.controller;

import com.jiawuji.catalog.application.HomeQueryService;
import com.jiawuji.common.context.UserContext;
import com.jiawuji.common.web.Result;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class HomeController {
    private final HomeQueryService home;

    public HomeController(HomeQueryService home) {
        this.home = home;
    }

    @GetMapping("/api/v1/home/overview")
    public Result<HomeQueryService.Overview> overview() {
        return Result.ok(home.overview(UserContext.require()));
    }
}
