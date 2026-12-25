package com.kb.module.rag.service;

import com.kb.module.rag.dto.SearchHit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DiversitySelectorTest {

    private static SearchHit hit(int index, String heading) {
        SearchHit hit = new SearchHit();
        hit.setIndex(index);
        hit.setDocumentId(38L);
        hit.setHeading(heading);
        return hit;
    }

    @Test
    @DisplayName("同章最多 2 条，其他章节优先补位")
    void capsSameHeading() {
        List<SearchHit> hits = List.of(
                hit(1, "第一章 总则"), hit(2, "第一章 总则"), hit(3, "第一章 总则"),
                hit(4, "第二章 处分"), hit(5, "第一章 总则"));
        List<SearchHit> chosen = DiversitySelector.softCap(hits, 5, 2);
        assertEquals(5, chosen.size());
        assertTrue(chosen.subList(0, 3).stream().anyMatch(h -> "第二章 处分".equals(h.getHeading())));
    }

    @Test
    @DisplayName("候选全是同章：回填保证数量不减少")
    void backfillsWhenOnlyOneHeading() {
        List<SearchHit> hits = List.of(
                hit(1, "第一章 总则"), hit(2, "第一章 总则"), hit(3, "第一章 总则"));
        assertEquals(3, DiversitySelector.softCap(hits, 3, 2).size());
    }

    @Test
    @DisplayName("heading 为空按文档分桶")
    void groupsEmptyHeadingByDocument() {
        SearchHit a = hit(1, "");
        SearchHit b = hit(2, "");
        assertEquals(2, DiversitySelector.softCap(List.of(a, b), 5, 2).size());
    }
}
