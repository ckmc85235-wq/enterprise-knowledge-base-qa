package com.kb.module.rag.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * overlap 去重判定单测：覆盖 overlap=20/40/60/80 四档配置与反例。
 * 对应论文实验矩阵中的 overlap 参数组——任一配置下去重均不得失效（漏检）或误删。
 */
class RetrievalServiceDedupTest {

    /**
     * 构造内容多样的长文本：每 8 字含递增编号（如“学籍条款007号…”），
     * 保证任意 20 字窗口内的内容在全串中唯一——使探针命中必须真的匹配对应 overlap 长度。
     * 区分度验证：删除 OVERLAP_PROBES 中的 20 档后，overlapAt20 测试应失败。
     */
    private static String uniqueBody(int length) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; sb.length() < length; i++) {
            sb.append(String.format("学籍条款%03d号：学生应当按时完成学业并遵守校规。", i));
        }
        return sb.substring(0, length);
    }

    @Test
    void overlapAt20Detected() {
        String prevFull = uniqueBody(260);
        String next = prevFull.substring(prevFull.length() - 20) + uniqueBody(180);
        assertTrue(RetrievalService.overlapDuplicate(prevFull, next), "overlap=20 应判重叠（依赖 20 字探针）");
    }

    @Test
    void overlapAt40Detected() {
        String prevFull = uniqueBody(280);
        String next = prevFull.substring(prevFull.length() - 40) + uniqueBody(180);
        assertTrue(RetrievalService.overlapDuplicate(prevFull, next), "overlap=40（论文实验配置）应判重叠（依赖 40 字探针）");
    }

    @Test
    void overlapAt60Detected() {
        String prevFull = uniqueBody(300);
        String next = prevFull.substring(prevFull.length() - 60) + uniqueBody(180);
        assertTrue(RetrievalService.overlapDuplicate(prevFull, next), "overlap=60 应判重叠（依赖 60 字探针）");
    }

    @Test
    void overlapAt80Detected() {
        String prevFull = uniqueBody(320);
        String next = prevFull.substring(prevFull.length() - 80) + uniqueBody(180);
        assertTrue(RetrievalService.overlapDuplicate(prevFull, next), "overlap=80（当前配置）应判重叠");
    }

    @Test
    void differentContentNotDeduped() {
        // 同章不同条文：内容完全不同，不得判重叠（地役权案例教训）
        String prevFull = "第三百七十七条【地役权期限】地役权期限由当事人约定；但是不得超过土地承包经营权、建设用地使用权等用益物权的剩余期限。";
        String next = "第三百八十二条【地役权对需役地及其上权利的不可分性】需役地以及需役地上的土地承包经营权、建设用地使用权部分转让时，转让部分涉及地役权的，受让人同时享有地役权。";
        assertFalse(RetrievalService.overlapDuplicate(prevFull, next), "同章不同条文不得误删");
    }

    @Test
    void shortFragmentContainedDetected() {
        // 目录碎片：后块整体被前块包含
        String prevFull = "东华大学本科生学籍管理规定……1013、东华大学学生学位授予规定……1074、东华大学本科生课程考核管理规定……";
        String next = "东华大学本科生学籍管理规定……1013";
        assertTrue(RetrievalService.overlapDuplicate(prevFull, next), "目录碎片整体包含应判重叠");
    }

    @Test
    void distinctTopicsWithCommonWordNotDeduped() {
        // 仅共享常见词开头（如都以“第十五条”起），主体不同 → 不得误删（防尾部窗口误中）
        String prevFull = "第十五条 地役权" + "甲".repeat(200);
        String next = "第十五条 地役权" + "乙".repeat(180);
        assertFalse(RetrievalService.overlapDuplicate(prevFull, next), "同开头不同主体不得误删");
    }

    @Test
    void emptyOrNullExceptionSafe() {
        assertFalse(RetrievalService.overlapDuplicate(null, "x"));
        assertFalse(RetrievalService.overlapDuplicate("x", null));
        assertFalse(RetrievalService.overlapDuplicate("", "x"));
        assertFalse(RetrievalService.overlapDuplicate("x", ""));
    }
}
