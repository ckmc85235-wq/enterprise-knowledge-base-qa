package com.kb.module.ingestion.parser;

import com.kb.common.util.ChunkModels;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 目录页过滤单测：目录页剔除 + 正文页/条款页防误杀 */
class TocPageFilterTest {

    @Test
    void tocPageDetected() {
        String toc = """
                目  录
                第一章 总  则…………………………001
                第二章 学籍管理………………………012
                第三章 课程考核………………………025
                第四章 实践教学………………………038
                第五章 学位授予………………………050
                第六章 奖励与处分……………………062
                第七章 附  则…………………………070
                东华大学本科生学籍管理规定……1013
                东华大学学生学位授予规定……1074
                """;
        assertTrue(TocPageFilter.isTocPage(toc), "目录页（数字结尾行占优）应被识别");
    }

    @Test
    void lawArticlePageNotToc() {
        // 正文页：条款以汉字结尾（第九百五十一条），不得误杀
        String law = """
                第二十五章 行纪合同
                第九百五十一条 【行纪合同定义】行纪合同是行纪人以自己的名义为委托人从事贸易活动，委托人支付报酬的合同。
                第九百五十二条 【行纪人费用负担】行纪人处理委托事务支出的费用，由行纪人负担，但当事人另有约定的除外。
                第九百五十三条 【行纪人保管义务】行纪人占有委托物的，应当妥善保管委托物。
                第九百五十四条 【行纪人处置委托物】委托物交付给行纪人时有瑕疵或者容易腐烂、变质的，经委托人同意，行纪人可以处分该物。
                """;
        assertFalse(TocPageFilter.isTocPage(law), "法条正文页不得误判为目录页");
    }

    @Test
    void shortPageNotToc() {
        // 行数不足下限：不判定
        assertFalse(TocPageFilter.isTocPage("第一章 总  则……001\n第二章 学籍管理……012"));
    }

    @Test
    void filterRemovesTocBlocks() {
        ChunkModels.ChunkSource toc = new ChunkModels.ChunkSource(
                "目  录\n第一章 总  则……001\n第二章 学籍管理……012\n第三章 课程考核……025\n第四章 实践教学……038\n第五章 学位授予……050\n第六章 奖励……062\n第七章 附则……070\n附录 A……080", 2, "目录");
        ChunkModels.ChunkSource body = new ChunkModels.ChunkSource(
                "第一章 总  则\n第一条 为了规范学生管理，维护学校正常的教育教学秩序和生活秩序，制定本规定。\n第二条 本规定适用于在校学生的管理。\n", 3, "第一章 总则");
        List<ChunkModels.ChunkSource> kept = TocPageFilter.filterTocPages(List.of(toc, body));
        assertTrue(kept.size() == 1 && kept.get(0).equals(body), "目录块应被剔除，正文块保留");
    }
}
