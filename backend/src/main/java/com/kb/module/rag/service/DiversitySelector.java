package com.kb.module.rag.service;

import com.kb.module.rag.dto.SearchHit;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class DiversitySelector {

    private static final int MAX_PER_HEADING = 2;

    private DiversitySelector() {
    }

    public static List<SearchHit> softCap(List<SearchHit> hits, int limit, int maxPerHeading) {
        if (hits == null || hits.isEmpty() || limit <= 0) {
            return hits;
        }
        int cap = maxPerHeading <= 0 ? MAX_PER_HEADING : maxPerHeading;
        Map<String, Integer> counts = new HashMap<>();
        List<SearchHit> chosen = new ArrayList<>();
        List<SearchHit> overflow = new ArrayList<>();
        for (SearchHit hit : hits) {
            if (chosen.size() >= limit) {
                break;
            }
            String key = key(hit);
            int used = counts.getOrDefault(key, 0);
            if (used < cap) {
                chosen.add(hit);
                counts.put(key, used + 1);
            } else {
                overflow.add(hit);
            }
        }
        for (SearchHit hit : overflow) {
            if (chosen.size() >= limit) {
                break;
            }
            chosen.add(hit);
        }
        return chosen;
    }

    private static String key(SearchHit hit) {
        String heading = hit.getHeading() == null ? "" : hit.getHeading().replaceAll("[\\s\\u00A0\\u3000]+", "");
        if (heading.isBlank()) {
            return "doc-" + hit.getDocumentId();
        }
        return hit.getDocumentId() + "|" + heading;
    }
}
