package com.kb.common.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class QaCleanerTest {

    @Test
    void 正常问答_清洗并结构化() {
        QaCleaner.Cleaned r = QaCleaner.clean(
                "国家励志奖学金的资助标准是多少？",
                "根据资料，资助标准为**每人每年 6000 元** [1]。\n\n依据第三章 [2]。");
        assertTrue(r.valid());
        assertTrue(r.body().contains("【验证状态】用户点赞 · AI 审核通过"));
        assertTrue(r.body().contains("【问题】国家励志奖学金的资助标准是多少？"));
        assertFalse(r.body().contains("**"));
        assertFalse(r.body().contains("[1]"));
        assertEquals("国家励志奖学金的资助标准是多少？", r.title());
    }

    @Test
    void 拒答回答_拒绝入库() {
        QaCleaner.Cleaned r = QaCleaner.clean("随便问", "知识库中没有足够信息回答该问题。");
        assertFalse(r.valid());
        assertTrue(r.rejectReason().contains("拒答"));
    }

    @Test
    void 过短回答_拒绝入库() {
        QaCleaner.Cleaned r = QaCleaner.clean("问个问题", "好的。");
        assertFalse(r.valid());
    }

    @Test
    void 重复句_折叠后入库() {
        QaCleaner.Cleaned r = QaCleaner.clean(
                "知识库里有哪些文档？",
                "知识库里现有两个文档，包括学生手册和参考指南 [3]。\n"
                        + "知识库里现有两个文档，包括学生手册和参考指南。这是重复输出。");
        assertTrue(r.valid());
        assertEquals(1, r.body().split("知识库里现有两个文档，包括学生手册和参考指南。", -1).length - 1);
    }
}
