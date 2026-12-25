package com.kb.module.rag.service;

import com.kb.module.rag.dto.SearchHit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CitationBinderTest {

    private static SearchHit hit(int index, String heading, String content) {
        SearchHit h = new SearchHit();
        h.setIndex(index);
        h.setHeading(heading);
        h.setContent(content);
        h.setContext(content);
        return h;
    }

    @Test
    @DisplayName("条号角标 [35(一)] 映射到含该条的片段序号")
    void bindsArticleWithClause() {
        List<SearchHit> hits = List.of(
                hit(1, "第四章 处分程序", "第三十三条 学生可在处分期限届满前15日内提出申请。"),
                hit(2, "第二章 处分种类", "第三十五条 处分期限一般为9个月；记过为12个月。"));
        String answer = "一次性伤残补助金为27个月本人工资 [35(一)]。";
        assertEquals("一次性伤残补助金为27个月本人工资 [2]。", CitationBinder.bind(answer, hits));
    }

    @Test
    @DisplayName("中文条号 [第三十五条] 同样映射")
    void bindsChineseArticle() {
        List<SearchHit> hits = List.of(
                hit(1, "第四章", "第三十三条 十五日内申请。"),
                hit(2, "第二章", "第三十五条 9个月。"));
        assertEquals("期限为9个月 [2]。", CitationBinder.bind("期限为9个月 [第三十五条]。", hits));
    }

    @Test
    @DisplayName("无条号的 [条一、二] 直接删除，不留死标记")
    void dropsUnresolvableMarker() {
        List<SearchHit> hits = List.of(hit(1, "第一章", "第一条 为规范学生管理行为。"));
        String answer = "分为两步 [条一、二]，另有附件要求 [附件1]。";
        assertEquals("分为两步，另有附件要求。", CitationBinder.bind(answer, hits));
    }

    @Test
    @DisplayName("整段没有角标时按原文重合回填")
    void backfillsByOverlap() {
        List<SearchHit> hits = List.of(
                hit(1, "第四章", "严禁在宿舍楼内饲养宠物，违反者给予警告处分。"),
                hit(2, "第二章", "处分期限一般为九个月。"));
        String answer = "不可以。\n根据手册第四章，严禁在宿舍楼内饲养宠物，违反者给予警告处分。\n建议遵守规定。";
        String bound = CitationBinder.bind(answer, hits);
        assertTrue(bound.contains("饲养宠物，违反者给予警告处分 [1]"), bound);
        assertFalse(bound.contains("建议遵守规定 [1]"), "与原文无关的句子不应挂角标");
    }

    @Test
    @DisplayName("已有合法角标时不做回填")
    void keepsExistingCitation() {
        List<SearchHit> hits = List.of(hit(1, "第四章", "严禁在宿舍楼内饲养宠物。"));
        String answer = "不可以，严禁饲养宠物 [1]。";
        assertEquals(answer, CitationBinder.bind(answer, hits));
    }

    @Test
    @DisplayName("两块都含该条号时不猜，直接删标记")
    void ambiguousArticleLeavesMark() {
        List<SearchHit> hits = List.of(
                hit(1, "A", "第五条 甲。"),
                hit(2, "B", "第五条 乙。"));
        assertEquals("规定如此。", CitationBinder.bind("规定如此 [第五条]。", hits));
    }

    @Test
    @DisplayName("同章多块都含宿舍类词汇时，按最长公共子串定位到真正来源块")
    void picksLongestSource() {
        List<SearchHit> hits = List.of(
                hit(1, "第四章 日常管理", "（十三）住宿者携带出宿舍楼的物品须登记，晚上9时后访客不得留宿。"),
                hit(2, "第四章 日常管理", "严禁在宿舍楼内饲养宠物，违反者给予警告处分。"),
                hit(3, "第四章 日常管理", "生活垃圾分类按《上海市生活垃圾管理条例》执行。"));
        String answer = "不可以。\n根据手册第四章，严禁在宿舍楼内饲养宠物，违反者给予警告处分。\n建议遵守规定。";
        String bound = CitationBinder.bind(answer, hits);
        assertTrue(bound.contains("给予警告处分 [2]"), bound);
    }

    @Test
    @DisplayName("最长公共子串只算连续片段")
    void computesLongestCommon() {
        assertEquals(4, CitationBinder.longestCommon("宿舍楼内饲养", "宿舍楼内登记"));
        assertEquals(0, CitationBinder.longestCommon("甲乙丙", "丁戊己"));
    }

    @Test
    @DisplayName("引文优先：hits 里没有该块时，仍按模型看到的引文挂上序号")
    void bindsFromEvidenceWhenHitsLack() {
        List<SearchHit> hits = List.of(hit(1, "第三章", "违反学校规定的其他情形。"));
        // 模型实际看到的引文来自第 7 块，但该块已不在 hits（被 Self-RAG 合并截断）
        String answer = "不可以。\n根据手册，严禁在宿舍楼内饲养宠物。\n建议遵守规定。";
        String bound = CitationBinder.bind(answer, hits, Map.of(7, "严禁在宿舍楼内饲养宠物，违反者给予警告处分。"));
        assertTrue(bound.contains("严禁在宿舍楼内饲养宠物 [7]"), bound);
    }

    @Test
    @DisplayName("中文数字互转")
    void convertsNumbers() {
        assertEquals(35, CitationBinder.toInt("三十五"));
        assertEquals(5, CitationBinder.toInt("五"));
        assertEquals(10, CitationBinder.toInt("十"));
        assertEquals(12, CitationBinder.toInt("12"));
        assertEquals("三十五", CitationBinder.toChinese(35));
        assertEquals("十", CitationBinder.toChinese(10));
    }
}
