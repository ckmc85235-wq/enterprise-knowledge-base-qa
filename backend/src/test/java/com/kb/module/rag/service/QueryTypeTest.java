package com.kb.module.rag.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QueryTypeTest {

    @Test
    @DisplayName("总结类：阅读文档、讲什么、概括")
    void detectsSummary() {
        assertTrue(QueryType.isSummary("请阅读这篇文档《东华大学本科生学生手册（2025年版）》，说明它主要讲了什么"));
        assertTrue(QueryType.isSummary("概括一下第三章"));
        assertTrue(QueryType.isSummary("这份手册的整体结构是什么"));
    }

    @Test
    @DisplayName("事实类不误判")
    void keepsFactQuestions() {
        assertFalse(QueryType.isSummary("国家奖学金的申请条件是什么"));
        assertFalse(QueryType.isSummary("被处分了要多久才能申请解除"));
        assertFalse(QueryType.isSummary("可以在学校里开车吗"));
    }
}
