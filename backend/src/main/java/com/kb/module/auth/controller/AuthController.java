package com.kb.module.auth.controller;

import com.kb.common.api.Result;
import com.kb.module.auth.dto.AuthDTO;
import com.kb.module.auth.entity.User;
import com.kb.module.auth.service.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@Tag(name = "认证")
@RestController
@RequestMapping("/auth")
@RequiredArgsConstructor
public class AuthController {

    private final UserService userService;
    private final com.kb.module.auth.service.TokenService tokenService;

    @Operation(summary = "登录")
    @PostMapping("/login")
    public Result<AuthDTO.LoginResponse> login(@Valid @RequestBody AuthDTO.LoginRequest req) {
        return Result.success(userService.login(req.getUsername(), req.getPassword()));
    }

    /** 刷新令牌换新访问令牌：需加入白名单（访问令牌已过期时无法携带有效凭证） */
    @Operation(summary = "刷新访问令牌")
    @PostMapping("/refresh")
    public Result<Map<String, Object>> refresh(@RequestBody(required = false) Map<String, String> body) {
        String refreshToken = body == null ? null : body.get("refreshToken");
        return Result.success(tokenService.refresh(refreshToken));
    }

    @Operation(summary = "注册")
    @PostMapping("/register")
    public Result<AuthDTO.LoginResponse> register(@Valid @RequestBody AuthDTO.RegisterRequest req) {
        return Result.success(userService.register(req));
    }

    @Operation(summary = "获取当前用户信息")
    @GetMapping("/me")
    public Result<AuthDTO.UserVO> me() {
        return Result.success(userService.me());
    }

    @Operation(summary = "登出（吊销当前用户全部令牌）")
    @PostMapping("/logout")
    public Result<Void> logout() {
        userService.logout();
        return Result.success();
    }
}
