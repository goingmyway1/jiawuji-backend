package com.jiawuji.notification.controller;

import com.jiawuji.common.context.UserContext;
import com.jiawuji.common.web.Result;
import com.jiawuji.family.application.FamilyApplicationService;
import com.jiawuji.notification.application.NotificationApplicationService;
import com.jiawuji.notification.application.NotificationApplicationService.PreferenceCommand;
import com.jiawuji.notification.application.NotificationApplicationService.PreferenceView;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/notification-preferences")
public class NotificationPreferenceController {

    private final NotificationApplicationService notificationApplicationService;
    private final FamilyApplicationService familyApplicationService;

    public NotificationPreferenceController(NotificationApplicationService notificationApplicationService,
                                            FamilyApplicationService familyApplicationService) {
        this.notificationApplicationService = notificationApplicationService;
        this.familyApplicationService = familyApplicationService;
    }

    @GetMapping
    public Result<PreferenceView> get() {
        FamilyApplicationService.Membership membership =
                familyApplicationService.requireMembership(UserContext.require());
        return Result.ok(notificationApplicationService.preference(membership.familyId(),
                UserContext.require()));
    }

    @PutMapping
    public Result<PreferenceView> save(@Valid @RequestBody PreferenceCommand command) {
        FamilyApplicationService.Membership membership =
                familyApplicationService.requireMembership(UserContext.require());
        return Result.ok(notificationApplicationService.savePreference(membership.familyId(),
                UserContext.require(), command));
    }

    /** 微信一次性订阅授权成功后调用，记录一次可发额度。 */
    @PostMapping("/subscriptions")
    public Result<PreferenceView> subscribe(@Valid @RequestBody SubscriptionRequest request) {
        FamilyApplicationService.Membership membership =
                familyApplicationService.requireMembership(UserContext.require());
        return Result.ok(notificationApplicationService.recordSubscription(membership.familyId(),
                UserContext.require(), request.templateCode()));
    }

    public record SubscriptionRequest(String templateCode) {
    }
}
