package com.kb.module.chat.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IntentRouterTest {

    private static IntentRouter router(String reply, List<String> prompts, int[] calls, boolean always) {
        return new IntentRouter((system, user, timeout, maxTokens) -> {
            calls[0]++;
            prompts.add(user);
            return reply;
        }, null, always);
    }

    @Test
    @DisplayName("JSON 解析：正常、代码块围栏、rag、垃圾、未知意图")
    void parseVerdict() {
        IntentRouter.Verdict doc = IntentRouter.parseVerdict("{\"intent\":\"doc_search\",\"keyword\":\"民法典\"}");
        assertTrue(doc.docSearch());
        assertEquals("民法典", doc.keyword());
        assertEquals("llm", doc.source());

        IntentRouter.Verdict fenced = IntentRouter.parseVerdict(
                "```json\n{\"intent\":\"doc_search\",\"keyword\":\"采购合同\"}\n```");
        assertTrue(fenced.docSearch());
        assertEquals("采购合同", fenced.keyword());

        assertFalse(IntentRouter.parseVerdict("{\"intent\":\"rag_search\"}").docSearch());
        assertNull(IntentRouter.parseVerdict("我觉得是查文档"));
        assertNull(IntentRouter.parseVerdict(""));
        assertNull(IntentRouter.parseVerdict(null));
        assertNull(IntentRouter.parseVerdict("{\"intent\":\"other\"}"));

        assertEquals("C语言",
                IntentRouter.parseVerdict("{\"intent\":\"doc_search\",\"keyword\":\"《C 语言》\"}").keyword());
    }

    @Test
    @DisplayName("硬门禁：没有文档类名词一律 RAG，短句也不例外")
    void docIntentRequiresDocNoun() {
        List<String> prompts = new ArrayList<>();
        int[] calls = {0};
        IntentRouter r = router("{\"intent\":\"doc_search\",\"keyword\":\"x\"}", prompts, calls, false);

        // 事故问句：曾被"短句无谓词"误判成找文件
        for (String q : List.of("我可以在学习开车吗", "可以在学习里面养狗吗",
                "需要学习python吗", "学习法律有什么用", "那c呢？", "有C的吗？")) {
            IntentRouter.Verdict v = r.route(q, null, null);
            assertFalse(v.docSearch(), q);
            assertEquals("", v.keyword(), q);
        }

        for (String q : List.of("列出所有文档", "当前知识库有哪些文件？", "有没有关于民法典的文档")) {
            IntentRouter.Verdict v = r.route(q, null, null);
            assertTrue(v.docSearch(), q);
            assertEquals("regex", v.source(), q);
        }
        assertEquals(0, calls[0]);
        assertEquals("民法典", r.route("有没有关于民法典的文档", null, null).keyword());
        assertEquals("", r.route("列出所有文档", null, null).keyword());
    }

    @Test
    @DisplayName("形态门控：长句、谓词疑问、生活常识问法 → RAG，不调模型")
    void contentQuestionsGoToRag() {
        List<String> prompts = new ArrayList<>();
        int[] calls = {0};
        IntentRouter r = router("{\"intent\":\"doc_search\",\"keyword\":\"x\"}", prompts, calls, false);

        for (String q : List.of("放弃继承权必须书面表示吗", "违约金上限是多少", "这个规定怎么执行",
                "我可以在学习开车吗", "可以在学习里面养狗吗", "宿舍可以养宠物吗")) {
            IntentRouter.Verdict v = r.route(q, null, null);
            assertFalse(v.docSearch(), q);
            assertEquals("shape", v.source(), q);
        }
        assertEquals(0, calls[0]);
    }

    @Test
    @DisplayName("会话模式：目录态下只有仍带文档名词的短句才继承")
    void inheritFromCatalogMode() {
        List<String> prompts = new ArrayList<>();
        int[] calls = {0};
        IntentRouter r = router("{\"intent\":\"rag_search\"}", prompts, calls, false);

        IntentRouter.Verdict v = r.route("那刚才那个文档呢", null, "doc_search");
        assertTrue(v.docSearch());
        assertEquals("inherit", v.source());

        // 目录态下问内容，必须落回 RAG，不能被上一轮状态带跑
        for (String q : List.of("那违约金怎么算", "可以在宿舍养狗吗", "那C呢")) {
            assertFalse(r.route(q, null, "doc_search").docSearch(), q);
        }
        assertEquals(0, calls[0]);
    }

    @Test
    @DisplayName("router-always：模型判定同样要过门禁，没文档名词/口语关键词都降级")
    void alwaysModeUsesModel() {
        List<String> prompts = new ArrayList<>();
        int[] calls = {0};
        IntentRouter r = router("{\"intent\":\"doc_search\",\"keyword\":\"采购合同\"}", prompts, calls, true);
        IntentRouter.Verdict v = r.route("帮我看看采购合同相关的文档都放哪了", "上一个问题", null);
        assertTrue(v.docSearch());
        assertEquals("llm", v.source());
        assertEquals(1, calls[0]);
        assertTrue(prompts.get(0).contains("上一轮问题：上一个问题"));

        int[] calls2 = {0};
        IntentRouter down = router(null, new ArrayList<>(), calls2, true);
        IntentRouter.Verdict fallback = down.route("帮我看看采购合同相关的文档都放哪了", null, null);
        assertFalse(fallback.docSearch());
        assertEquals("fallback", fallback.source());
    }

    @Test
    @DisplayName("router-always：模型硬判目录但不满足门禁 → 降级 RAG")
    void modelVerdictIsGuarded() {
        IntentRouter noNoun = router("{\"intent\":\"doc_search\",\"keyword\":\"采购合同\"}",
                new ArrayList<>(), new int[]{0}, true);
        IntentRouter.Verdict v1 = noNoun.route("帮我看看采购合同这块都放哪了", null, null);
        assertFalse(v1.docSearch());
        assertEquals("guard", v1.source());

        IntentRouter spoken = router("{\"intent\":\"doc_search\",\"keyword\":\"我可以在学习开车\"}",
                new ArrayList<>(), new int[]{0}, true);
        IntentRouter.Verdict v2 = spoken.route("有没有我可以在学习开车这样的文档", null, null);
        assertFalse(v2.docSearch());
        assertEquals("guard", v2.source());
    }
}
