package com.jiawuji.auth.controller;

import com.jiawuji.auth.application.AuthApplicationService;
import com.jiawuji.common.context.UserContext;
import com.jiawuji.common.web.Result;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthApplicationService authApplicationService;

    public AuthController(AuthApplicationService authApplicationService) {
        this.authApplicationService = authApplicationService;
    }

    @PostMapping("/login")
    public Result<AuthApplicationService.LoginResult> login(@Valid @RequestBody LoginRequest request) {
        return Result.ok(authApplicationService.login(request.code()));
    }

    /** 账号注销：删除或匿名化个人信息，旧 token 立即失效。 */
    @DeleteMapping("/account")
    public Result<Void> deleteAccount() {
        authApplicationService.deleteAccount(UserContext.require());
        return Result.ok(null);
    }

    /** 获取当前用户昵称。 */
    @GetMapping("/profile")
    public Result<AuthApplicationService.NicknameView> profile() {
        return Result.ok(authApplicationService.getNickname(UserContext.require()));
    }

    /** 修改昵称，家庭成员列表同步显示新昵称。 */
    @PutMapping("/profile")
    public Result<AuthApplicationService.NicknameView> updateNickname(
            @Valid @RequestBody UpdateNicknameRequest request) {
        return Result.ok(authApplicationService.updateNickname(UserContext.require(), request.nickname()));
    }

    public record LoginRequest(@NotBlank(message = "不能为空") String code) {
    }

    public record UpdateNicknameRequest(
            @NotBlank(message = "昵称不能为空")
            @Pattern(regexp = "^[\\p{IsHan}A-Za-z0-9_]{2,12}$",
                    message = "昵称需为 2-12 个字符，仅支持中文、字母、数字、下划线")
            String nickname) {
    }
}
