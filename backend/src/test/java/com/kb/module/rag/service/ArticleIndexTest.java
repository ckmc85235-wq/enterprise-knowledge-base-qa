package com.kb.module.rag.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ArticleIndexTest {

    @Test
    @DisplayName("解析条号与块内区间")
    void parsesArticleRanges() {
        String text = "第一章 总则\n第一条 为规范学生管理行为。\n第二条 给予处分应当适当。\n第十条 其他。";
        List<ArticleIndex.Range> ranges = ArticleIndex.parse(text);
        assertEquals(3, ranges.size());
        assertEquals("第一条", ranges.get(0).no());
        assertEquals(text.indexOf("第一条"), ranges.get(0).start());
        assertEquals(text.indexOf("第二条"), ranges.get(0).end());
        assertEquals("第十条", ranges.get(2).no());
        assertEquals(text.length(), ranges.get(2).end());
    }

    @Test
    @DisplayName("无条号返回空")
    void returnsEmptyWithoutArticles() {
        assertTrue(ArticleIndex.parse("2026年5月10日 通知内容").isEmpty());
        assertTrue(ArticleIndex.parse(null).isEmpty());
    }

    private static final String CRIMINAL_CHUNK =
            "第四章 侵犯公民人身权利、民主权利罪\n"
                    + "第二百三十二条【故意杀人罪】故意杀人的，处死刑、无期徒刑或者十年以上有期徒刑；情节较轻的，处三年以上十年以下有期徒刑。\n"
                    + "第二百三十三条【过失致人死亡罪】过失致人死亡的，处三年以上七年以下有期徒刑；情节较轻的，处三年以下有期徒刑。本法另有规定的，依照规定。\n"
                    + "第二百三十四条【故意伤害罪】故意伤害他人身体的，处三年以下有期徒刑、拘役或者管制。\n"
                    + "犯前款罪，致人重伤的，处三年以上十年以下有期徒刑；致人死亡或者以特别残忍手段致人重伤造成严重残疾的，处十年以上有期徒刑、无期徒刑或者死刑。";

    @Test
    @DisplayName("选条：引用句写明条号 → 直接命中")
    void selectsByArticleNumber() {
        List<ArticleIndex.Range> ranges = ArticleIndex.parse(CRIMINAL_CHUNK);
        ArticleIndex.Range hit = ArticleIndex.selectPrimary(
                CRIMINAL_CHUNK, ranges, "根据《刑法》第二百三十四条，致人重伤的，处三年以上十年以下有期徒刑[1]。");
        assertEquals("第二百三十四条", hit.no());
    }

    @Test
    @DisplayName("选条：骨折案现场——答案说故意伤害罪，不得锚定块内首条故意杀人罪")
    void selectsInjuryNotHomicide() {
        List<ArticleIndex.Range> ranges = ArticleIndex.parse(CRIMINAL_CHUNK);
        String citing = "他把你打骨折了，构成故意伤害罪，属于《刑法》第四章侵犯公民人身权利、民主权利罪规定的犯罪行为[1]。\n"
                + "骨折通常被司法鉴定为轻伤以上，符合致人重伤情形的起点标准；\n"
                + "根据《刑法》规定，致人重伤的，处三年以上十年以下有期徒刑[1]。";
        ArticleIndex.Range hit = ArticleIndex.selectPrimary(CRIMINAL_CHUNK, ranges, citing);
        assertEquals("第二百三十四条", hit.no());
    }

    @Test
    @DisplayName("选条：证据不足（无条号、无实体、无原文包含）→ 保持默认锚点")
    void returnsNullWithoutEvidence() {
        List<ArticleIndex.Range> ranges = ArticleIndex.parse(CRIMINAL_CHUNK);
        assertTrue(ArticleIndex.selectPrimary(CRIMINAL_CHUNK, ranges, "这个领域的内容比较复杂，建议进一步查阅。") == null);
        assertTrue(ArticleIndex.selectPrimary(CRIMINAL_CHUNK, ranges.subList(0, 1), "第二百三十二条。") == null);
    }
}
