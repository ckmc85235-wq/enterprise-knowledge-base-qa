package com.kb.module.rag.service;

import java.util.regex.Pattern;

public final class QueryType {

    private static final Pattern SUMMARY = Pattern.compile(
            "(总结|概括|概述|主要讲|讲了什么|讲了啥|主要内容|主要说|全文|整体结构|框架|章节|目录|梳理"
                    + "|重要校规|重要规定|主要规定|列举|列出)");

    private QueryType() {
    }

    public static boolean isSummary(String question) {
        return question != null && SUMMARY.matcher(question).find();
    }
}
