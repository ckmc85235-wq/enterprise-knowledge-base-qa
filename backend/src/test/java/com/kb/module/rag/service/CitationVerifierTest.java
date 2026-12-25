package com.kb.module.rag.service;

import com.kb.module.rag.dto.SearchHit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CitationVerifierTest {

    private static SearchHit hit(int index, String content) {
        SearchHit hit = new SearchHit();
        hit.setIndex(index);
        hit.setContent(content);
        return hit;
    }

    @Test
    @DisplayName("唯一命中：证据只在 [2] 里，[1] 改指 [2]")
    void repointsWhenOnlyOtherHitHasEvidence() {
        List<SearchHit> hits = List.of(
                hit(1, "第一章 总则 第一条 为规范学生管理行为，维护学校正常的教育教学秩序。"),
                hit(2, "第五条 警告、严重警告处分期限一般为9个月，记过和留校察看处分期限一般为12个月。"));
        String answer = "警告、严重警告处分期限一般为9个月 [1]。";
        assertEquals("警告、严重警告处分期限一般为9个月 [2]。",
                CitationVerifier.verify(answer, hits));
    }

    @Test
    @DisplayName("多处命中：两块都含 9个月，保留原角标")
    void keepsMarkerWhenMultipleHitsMatch() {
        List<SearchHit> hits = List.of(
                hit(1, "处分期限一般为9个月，从作出处分决定之日计算。"),
                hit(2, "警告、严重警告处分期限一般为9个月。"));
        String answer = "处分期限一般为9个月 [1]。";
        assertEquals(answer, CitationVerifier.verify(answer, hits));
    }

    @Test
    @DisplayName("无数字证据：不做任何改写")
    void leavesSentenceWithoutEvidence() {
        List<SearchHit> hits = List.of(hit(1, "第一条 为规范学生管理行为。"));
        String answer = "学校应当规范学生管理行为 [1]。";
        assertEquals(answer, CitationVerifier.verify(answer, hits));
    }

    @Test
    @DisplayName("引号原文+条号：证据在 [2]，[1] 改指 [2]")
    void repointsByQuoteAndArticle() {
        List<SearchHit> hits = List.of(
                hit(1, "第一章 总则 第一条 为规范学生管理行为。第二条 给予学生的处分应当与过错程度相适应。第三条 本规定适用于全日制本科生。"),
                hit(2, "第二章 处分种类和运用 第五条 在处分期限内再次受到处分的，处分期限从前一处分解除之日起计算。"));
        String answer = "依据：第五条明确“在处分期限内再次受到处分的，处分期限从前一处分解除之日起计算”[1]。";
        assertEquals("依据：第五条明确“在处分期限内再次受到处分的，处分期限从前一处分解除之日起计算”[2]。",
                CitationVerifier.verify(answer, hits));
    }

    @Test
    @DisplayName("唯一候选就是原角标：不改")
    void keepsWhenOnlyCurrentMatches() {
        List<SearchHit> hits = List.of(hit(1, "处分期限一般为9个月。"));
        String answer = "处分期限一般为9个月 [1]。";
        assertEquals(answer, CitationVerifier.verify(answer, hits));
    }
}
