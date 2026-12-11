package com.jiawuji.family.controller;

import com.jiawuji.common.context.UserContext;
import com.jiawuji.common.web.Result;
import com.jiawuji.family.application.FamilyApplicationService;
import com.jiawuji.family.application.FamilyApplicationService.FamilyView;
import com.jiawuji.family.application.FamilyApplicationService.MemberView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/families")
public class FamilyController {

    private final FamilyApplicationService familyApplicationService;

    public FamilyController(FamilyApplicationService familyApplicationService) {
        this.familyApplicationService = familyApplicationService;
    }

    @PostMapping
    public Result<FamilyView> create(@Valid @RequestBody CreateFamilyRequest request) {
        return Result.ok(familyApplicationService.create(
                UserContext.require(), request.name(), defaultIcon(request.iconKey())));
    }

    @PostMapping("/join")
    public Result<FamilyView> join(@Valid @RequestBody JoinFamilyRequest request) {
        return Result.ok(familyApplicationService.join(UserContext.require(), request.inviteCode()));
    }

    @GetMapping("/current")
    public Result<FamilyView> current() {
        return Result.ok(familyApplicationService.current(UserContext.require()));
    }

    @GetMapping("/members")
    public Result<List<MemberView>> members() {
        return Result.ok(familyApplicationService.members(UserContext.require()));
    }

    @PostMapping("/invite-code/refresh")
    public Result<FamilyView> refreshInviteCode() {
        return Result.ok(familyApplicationService.refreshInviteCode(UserContext.require()));
    }

    /** 修改家庭名称与图标，仅管理员。 */
    @PutMapping("/current")
    public Result<FamilyView> rename(@Valid @RequestBody UpdateFamilyRequest request) {
        return Result.ok(familyApplicationService.rename(UserContext.require(), request.name(),
                request.iconKey()));
    }

    /** 设置或取消管理员。 */
    @PutMapping("/members/{userId}/role")
    public Result<Void> changeRole(@PathVariable long userId,
                                   @Valid @RequestBody ChangeRoleRequest request) {
        familyApplicationService.changeRole(UserContext.require(), userId, request.role());
        return Result.ok();
    }

    /** 移除成员，创建者不可被移除。 */
    @DeleteMapping("/members/{userId}")
    public Result<Void> removeMember(@PathVariable long userId) {
        familyApplicationService.removeMember(UserContext.require(), userId);
        return Result.ok();
    }

    /** 主动退出家庭，创建者需先转让或解散。 */
    @PostMapping("/leave")
    public Result<Void> leave() {
        familyApplicationService.leave(UserContext.require());
        return Result.ok();
    }

    /** 转让创建者。 */
    @PostMapping("/transfer")
    public Result<Void> transfer(@Valid @RequestBody TransferRequest request) {
        familyApplicationService.transferOwner(UserContext.require(), request.userId());
        return Result.ok();
    }

    /** 解散家庭，仅创建者；软删除并保留审计。 */
    @DeleteMapping("/current")
    public Result<Void> dissolve() {
        familyApplicationService.dissolve(UserContext.require());
        return Result.ok();
    }

    private String defaultIcon(String iconKey) {
        return iconKey == null || iconKey.isBlank() ? "house" : iconKey;
    }

    public record CreateFamilyRequest(
            @NotBlank(message = "家庭名称不能为空") @Size(max = 32, message = "家庭名称过长") String name,
            String iconKey) {
    }

    public record JoinFamilyRequest(@NotBlank(message = "邀请码不能为空") String inviteCode) {
    }

    public record UpdateFamilyRequest(
            @NotBlank(message = "家庭名称不能为空") @Size(max = 32, message = "家庭名称过长") String name,
            String iconKey) {
    }

    public record ChangeRoleRequest(@NotBlank(message = "角色不能为空") String role) {
    }

    public record TransferRequest(@NotNull(message = "请选择成员") Long userId) {
    }
}
