package com.kb.module.ingestion.parser;

import com.kb.common.util.ChunkModels;

import java.util.List;

/**
 * 目录页过滤器（治本方案）：在解析产物进入分块前剔除目录页，使标题碎片分块根本不入库。
 *
 * 判定启发式（针对中文文档目录页的版式特征）：
 * - 目录行通常以页码结尾（如“第一章 总则………001”）或含大量点线；
 * - 一页中“以 1~4 位数字结尾的行”占非空行比例 ≥ 0.5，且非空行数 ≥ 8，判为目录页。
 *
 * 防误杀设计：
 * - 正文页的条款编号（“第九百五十一条”等）以汉字结尾，不会命中；
 * - 行数下限（≥8）避免短正文段落被误判；
 * - 仅过滤整页，页内部分目录行的正文页不受影响。
 */
public final class TocPageFilter {

    private TocPageFilter() {
    }

    private static final int MIN_LINES = 8;
    private static final double TOC_RATIO = 0.5;

    public static boolean isTocPage(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        int nonEmpty = 0;
        int tocLike = 0;
        for (String line : text.split("\n")) {
            String t = line.strip();
            if (t.isEmpty()) {
                continue;
            }
            nonEmpty++;
            if (isTocLine(t)) {
                tocLike++;
            }
        }
        return nonEmpty >= MIN_LINES && (double) tocLike / nonEmpty >= TOC_RATIO;
    }

    private static boolean isTocLine(String line) {
        // ① 以 1~4 位页码结尾（可含右括号），且行内含章节/标题文字或点线
        if (line.matches(".*[^0-9]\\s*[（(]?\\d{1,4}[）)]?\\s*$")) {
            return true;
        }
        // ② 点线主导的行（…… 或 . . . 连续出现）
        return line.matches(".*([.…·]{3,}|(\\s*\\.\\s*){6,}).*") && line.matches(".*\\p{IsHan}.*");
    }

    /** 批量过滤：剔除目录页（log 由调用方输出） */
    public static List<ChunkModels.ChunkSource> filterTocPages(List<ChunkModels.ChunkSource> blocks) {
        return blocks.stream().filter(b -> !isTocPage(b.text())).toList();
    }
}
