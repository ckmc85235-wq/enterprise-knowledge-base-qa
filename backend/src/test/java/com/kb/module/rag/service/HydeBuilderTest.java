package com.kb.module.rag.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HydeBuilderTest {

    @Test
    @DisplayName("清洗：去围栏、引号、前缀，压空白")
    void cleanText() {
        String raw = "```text\n答：学生在校期间应遵守「行为规范」，男女交往文明，不得有亲密行为。\n```";
        String cleaned = HydeBuilder.clean(raw);
        assertTrue(cleaned.startsWith("学生在校期间"));
        assertFalse(cleaned.contains("```"));
        assertFalse(cleaned.contains("「"));
        assertFalse(cleaned.contains("\n"));
    }

    @Test
    @DisplayName("空文本与过短文本视为失败，交由调用方降级")
    void rejectUnusableText() {
        assertNull(HydeBuilder.clean(null));
        assertNull(HydeBuilder.clean("   "));
        assertNull(HydeBuilder.clean("学生应"));
        assertNull(new HydeBuilder(null).build(null, null));
    }

    @Test
    @DisplayName("超长文本截断到 120 字")
    void truncateLongText() {
        String cleaned = HydeBuilder.clean("学生".repeat(200));
        assertEquals(120, cleaned.length());
    }

    @Test
    @DisplayName("触发条件：开关开、未降级、精排跑过、分数偏低")
    void triggerMatrix() {
        assertTrue(HydeBuilder.shouldUse(true, false, true, 0.2, 0.35));
        assertFalse(HydeBuilder.shouldUse(false, false, true, 0.2, 0.35));
        assertFalse(HydeBuilder.shouldUse(true, true, true, 0.2, 0.35));
        assertFalse(HydeBuilder.shouldUse(true, false, false, 0.2, 0.35));
        assertFalse(HydeBuilder.shouldUse(true, false, true, 0.5, 0.35));
    }
}
