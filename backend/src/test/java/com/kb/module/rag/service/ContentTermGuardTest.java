package com.kb.module.rag.service;

import com.kb.module.rag.dto.SearchHit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ContentTermGuardTest {

    private static SearchHit hit(int index, String content) {
        SearchHit hit = new SearchHit();
        hit.setIndex(index);
        hit.setContent(content);
        return hit;
    }

    @Test
    @DisplayName("泛词提问：只保留含实义词的块，别名算命中")
    void keepsOnlyChunksWithContentTerm() {
        List<SearchHit> hits = List.of(
                hit(1, "途径1：通过对源程序中各种高级语言语句的使用频度进行统计来分析改进；途径2：面向编译优化代码生成。"),
                hit(2, "学校确定推荐免试研究生人选，应当建立公开、公平、公正的程序。"));
        List<SearchHit> kept = ContentTermGuard.filter("考研的途径有哪些", hits);
        assertEquals(1, kept.size());
        assertEquals(2, kept.get(0).getIndex());
    }

    @Test
    @DisplayName("没有泛词时不做过滤")
    void skipsWhenNoGenericWord() {
        List<SearchHit> hits = List.of(hit(1, "学生宿舍禁止饲养宠物。"));
        assertEquals(1, ContentTermGuard.filter("可以在宿舍养猫吗", hits).size());
    }

    @Test
    @DisplayName("全部被过滤时回退原列表，避免误杀")
    void fallsBackWhenNothingMatches() {
        List<SearchHit> hits = List.of(hit(1, "途径1：改进指令系统。"));
        assertEquals(1, ContentTermGuard.filter("考研的途径有哪些", hits).size());
    }

    @Test
    @DisplayName("实义词提取：剥离泛词与疑问词")
    void extractsContentTerms() {
        assertTrue(ContentTermGuard.terms("考研的途径有哪些").contains("考研"));
        assertTrue(ContentTermGuard.terms("转专业的条件是什么").contains("转专业"));
        assertTrue(ContentTermGuard.terms("可以在宿舍养猫吗").isEmpty());
    }
}
