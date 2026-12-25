package com.kb.module.rag.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClaimVerifierTest {

    @Test
    @DisplayName("解析判官输出：entailed 带证据号，not_mentioned 证据为 0")
    void parsesVerdicts() {
        Map<Integer, ClaimVerifier.Verdict> parsed = ClaimVerifier.parse(
                "[{\"id\":1,\"verdict\":\"entailed\",\"evidence\":2},"
                        + "{\"id\":2,\"verdict\":\"not_mentioned\",\"evidence\":0}]");
        assertEquals(2, parsed.size());
        assertEquals("entailed", parsed.get(1).verdict());
        assertEquals(2, parsed.get(1).evidence());
        assertEquals("not_mentioned", parsed.get(2).verdict());
    }

    @Test
    @DisplayName("容忍代码块围栏")
    void parsesFenced() {
        Map<Integer, ClaimVerifier.Verdict> parsed = ClaimVerifier.parse(
                "```json\n[{\"id\":1,\"verdict\":\"contradicted\",\"evidence\":0}]\n```");
        assertEquals("contradicted", parsed.get(1).verdict());
    }

    @Test
    @DisplayName("垃圾输出不抛异常")
    void toleratesGarbage() {
        assertTrue(ClaimVerifier.parse("模型今天不想说话").isEmpty());
        assertTrue(ClaimVerifier.parse(null).isEmpty());
        assertTrue(ClaimVerifier.parse("[{\"id\":0}]").isEmpty());
    }

    @Test
    @DisplayName("引文校验：方向不一致、与结论无关的引文都判无效")
    void quoteMustSupportPolarity() {
        Map<Integer, String> clauses = Map.of(
                1, "解除处分后，学生获得表彰、奖励及其他权益，不再受原处分的影响。",
                2, "警告、严重警告处分期限一般为9个月，记过和留校察看处分期限一般为12个月。",
                3, "学校确定推荐免试研究生，应当建立公开、公平、公正的程序。");

        assertTrue(ClaimVerifier.quoteValid("处分期限一般为9个月[2]",
                new ClaimVerifier.Verdict("entailed", 2, "处分期限一般为9个月"), clauses));
        assertFalse(ClaimVerifier.quoteValid("未解除期间学生权益受影响[1]",
                new ClaimVerifier.Verdict("entailed", 1, "解除处分后，学生获得表彰、奖励及其他权益，不再受原处分的影响"), clauses));
        assertFalse(ClaimVerifier.quoteValid("受过处分者不得参与推免[3]",
                new ClaimVerifier.Verdict("entailed", 3, "应当建立公开、公平、公正的程序"), clauses));
        assertEquals(2, ClaimVerifier.verifyQuote("处分期限一般为9个月[1]",
                new ClaimVerifier.Verdict("entailed", 1, "处分期限一般为9个月"), clauses));
    }

    @Test
    @DisplayName("主体冲突：学生结论引用工作人员条款，判无效")
    void rejectsStaffClauseForStudentClaim() {
        Map<Integer, String> clauses = Map.of(
                1, "第十条招生工作人员有下列情形之一的，不得参与招生工作，依法给予处分。");
        assertFalse(ClaimVerifier.quoteValid("学生违法后不得参与推免[1]",
                new ClaimVerifier.Verdict("entailed", 1, "不得参与招生工作"), clauses));
    }

    @Test
    @DisplayName("本地归类校验：资料列在惯用过程模型下，断言归入演化过程流 → 判矛盾")
    void classifyContradictionDropped() {
        Map<Integer, String> clauses = Map.of(1,
                "11. 惯用过程模型：瀑布模型；V模型；增量过程模型；原型模型，螺旋模型；并发模型");
        assertTrue(ClaimVerifier.classificationContradiction(
                "螺旋模型则属于演化过程流，融合了迭代与风险分析[1]。", clauses));
    }

    @Test
    @DisplayName("本地归类校验：断言与资料归类一致或为其子集 → 不判矛盾")
    void classifyConsistentKept() {
        Map<Integer, String> clauses = Map.of(1,
                "11. 惯用过程模型：瀑布模型；V模型；增量过程模型；原型模型，螺旋模型；并发模型");
        assertFalse(ClaimVerifier.classificationContradiction("瀑布模型属于惯用过程模型[1]。", clauses));
        assertFalse(ClaimVerifier.classificationContradiction("螺旋模型属于惯用过程模型的一种[1]。", clauses));
    }

    @Test
    @DisplayName("本地归类校验：定义句与嵌在更长词里的主体不误伤")
    void classifyNoFalsePositive() {
        assertFalse(ClaimVerifier.classificationContradiction(
                "过程模型是软件工程中用于指导软件开发活动的结构化框架[1]。",
                Map.of(1, "11. 惯用过程模型：瀑布模型；V模型；增量过程模型；原型模型，螺旋模型；并发模型")));
        assertFalse(ClaimVerifier.classificationContradiction(
                "过程模型属于软件工程的三大要素之一[1]。",
                Map.of(1, "5. 软件工程是一种层次化的技术，包含工具，方法，过程，质量关注点。")));
    }

    @Test
    @DisplayName("本地归类校验：资料多类别列出且含目标类别 → 不判矛盾；目标类别不存在 → 判矛盾")
    void classifyMultiCategory() {
        Map<Integer, String> clauses = Map.of(1, "A类清单：螺旋模型\nB类清单：螺旋模型\n四种过程流：演化过程流");
        assertFalse(ClaimVerifier.classificationContradiction("螺旋模型属于B类清单[1]。", clauses));
        assertTrue(ClaimVerifier.classificationContradiction("螺旋模型属于C类清单[1]。", clauses));
    }

    @Test
    @DisplayName("pin 统一证据号后不再产生 [1][1] 重复角标")
    void pinCollapsesDuplicateMarkers() {
        assertEquals("瀑布是线性流的代表[1]，螺旋属于演化流",
                ClaimVerifier.pin("瀑布是线性流的代表[1]，螺旋属于演化流[2]", 1));
        assertEquals("结论没有角标[3]。",
                ClaimVerifier.pin("结论没有角标。", 3));
    }
}
