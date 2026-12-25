package com.kb.module.kb.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDateTime;

public class KbDtos {

    @Data
    public static class SaveRequest {
        @NotBlank(message = "名称不能为空")
        @Size(max = 128, message = "名称过长")
        private String name;

        @Size(max = 512, message = "简介过长")
        private String description;

        private String visibility;

        /** 图标标识：folder / book / doc / read / note / files / chart / star */
        @Size(max = 32, message = "图标标识过长")
        private String icon;

        /** 主题色，仅接受 #RRGGBB */
        @Pattern(regexp = "^#[0-9a-fA-F]{6}$", message = "主题色格式不正确")
        private String themeColor;
    }

    @Data
    public static class MemberRequest {
        private Long userId;

        @Size(max = 64, message = "用户名过长")
        private String username;

        private String role;
    }

    @Data
    public static class KbVO {
        private Long id;
        private String name;
        private String description;
        private Long ownerId;
        private String ownerName;
        private String visibility;
        private String icon;
        private String themeColor;
        private String myRole;
        private long documentCount;
        private LocalDateTime createTime;
        private LocalDateTime updateTime;
    }

    @Data
    public static class MemberVO {
        private Long userId;
        private String username;
        private String realName;
        private String role;
    }
}
