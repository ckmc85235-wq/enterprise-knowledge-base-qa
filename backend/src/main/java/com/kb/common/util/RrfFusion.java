package com.kb.common.util;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reciprocal Rank Fusion. score(d) = Σ 1 / (k + rank), rank 从 1 开始。
 */
public final class RrfFusion {

    private RrfFusion() {}

    public record Ranked(String id, int rank) {}

    public record Fused(String id, double score) {}

    public static List<Fused> fuse(List<List<String>> rankings, int k, int limit) {
        int rrfK = k <= 0 ? 60 : k;
        Map<String, Double> scores = new LinkedHashMap<>();
        if (rankings != null) {
            for (List<String> ranking : rankings) {
                if (ranking == null) {
                    continue;
                }
                int rank = 1;
                for (String id : ranking) {
                    if (id == null || id.isBlank()) {
                        continue;
                    }
                    scores.merge(id, 1.0 / (rrfK + rank), Double::sum);
                    rank++;
                }
            }
        }
        List<Fused> fused = new ArrayList<>();
        scores.forEach((id, score) -> fused.add(new Fused(id, score)));
        fused.sort(Comparator.comparingDouble(Fused::score).reversed());
        if (limit > 0 && fused.size() > limit) {
            return fused.subList(0, limit);
        }
        return fused;
    }
}
