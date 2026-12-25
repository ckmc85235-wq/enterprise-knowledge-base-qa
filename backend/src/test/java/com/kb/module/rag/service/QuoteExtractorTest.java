package com.kb.module.rag.service;

import com.kb.module.rag.dto.SearchHit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QuoteExtractorTest {

    private static SearchHit hit(int index, String content) {
        SearchHit hit = new SearchHit();
        hit.setIndex(index);
        hit.setContent(content);
        return hit;
    }

    @Test
    @DisplayName("解析：正常数组、空数组、垃圾输出")
    void parsesQuotes() {
        List<QuoteExtractor.Quote> parsed = QuoteExtractor.parse(
                "{\"quotes\":[{\"chunk\":2,\"text\":\"处分期限一般为9个月\"}]}");
        assertEquals(1, parsed.size());
        assertEquals(2, parsed.get(0).chunk());

        assertTrue(QuoteExtractor.parse("{\"quotes\":[]}").isEmpty());
        assertNull(QuoteExtractor.parse("模型不想说话"));
        assertNull(QuoteExtractor.parse("{\"quotes\":\"x\"}"));
    }

    @Test
    @DisplayName("校验：逐字存在才保留，改写/过短/块号不存在都丢弃")
    void keepsOnlyVerbatimQuotes() {
        List<SearchHit> hits = List.of(
                hit(1, "第一章 总则 第一条 为规范学生管理行为。"),
                hit(2, "第五条 警告、严重警告处分期限一般为9个月，记过和留校察看处分期限一般为12个月。"));
        List<QuoteExtractor.Quote> verified = QuoteExtractor.verify(List.of(
                new QuoteExtractor.Quote(2, "处分期限一般为9个月"),
                new QuoteExtractor.Quote(2, "处分期限通常是九个月"),
                new QuoteExtractor.Quote(1, "为规范学生管理工作"),
                new QuoteExtractor.Quote(9, "处分期限一般为9个月")), hits);
        assertEquals(1, verified.size());
        assertEquals("处分期限一般为9个月", verified.get(0).text());
    }

    @Test
    @DisplayName("空白差异不影响逐字校验")
    void ignoresWhitespace() {
        List<SearchHit> hits = List.of(hit(1, "在处分期限到期前的 15 日内提出申请"));
        List<QuoteExtractor.Quote> verified = QuoteExtractor.verify(
                List.of(new QuoteExtractor.Quote(1, "到期前的15日内提出申请")), hits);
        assertEquals(1, verified.size());
    }

    @Test
    @DisplayName("问金额时把含数值的原文句一并补进引文")
    void augmentsNumericQuotes() {
        List<SearchHit> hits = List.of(hit(1,
                "第三十五条 职工因工致残被鉴定为一级伤残的，一次性伤残补助金为27个月的本人工资。"
                        + "伤残津贴按本人工资的90%按月支付。"));
        List<QuoteExtractor.Quote> base = List.of(
                new QuoteExtractor.Quote(1, "一次性伤残补助金为27个月的本人工资"));
        List<QuoteExtractor.Quote> out = QuoteExtractor.augmentNumeric(
                "我在工地被砸伤，医院判定为一级伤残，可以给我多少钱", hits, base);
        assertTrue(out.size() >= 2, out.toString());
        assertTrue(out.stream().anyMatch(q -> q.text().contains("90%")), out.toString());
    }

    @Test
    @DisplayName("非数值、非清单型问句不扩充引文")
    void skipsAugmentForNonNumericAsk() {
        List<SearchHit> hits = List.of(hit(1, "一次性伤残补助金为27个月的本人工资。伤残津贴按90%支付。"));
        List<QuoteExtractor.Quote> base = List.of(new QuoteExtractor.Quote(1, "一次性伤残补助金为27个月"));
        assertEquals(base, QuoteExtractor.augmentNumeric("一级伤残的待遇规定", hits, base));
    }
}
