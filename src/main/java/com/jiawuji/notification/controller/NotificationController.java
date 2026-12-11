package com.jiawuji.notification.controller;

import com.jiawuji.common.context.UserContext;
import com.jiawuji.common.web.PageResult;
import com.jiawuji.common.web.Result;
import com.jiawuji.family.application.FamilyApplicationService;
import com.jiawuji.notification.application.NotificationApplicationService;
import com.jiawuji.notification.application.NotificationApplicationService.NotificationView;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/notifications")
public class NotificationController {

    private final NotificationApplicationService notificationApplicationService;
    private final FamilyApplicationService familyApplicationService;

    public NotificationController(NotificationApplicationService notificationApplicationService,
                                  FamilyApplicationService familyApplicationService) {
        this.notificationApplicationService = notificationApplicationService;
        this.familyApplicationService = familyApplicationService;
    }

    /** filter：ALL / STOCK / EXPIRY / FAMILY。 */
    @GetMapping
    public Result<PageResult<NotificationView>> page(
            @RequestParam(defaultValue = "ALL") String filter,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        FamilyApplicationService.Membership membership =
                familyApplicationService.requireMembership(UserContext.require());
        return Result.ok(notificationApplicationService.page(membership.familyId(),
                UserContext.require(), filter, page, size));
    }

    @GetMapping("/unread-count")
    public Result<Long> unreadCount() {
        FamilyApplicationService.Membership membership =
                familyApplicationService.requireMembership(UserContext.require());
        return Result.ok(notificationApplicationService.unreadCount(membership.familyId(),
                UserContext.require()));
    }

    @PostMapping("/{id}/read")
    public Result<Void> read(@PathVariable long id) {
        FamilyApplicationService.Membership membership =
                familyApplicationService.requireMembership(UserContext.require());
        notificationApplicationService.markRead(membership.familyId(), UserContext.require(), id);
        return Result.ok();
    }

    @PostMapping("/read-all")
    public Result<Void> readAll() {
        FamilyApplicationService.Membership membership =
                familyApplicationService.requireMembership(UserContext.require());
        notificationApplicationService.markAllRead(membership.familyId(), UserContext.require());
        return Result.ok();
    }
}
