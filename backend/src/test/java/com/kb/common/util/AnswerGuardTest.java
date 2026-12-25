package com.kb.common.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AnswerGuardTest {

    @Test
    void 空输出_转标准话术() {
        assertEquals("本知识库中未涵盖该问题的具体内容，请尝试换个问法。", AnswerGuard.standardize(""));
        assertEquals("本知识库中未涵盖该问题的具体内容，请尝试换个问法。", AnswerGuard.standardize(null));
    }

    @Test
    void 拒答模板_统一标准话术() {
        assertEquals("本知识库中未涵盖该问题的具体内容，请尝试换个问法。", AnswerGuard.standardize("知识库中没有足够信息。"));
        assertEquals("本知识库中未涵盖该问题的具体内容，请尝试换个问法。", AnswerGuard.standardize("根据资料，无法回答该问题 [1]。"));
    }

    @Test
    void 正常回答_原样返回() {
        String ok = "根据资料，资助标准为每人每年 6000 元 [1]。";
        assertEquals(ok, AnswerGuard.standardize(ok));
    }

    @Test
    void 标准话术幂等() {
        assertEquals(AnswerGuard.NO_ANSWER, AnswerGuard.standardize(AnswerGuard.NO_ANSWER));
    }

    @org.junit.jupiter.api.Test
    @org.junit.jupiter.api.DisplayName("长答案里出现系统拒答话术 = 自认无依据仍作答，收敛为拒答")
    void contradictsItself() {
        String raw = "可以。\n- 大学在校学生属于共青团发展对象范围，符合年龄（14—28周岁）者可申请入团。"
                + "\n- 通过班级团支部提出申请、参加团课学习[资料未提供具体条文，知识库未覆盖]。\n知识库中未涵盖该内容。[1]";
        assertEquals(AnswerGuard.NO_ANSWER, AnswerGuard.standardize(raw));
        assertTrue(AnswerGuard.isSelfContradicting(raw));
    }

    @org.junit.jupiter.api.Test
    @org.junit.jupiter.api.DisplayName("正常的长答案不会被矛盾检测误杀")
    void keepsNormalLongAnswer() {
        String raw = "资料未规定逾期后的补申请，仅规定应在期限届满前 15 日内提出申请[1]。";
        assertEquals(raw, AnswerGuard.standardize(raw));
    }
}
