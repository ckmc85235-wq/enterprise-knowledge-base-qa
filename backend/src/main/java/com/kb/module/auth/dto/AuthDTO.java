package com.kb.module.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDateTime;

public class AuthDTO {

    @Data
    public static class LoginRequest {
        @NotBlank(message = "username required")
        private String username;

        @NotBlank(message = "password required")
        private String password;
    }

    @Data
    public static class RegisterRequest {
        @NotBlank(message = "username required")
        @Size(min = 3, max = 32, message = "用户名长度需 3-32 位")
        private String username;

        @NotBlank(message = "password required")
        @Size(min = 8, max = 64, message = "密码长度需 8-64 位")
        @Pattern(regexp = "^(?=.*[A-Za-z])(?=.*\\d).+$", message = "密码需包含字母和数字")
        private String password;

        private String realName;

        @Email(message = "邮箱格式不正确")
        private String email;
    }

    @Data
    public static class LoginResponse {
        private String token;
        /** 刷新令牌：用于换取新的访问令牌（一次性，轮换） */
        private String refreshToken;
        /** 访问令牌有效期（秒） */
        private Long expiresIn;
        private Long userId;
        private String username;
        private String role;
        private String realName;
    }

    @Data
    public static class UserVO {
        private Long id;
        private String username;
        private String realName;
        private String email;
        private String phone;
        private String avatar;
        private String role;
        private Boolean canCreateKb;
        private LocalDateTime createTime;
    }

    @Data
    public static class UserCreateRequest {
        @NotBlank(message = "username required")
        @Size(min = 3, max = 32, message = "用户名长度需 3-32 位")
        private String username;

        @NotBlank(message = "password required")
        @Size(min = 8, max = 64, message = "密码长度需 8-64 位")
        @Pattern(regexp = "^(?=.*[A-Za-z])(?=.*\\d).+$", message = "密码需包含字母和数字")
        private String password;

        private String realName;
        private String email;
        private String role;
    }

    @Data
    public static class UserUpdateRequest {
        private String realName;
        private String email;
        private String phone;
        private String role;
    }

    @Data
    public static class PasswordResetRequest {
        @NotBlank(message = "password required")
        @Size(min = 8, max = 64, message = "密码长度需 8-64 位")
        @Pattern(regexp = "^(?=.*[A-Za-z])(?=.*\\d).+$", message = "密码需包含字母和数字")
        private String password;
    }
}
