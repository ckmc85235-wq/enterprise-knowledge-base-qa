package com.kb.module.rag.service;

import com.kb.module.rag.dto.SearchHit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SubjectFilterTest {

    private static SearchHit hit(int index, String content) {
        SearchHit hit = new SearchHit();
        hit.setIndex(index);
        hit.setContent(content);
        return hit;
    }

    @Test
    @DisplayName("学生问题：剔除只讲工作人员/考生的块")
    void dropsStaffAndCandidateChunksForStudentQuestion() {
        List<SearchHit> hits = List.of(
                hit(1, "第十条 招生工作人员有下列情形之一的，依法给予处分；违规录取考生的，取消资格。"),
                hit(2, "第五条 给予违纪学生处分设置处分期限，警告一般为9个月。"));
        List<SearchHit> kept = SubjectFilter.filter("因违法犯罪受处罚者是否丧失保研资格", hits);
        assertEquals(1, kept.size());
        assertEquals(2, kept.get(0).getIndex());
    }

    @Test
    @DisplayName("教职工问题：不过滤，保留全部")
    void keepsAllForStaffQuestion() {
        List<SearchHit> hits = List.of(
                hit(1, "第十条 招生工作人员违规的，依法给予处分。"),
                hit(2, "第五条 给予违纪学生处分设置处分期限。"));
        assertEquals(2, SubjectFilter.filter("教师违规怎么处理", hits).size());
    }

    @Test
    @DisplayName("过滤后为空时回退原列表，避免误杀")
    void fallsBackWhenEverythingFiltered() {
        List<SearchHit> hits = List.of(hit(1, "招生工作人员违规的，依法给予处分。"));
        assertEquals(1, SubjectFilter.filter("学生保研条件", hits).size());
    }
}
