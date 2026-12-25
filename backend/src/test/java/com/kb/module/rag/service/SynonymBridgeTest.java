package com.kb.module.rag.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SynonymBridgeTest {

    @Test
    @DisplayName("宠物类：具体物种桥接到上位词，生成一路新查询")
    void bridgesPets() {
        SynonymBridge.Expansion cat = SynonymBridge.expand("宿舍可以养猫吗");
        assertNotNull(cat);
        assertEquals("宿舍可以养宠物吗", cat.query());
        assertEquals(java.util.List.of("宠物"), cat.terms());

        SynonymBridge.Expansion dog = SynonymBridge.expand("可以带狗进食堂吗");
        assertNotNull(dog);
        assertEquals("可以带宠物进食堂吗", dog.query());

        SynonymBridge.Expansion rabbit = SynonymBridge.expand("寝室能养兔子吗");
        assertNotNull(rabbit);
        assertEquals("寝室能养宠物吗", rabbit.query());
    }

    @Test
    @DisplayName("交通/外卖类：换成制度用语")
    void bridgesTrafficAndDelivery() {
        assertEquals("学校里可以驾驶机动车吗", SynonymBridge.expand("学校里可以开车吗").query());
        assertEquals("学校能点外卖配送吗", SynonymBridge.expand("学校能点外卖吗").query());
    }

    @Test
    @DisplayName("无命中或已是上位词：返回 null，不增加检索路数")
    void noExpansionWhenNothingToBridge() {
        assertNull(SynonymBridge.expand("违约金上限是多少"));
        assertNull(SynonymBridge.expand("宿舍可以养宠物吗"));
        assertNull(SynonymBridge.expand("外卖配送规定"));
        assertNull(SynonymBridge.expand(""));
        assertNull(SynonymBridge.expand(null));
    }

    @Test
    @DisplayName("不误伤复合词：熊猫、热狗")
    void skipsCompounds() {
        assertNull(SynonymBridge.expand("熊猫是保护动物吗"));
        assertNull(SynonymBridge.expand("食堂的热狗多少钱"));
    }

    @Test
    @DisplayName("重排查询保留原词并追加上位词")
    void rerankQueryKeepsOriginal() {
        SynonymBridge.Expansion cat = SynonymBridge.expand("宿舍可以养猫吗");
        String rerank = SynonymBridge.rerankQuery("宿舍可以养猫吗", cat);
        assertTrue(rerank.startsWith("宿舍可以养猫吗"));
        assertTrue(rerank.contains("宠物"));
        assertEquals("违约金多少", SynonymBridge.rerankQuery("违约金多少", null));
    }

    @Test
    @DisplayName("接线：同义词路插在第 2 位，重排查询同步扩展")
    void planInsertsSynonymQuery() {
        SynonymBridge.Plan plan = SynonymBridge.plan(
                java.util.List.of("宿舍可以养猫吗", "学生宿舍饲养规定"), "宿舍可以养猫吗");
        assertEquals(3, plan.queries().size());
        assertEquals("宿舍可以养猫吗", plan.queries().get(0));
        assertEquals("宿舍可以养宠物吗", plan.queries().get(1));
        assertEquals("学生宿舍饲养规定", plan.queries().get(2));
        assertTrue(plan.rerankQuery().contains("宠物"));
        assertNotNull(plan.expansion());
    }

    @Test
    @DisplayName("接线：改写把具体词抹掉时，回退用户原话做桥接")
    void planFallsBackToRawQuestion() {
        SynonymBridge.Plan plan = SynonymBridge.plan(
                java.util.List.of("学生宿舍饲养规定", "宿舍能不能养动物"), "宿舍可以养猫吗");
        assertEquals(3, plan.queries().size());
        assertEquals("宿舍可以养宠物吗", plan.queries().get(1));
        assertTrue(plan.rerankQuery().startsWith("学生宿舍饲养规定"));
    }

    @Test
    @DisplayName("接线：无命中时原样返回，不增加任何检索开销")
    void planNoopWithoutHit() {
        java.util.List<String> original = java.util.List.of("违约金上限是多少");
        SynonymBridge.Plan plan = SynonymBridge.plan(original, "违约金上限是多少");
        assertEquals(original, plan.queries());
        assertEquals("违约金上限是多少", plan.rerankQuery());
        assertNull(plan.expansion());
    }
}
