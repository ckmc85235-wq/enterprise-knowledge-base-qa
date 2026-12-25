package com.kb.module.rag.service;

import com.kb.module.rag.dto.SearchHit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AnswerabilityGateTest {

    private static SearchHit hit(int index, String content) {
        SearchHit hit = new SearchHit();
        hit.setIndex(index);
        hit.setContent(content);
        return hit;
    }

    @Test
    @DisplayName("超期问句且无覆盖条款 → 固定话术，引用到期前条款")
    void boundaryQuestionWithoutCoverage() {
        List<SearchHit> hits = List.of(
                hit(1, "第三十三条 学生在其处分期限内，表现较好且无违纪行为，可申请解除处分。"
                        + "在处分期限到期前的15日内，拟解除处分者须向所在学院提出申请。"),
                hit(2, "第七条 学生对处分决定有异议的，可以在接到决定书之日起10日内提出申诉。"));
        String answer = AnswerabilityGate.answer("超过处分期限后能否申请消除", hits);
        assertNotNull(answer);
        assertTrue(answer.contains("15 日内"));
        assertTrue(answer.contains("[1]"));
        assertTrue(answer.contains("未规定逾期后"));
    }

    @Test
    @DisplayName("普通问句、或有覆盖条款时不拦")
    void noGateWhenCoveredOrIrrelevant() {
        List<SearchHit> hits = List.of(hit(1, "第三十三条 在处分期限到期前的15日内提出申请。"));
        assertNull(AnswerabilityGate.answer("处分期限是多久", hits));
        assertNull(AnswerabilityGate.answer("逾期未申请还能补吗",
                List.of(hit(1, "逾期未申请解除的，可在下一学期重新申请，逾期不再受理。"))));
    }

    @Test
    @DisplayName("一次性/合并问句且无明确条款 → 固定话术")
    void polarityQuestionWithoutExplicitRule() {
        List<SearchHit> hits = List.of(
                hit(1, "第五条 在处分期限内再次受到处分的，处分期限从前一处分解除之日起计算。"),
                hit(2, "第十三条 学生有下列妨害校园公共安全行为之一的，给予警告以上处分。"));
        String answer = PolarityGate.answer("处分叠加了的话消除是一个一个消除还是可以一次性消除", hits);
        assertNotNull(answer);
        assertTrue(answer.contains("[1]"));
        assertTrue(answer.contains("未明确规定多个处分能否合并"));
    }

    @Test
    @DisplayName("有明确合并/分别条款时不拦")
    void polarityGateSkippedWhenExplicit() {
        List<SearchHit> hits = List.of(
                hit(1, "第五条 处分期限从前一处分解除之日起计算。"),
                hit(2, "第三十四条 多个处分不得合并为一次申请解除，应当分别申请。"));
        assertNull(PolarityGate.answer("处分叠加了可以一次性消除吗", hits));
    }
}
