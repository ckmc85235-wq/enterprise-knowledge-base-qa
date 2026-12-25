package com.kb.module.rag.service;

import com.kb.module.rag.dto.SearchHit;

import java.util.List;

/**
 * 可答性门禁的唯一入口。
 *
 * <p>每个门禁只回答一个问题："这个问题是否超出了知识库能覆盖的范围"。
 * 命中即返回固定话术，不调用模型。新增门禁只需在 {@link #GATES} 里追加一项，
 * 不用再改 ChatService 里的 if 链。
 */
public final class QueryGates {

    /** kind 用于 meta 与日志排查（boundary / polarity / ...） */
    public record Hit(String kind, String answer) {
    }

    private interface Gate {
        String kind();

        String answer(String question, List<SearchHit> hits);
    }

    private static final List<Gate> GATES = List.of(
            new Gate() {
                public String kind() {
                    return "boundary";
                }

                public String answer(String question, List<SearchHit> hits) {
                    return AnswerabilityGate.answer(question, hits);
                }
            },
            new Gate() {
                public String kind() {
                    return "polarity";
                }

                public String answer(String question, List<SearchHit> hits) {
                    return PolarityGate.answer(question, hits);
                }
            });

    private QueryGates() {
    }

    public static Hit check(String question, List<SearchHit> hits) {
        if (question == null || hits == null || hits.isEmpty()) {
            return null;
        }
        for (Gate gate : GATES) {
            String answer = gate.answer(question, hits);
            if (answer != null) {
                return new Hit(gate.kind(), answer);
            }
        }
        return null;
    }
}
