package com.kb.security;

import com.kb.common.constant.CommonConstants;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

public class SecurityContext {

    private static final ThreadLocal<LoginUser> HOLDER = new ThreadLocal<>();

    private SecurityContext() {}

    public static void set(LoginUser user) {
        HOLDER.set(user);
    }

    public static LoginUser get() {
        return HOLDER.get();
    }

    public static void clear() {
        HOLDER.remove();
    }

    public static Long getUserId() {
        LoginUser user = HOLDER.get();
        return user != null ? user.getId() : null;
    }

    public static String getUsername() {
        LoginUser user = HOLDER.get();
        return user != null ? user.getUsername() : null;
    }

    public static String getRole() {
        LoginUser user = HOLDER.get();
        return user != null ? user.getRole() : null;
    }

    public static boolean isAdmin() {
        String role = getRole();
        return CommonConstants.ROLE_ADMIN.equals(role);
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class LoginUser {
        private Long id;
        private String username;
        private String role;
    }
}
