package com.kb.module.chat.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DocSearchRouterTest {

    @Test
    @DisplayName("目录型问句：命中，并抽出可用于 like 的关键词")
    void detectDirectoryQuestions() {
        String q1 = "那知识库里面有没有说要学C的文档";
        assertTrue(DocSearchRouter.isDocumentSearchIntent(q1));
        assertEquals("说要学C", DocSearchRouter.extractKeyword(q1));

        String q2 = "有没有关于民法典的文档";
        assertTrue(DocSearchRouter.isDocumentSearchIntent(q2));
        assertEquals("民法典", DocSearchRouter.extractKeyword(q2));

        String q3 = "列出所有和合同相关的文件";
        assertTrue(DocSearchRouter.isDocumentSearchIntent(q3));
        assertEquals("合同", DocSearchRouter.extractKeyword(q3));
    }

    @Test
    @DisplayName("纯目录问句：关键词为空，表示要看全部文档")
    void listAllDocuments() {
        assertEquals("", DocSearchRouter.extractKeyword("列出所有文档"));
        assertEquals("", DocSearchRouter.extractKeyword("当前知识库有哪些文件？"));
        assertTrue(DocSearchRouter.isDocumentSearchIntent("列出所有文档"));
        assertTrue(DocSearchRouter.isDocumentSearchIntent("当前知识库有哪些文件？"));
    }

    @Test
    @DisplayName("内容型问句：名词在前 + 内容动词，必须交回 RAG")
    void contentQuestionsFallBackToRag() {
        assertFalse(DocSearchRouter.isDocumentSearchIntent("文档里有没有规定员工请假流程"));
        assertFalse(DocSearchRouter.isDocumentSearchIntent("资料中有没有提到违约金上限"));
        assertFalse(DocSearchRouter.isDocumentSearchIntent("文件里面有没有说明验收标准"));
    }

    @Test
    @DisplayName("点文档卡片的直问、普通内容提问都不能被误判")
    void normalQuestionsAreNotRouted() {
        assertFalse(DocSearchRouter.isDocumentSearchIntent(
                "请阅读这篇文档《中华人民共和国民法典》，说明它主要讲了什么。"));
        assertFalse(DocSearchRouter.isDocumentSearchIntent("放弃继承权需要满足哪些形式要件"));
        assertFalse(DocSearchRouter.isDocumentSearchIntent("合同违约要承担什么责任"));
        assertFalse(DocSearchRouter.isDocumentSearchIntent("怎么申请报销"));
    }

    @Test
    @DisplayName("事故回归：生活常识问法不得判成目录检索")
    void lifeQuestionsAreNotDocSearch() {
        for (String q : List.of("我可以在学习开车吗", "可以在学习里面养狗吗",
                "可以在宿舍养狗吗", "可以自己开车吗", "学校里能骑电动车吗")) {
            assertFalse(DocSearchRouter.isDocumentSearchIntent(q), q);
        }
    }

    @Test
    @DisplayName("关键词门禁：口语整句不能拿去 like 标题")
    void spokenKeywordRejected() {
        assertFalse(DocSearchRouter.isUsableKeyword("我可以在学习开车"));
        assertFalse(DocSearchRouter.isUsableKeyword("可以在学习里面养狗"));
        assertFalse(DocSearchRouter.isUsableKeyword("宿舍能不能养狗"));
        assertFalse(DocSearchRouter.isUsableKeyword("一个特别特别长的整句描述超过十六个字符上限"));

        assertTrue(DocSearchRouter.isUsableKeyword(""));
        assertTrue(DocSearchRouter.isUsableKeyword("民法典"));
        assertTrue(DocSearchRouter.isUsableKeyword("2025"));
        assertTrue(DocSearchRouter.isUsableKeyword("C++"));
        assertTrue(DocSearchRouter.isUsableKeyword("学生手册"));
    }

    @Test
    @DisplayName("显式问文档、但线索是口语整句 → 整句退回 RAG")
    void docNounWithSpokenClueFallsBack() {
        assertFalse(DocSearchRouter.isDocumentSearchIntent("有没有我可以在学习开车这样的文档"));
        assertTrue(DocSearchRouter.hasDocNoun("有没有我可以在学习开车这样的文档"));
        assertFalse(DocSearchRouter.hasDocNoun("我可以在学习开车吗"));
    }

    @Test
    @DisplayName("边界：空串、超长问句不路由")
    void edgeCases() {
        assertFalse(DocSearchRouter.isDocumentSearchIntent(null));
        assertFalse(DocSearchRouter.isDocumentSearchIntent("   "));
        assertFalse(DocSearchRouter.isDocumentSearchIntent(
                "我在整理部门制度汇编，想确认一下当前这个知识库里面到底有没有关于采购合同审批流程的文档，如果有的话请一并列出来"));
    }

    @Test
    @DisplayName("关键词清洗：保留实体、剥掉口语与标点")
    void keywordCleaning() {
        assertEquals("采购合同", DocSearchRouter.extractKeyword("知识库里有没有关于采购合同的文档？"));
        assertEquals("2025", DocSearchRouter.extractKeyword("有哪些2025年的文件"));
        assertEquals("C", DocSearchRouter.extractKeyword("有没有C的文档"));
        assertEquals("Java", DocSearchRouter.extractKeyword("那Java呢？"));
        assertEquals("C++", DocSearchRouter.extractKeyword("那C++呢？"));
    }
}
