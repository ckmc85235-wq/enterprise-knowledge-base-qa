package com.kb.common.util;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 引用幻觉清洗（sanitize）单测：对应线上 CITE_HALLUCINATION 场景的确定性回归。
 */
class CitationParserTest {

    @Test
    void 混合有效与无效角标_剔除无效保留有效() {
        CitationParser.SanitizeResult r = CitationParser.sanitize(
                "依据[1]的说法，另有[9]补充。", Set.of(1, 2, 3));
        assertEquals(1, r.removed());
        assertFalse(r.answer().contains("[9]"));
        assertTrue(r.answer().contains("[1]"));
        assertEquals("依据[1]的说法，另有补充。", r.answer());
    }

    @Test
    void 全部无效角标_全部剔除() {
        CitationParser.SanitizeResult r = CitationParser.sanitize(
                "引用[7]与[8]不存在。", Set.of());
        assertEquals(2, r.removed());
        assertEquals("引用与不存在。", r.answer());
    }

    @Test
    void 连续重复句_折叠为一句() {
        CitationParser.SanitizeResult r = CitationParser.sanitize(
                "知识库中共有4个文档。\n知识库中共有4个文档。", Set.of(1));
        assertEquals(0, r.removed());
        assertEquals("知识库中共有4个文档。", r.answer());
    }

    @Test
    void 非相邻重复句_全文只保留首现() {
        CitationParser.SanitizeResult r = CitationParser.sanitize(
                "知识库中没有足够信息。\n\n资料中未涉及电价标准、电力价格监管。\n"
                        + "知识库中没有足够信息。\n因此无法判断该电价是否违法。",
                Set.of(1));
        assertEquals(0, r.removed());
        String body = r.answer();
        assertEquals(1, body.split("知识库中没有足够信息。", -1).length - 1);
        assertTrue(body.contains("资料中未涉及电价标准"));
        assertTrue(body.contains("因此无法判断该电价是否违法。"));
    }

    @Test
    void 同句不同角标_折叠保留首个() {
        CitationParser.SanitizeResult r = CitationParser.sanitize(
                "员工入职满一年可以申请年假 [1]。\n员工入职满一年可以申请年假 [2]。", Set.of(1, 2));
        assertEquals(0, r.removed());
        assertEquals(1, r.answer().split("员工入职满一年可以申请年假", -1).length - 1);
        assertTrue(r.answer().contains("[1]"));
        assertFalse(r.answer().contains("[2]"));
    }

    @Test
    void 无角标_原样返回() {
        CitationParser.SanitizeResult r = CitationParser.sanitize("普通回答，没有引用。", Set.of(1));
        assertEquals(0, r.removed());
        assertEquals("普通回答，没有引用。", r.answer());
    }

    @Test

    void 同一有效角标多次出现_只剔无效不剔有效() {
        CitationParser.SanitizeResult r = CitationParser.sanitize(
                "[1]开头 [2]中间 [1]结尾。", Set.of(1));
        assertEquals(1, r.removed());
        assertTrue(r.answer().startsWith("[1]"));
        assertTrue(r.answer().endsWith("[1]结尾。"));
        assertFalse(r.answer().contains("[2]"));
    }

    @Test
    void 相邻重复角标_折叠为一个() {
        CitationParser.SanitizeResult r = CitationParser.sanitize(
                "螺旋模型属于惯用过程模型[1][1]。", Set.of(1));
        assertEquals(0, r.removed());
        assertEquals("螺旋模型属于惯用过程模型[1]。", r.answer());
    }

    @Test
    void 相邻重复角标带空格与三连_全部折叠() {
        CitationParser.SanitizeResult r = CitationParser.sanitize(
                "结论A [2] [2] [2]，结论B [1]。", Set.of(1, 2));
        assertEquals(0, r.removed());
        assertFalse(r.answer().contains("[2] [2]"));
        assertTrue(r.answer().contains("[2]，结论B"));
        assertTrue(r.answer().endsWith("结论B [1]。"));
    }

    @Test
    void 非相邻相同角标_不折叠() {
        CitationParser.SanitizeResult r = CitationParser.sanitize(
                "[1]开头 [2]中间 [1]结尾。", Set.of(1, 2));
        assertTrue(r.answer().startsWith("[1]"));
        assertTrue(r.answer().endsWith("[1]结尾。"));
    }
}
