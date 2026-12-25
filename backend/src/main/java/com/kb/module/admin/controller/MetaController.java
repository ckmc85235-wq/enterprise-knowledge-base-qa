package com.kb.module.admin.controller;

import com.kb.common.api.Result;
import com.kb.common.util.AnswerGuard;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 前端运行时元配置（需登录）。词表单一来源在后端，改词表只需改后端并重启，前端启动时拉取。
 */
@Tag(name = "元配置")
@RestController
@RequestMapping("/api/meta")
@RequiredArgsConstructor
public class MetaController {

    @Operation(summary = "拒答词表与无答案判定阈值")
    @GetMapping("/refusal-marks")
    public Result<Map<String, Object>> refusalMarks() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("marks", AnswerGuard.getRefusalMarks());
        data.put("maxLength", AnswerGuard.MAX_LENGTH);
        return Result.success(data);
    }
}
