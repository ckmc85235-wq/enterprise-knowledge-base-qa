package com.kb.module.rag.service;

import com.kb.module.rag.dto.SearchHit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RelationGuardTest {

    private static SearchHit hit(String content) {
        SearchHit h = new SearchHit();
        h.setIndex(1);
        h.setContent(content);
        h.setContext(content);
        return h;
    }

    @Test
    @DisplayName("没有直接依据的关系断言保留内容，但标注为推断")
    void marksUnsupportedRelation() {
        List<SearchHit> hits = List.of(hit(
                "社团负责人应具备以下条件：（二）在校期间未受过校纪校规处分。"
                        + "临时党支部承担对入党（入团）积极分子进行培养教育等职责。"));
        String answer = "是，处分会影响入党。根据规定，社团负责人未受过校纪校规处分[1]。";
        String out = RelationGuard.filter(answer, hits);
        assertTrue(out.contains("处分会影响入党（据资料推断）"), out);
        assertTrue(out.contains("社团负责人未受过校纪校规处分"), out);
    }

    @Test
    @DisplayName("原文明确写了关系时保留")
    void keepsSupportedRelation() {
        List<SearchHit> hits = List.of(hit("解除处分后，学生获得表彰、奖励及其他权益不再受原处分影响。"));
        String answer = "解除处分后不再受原处分影响[1]。";
        assertEquals(answer, RelationGuard.filter(answer, hits));
    }

    @Test
    @DisplayName("答案已自带免责表述时不处理")
    void keepsHedgedAnswer() {
        List<SearchHit> hits = List.of(hit("社团负责人应具备未受过处分的条件。"));
        String answer = "资料未规定处分与入党的关系，仅在社团条款中提到入党积极分子[1]。";
        assertEquals(answer, RelationGuard.filter(answer, hits));
    }

    @Test
    @DisplayName("没有关系词的答案原样返回")
    void ignoresPlainAnswer() {
        List<SearchHit> hits = List.of(hit("奖励标准为每人每年10000元。"));
        String answer = "本科生国家奖学金为每人每年10000元[1]。";
        assertEquals(answer, RelationGuard.filter(answer, hits));
    }
}
