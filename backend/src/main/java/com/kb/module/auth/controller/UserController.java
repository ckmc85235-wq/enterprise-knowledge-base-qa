package com.kb.module.auth.controller;

import com.kb.common.api.PageQuery;
import com.kb.common.api.PageResult;
import com.kb.common.api.Result;
import com.kb.module.auth.dto.AuthDTO;
import com.kb.module.auth.service.UserService;
import com.kb.security.KbPermissionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@Tag(name = "用户")
@RestController
@RequestMapping("/api/user")
@RequiredArgsConstructor
public class UserController {

    private final UserService userService;
    private final KbPermissionService permissionService;

    @Operation(summary = "用户分页")
    @GetMapping("/page")
    public Result<PageResult<AuthDTO.UserVO>> page(PageQuery query) {
        permissionService.requireAdmin();
        return Result.success(userService.page(query));
    }

    @Operation(summary = "新建用户")
    @PostMapping
    public Result<AuthDTO.UserVO> create(@Valid @RequestBody AuthDTO.UserCreateRequest req) {
        permissionService.requireAdmin();
        return Result.success(userService.createUser(req));
    }

    @Operation(summary = "更新用户")
    @PutMapping("/{id}")
    public Result<AuthDTO.UserVO> update(@PathVariable Long id, @RequestBody AuthDTO.UserUpdateRequest req) {
        permissionService.requireAdmin();
        return Result.success(userService.updateUser(id, req));
    }

    @Operation(summary = "重置密码")
    @PutMapping("/{id}/password")
    public Result<Void> resetPassword(@PathVariable Long id, @Valid @RequestBody AuthDTO.PasswordResetRequest req) {
        permissionService.requireAdmin();
        userService.resetPassword(id, req.getPassword());
        return Result.success();
    }

    @Operation(summary = "删除用户")
    @DeleteMapping("/{id}")
    public Result<Void> remove(@PathVariable Long id) {
        permissionService.requireAdmin();
        userService.remove(id);
        return Result.success();
    }
}
