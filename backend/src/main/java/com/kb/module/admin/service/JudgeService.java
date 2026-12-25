package com.kb.module.admin.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kb.common.api.ErrorCode;
import com.kb.common.exception.BusinessException;
import com.kb.module.admin.dto.JudgeDtos;
import com.kb.module.rag.client.EmbeddingClient;
import com.kb.module.rag.client.LlmClient;
import com.kb.module.rag.dto.SearchHit;
import com.kb.module.rag.service.PromptBuilder;
import com.kb.module.rag.service.RetrievalService;
import jakarta.annotation.PreDestroy;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.BufferedWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Slf4j
@Service
@RequiredArgsConstructor
public class JudgeService {

    private static final List<String> GROUPS = List.of("BM25", "混合", "混合+重排");
    private static final List<String> REFUSAL_MARKERS = List.of(
            "没有足够信息", "没有相关信息", "未检索到相关", "知识库中没有");
    private static final String RUBRIC =
            "你是严格的评测判官。只依据【参考片段】判断【答案】的质量，禁止使用任何外部知识。\n"
                    + "评分标准：\n"
                    + "faithfulness（忠实度 1-5 整数）：5=答案中每条事实性断言都能在片段中找到依据；4=个别断言依据较弱；"
                    + "3=部分断言有依据部分无；2=有明显编造内容；1=答案与片段矛盾。\n"
                    + "relevancy（相关性 1-5 整数）：5=正面且完整回答了问题；3=部分回答或答非所问边缘；1=与问题无关。\n"
                    + "unsupported_claims：逐条列出答案中无法在片段中找到依据的事实性断言；若为空数组，reason 必须说明你核对过哪些断言。\n"
                    + "verdict：supported|partially_supported|unsupported|no_answer（答案明确表示不知道或无信息时用 no_answer）。\n"
                    + "reason：一句话依据。\n"
                    + "只输出如下 JSON，不要输出任何其他文字：\n"
                    + "{\"faithfulness\":整数,\"relevancy\":整数,\"unsupported_claims\":[\"...\"],\"verdict\":\"...\",\"reason\":\"...\"}";

    private final RetrievalService retrievalService;
    private final EmbeddingClient embeddingClient;
    private final LlmClient llmClient;
    private final ObjectMapper objectMapper;

    @Value("${llm.judge.model:Qwen/Qwen2.5-72B-Instruct}")
    private String judgeModel;

    private final Map<String, JudgeTask> tasks = new ConcurrentHashMap<>();
    private final ExecutorService judgePool = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "judge-runner");
        t.setDaemon(true);
        return t;
    });

    public JudgeDtos.RunResponse run(Long kbId, Integer limit) {
        if (!llmClient.available()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "未配置 DEEPSEEK_API_KEY，无法生成答案");
        }
        int capped = limit == null ? 50 : Math.max(1, Math.min(50, limit));
        List<Qa> qas = loadQas(kbId, capped);
        if (qas.isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "eval/qa_set.json 中没有 kbId=" + kbId + " 的标注题");
        }
        if (tasks.values().stream().anyMatch(t -> "RUNNING".equals(t.getStatus()))) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "已有判官任务在运行");
        }
        String taskId = "j" + Long.toHexString(System.currentTimeMillis());
        JudgeTask task = new JudgeTask();
        task.setTaskId(taskId);
        task.setKbId(kbId);
        task.setStatus("RUNNING");
        task.setTotal(qas.size() * GROUPS.size());
        task.setStartedAt(LocalDateTime.now());
        tasks.put(taskId, task);
        judgePool.submit(() -> execute(task, kbId, qas));
        JudgeDtos.RunResponse resp = new JudgeDtos.RunResponse();
        resp.setTaskId(taskId);
        resp.setTotal(task.getTotal());
        return resp;
    }

    public JudgeDtos.TaskStatus status(String taskId) {
        JudgeTask task = tasks.get(taskId);
        if (task == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "task not found");
        }
        return toStatus(task);
    }

    public List<JudgeDtos.Row> sample(String taskId, long seed, int n) {
        JudgeTask task = tasks.get(taskId);
        if (task == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "task not found");
        }
        List<JudgeDtos.Row> all = new ArrayList<>(task.getRows());
        List<Integer> idx = new ArrayList<>();
        for (int i = 0; i < all.size(); i++) {
            idx.add(i);
        }
        java.util.Collections.shuffle(idx, new Random(seed));
        List<JudgeDtos.Row> picked = new ArrayList<>();
        for (int i = 0; i < Math.min(n, idx.size()); i++) {
            picked.add(all.get(idx.get(i)));
        }
        return picked;
    }

    private void execute(JudgeTask task, Long kbId, List<Qa> qas) {
        Path csv = resolveCsvPath("judge-" + task.getTaskId() + ".csv");
        try (BufferedWriter w = Files.newBufferedWriter(csv, StandardCharsets.UTF_8)) {
            w.write("idx,group,question,keyword,hit,refusal,correct_refusal,verdict,faithfulness,relevancy,unsupported_claims,reason,error,judge_error,retrieval_ms,gen_ms,answer,fragments");
            w.newLine();
            for (int qi = 0; qi < qas.size(); qi++) {
                Qa qa = qas.get(qi);
                float[] qv = null;
                try {
                    qv = embeddingClient.embedQuery(qa.question());
                } catch (Exception e) {
                    log.warn("judge embed failed: {}", e.getMessage());
                }
                for (String group : GROUPS) {
                    JudgeDtos.Row row = runOne(task, kbId, group, qi, qa, qv);
                    synchronized (task) {
                        task.getRows().add(row);
                        task.setDone(task.getRows().size());
                    }
                    w.write(csvLine(row));
                    w.newLine();
                    w.flush();
                }
            }
            task.setStatus("DONE");
            task.setFinishedAt(LocalDateTime.now());
            log.info("judge task {} finished, csv={}", task.getTaskId(), csv);
        } catch (Exception e) {
            log.error("judge task {} failed", task.getTaskId(), e);
            task.setStatus("FAILED");
            task.setError(e.getMessage());
            task.setFinishedAt(LocalDateTime.now());
        }
    }

    private JudgeDtos.Row runOne(JudgeTask task, Long kbId, String group, int idx, Qa qa, float[] qv) {
        JudgeDtos.Row r = new JudgeDtos.Row();
        r.setIdx(idx);
        r.setGroup(group);
        r.setQuestion(qa.question());
        r.setKeyword(qa.keyword());
        long t = System.currentTimeMillis();
        List<SearchHit> hits;
        try {
            hits = switch (group) {
                case "BM25" -> retrievalService.search(kbId, qa.question(), 20, 60, 5, false, false, null);
                case "混合" -> retrievalService.search(kbId, qa.question(), 20, 60, 5, true, false, qv);
                default -> retrievalService.search(kbId, qa.question(), 20, 60, 5, true, true, qv);
            };
        } catch (Exception e) {
            r.setRetrievalMs(System.currentTimeMillis() - t);
            r.setError("retrieve failed: " + e.getMessage());
            return r;
        }
        r.setRetrievalMs(System.currentTimeMillis() - t);
        r.setFragments(com.kb.module.rag.service.PromptBuilder.fragments(hits));
        boolean hit = hits.stream().anyMatch(h -> h.getContent() != null && h.getContent().contains(qa.keyword()));
        r.setHit(hit);

        String answer;
        long tg = System.currentTimeMillis();
        try {
            List<Map<String, String>> messages = List.of(
                    Map.of("role", "system", "content", PromptBuilder.systemPrompt(hits)),
                    Map.of("role", "user", "content", qa.question()));
            answer = llmClient.complete(null, messages);
        } catch (Exception e) {
            answer = null;
        }
        r.setGenMs(System.currentTimeMillis() - tg);
        if (answer == null || answer.isBlank()) {
            r.setError("generation failed");
            return r;
        }
        r.setAnswer(answer);
        r.setRefusal(isRefusal(answer));
        r.setCorrectRefusal(r.isRefusal() && !hit);
        if (r.isRefusal()) {
            r.setVerdict("no_answer");
            return r;
        }

        String judgeUser = "【问题】\n" + qa.question()
                + "\n\n【参考片段】\n" + PromptBuilder.fragments(hits)
                + "\n【答案】\n" + answer
                + "\n\n请按系统规则输出 JSON。";
        List<Map<String, Object>> judgeMessages = List.of(
                Map.of("role", "system", "content", RUBRIC),
                Map.of("role", "user", "content", judgeUser));
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                LlmClient.JudgeCompletion jc = llmClient.judgeComplete(judgeModel, judgeMessages);
                synchronized (task) {
                    task.setJudgePromptTokens(task.getJudgePromptTokens() + jc.promptTokens());
                    task.setJudgeCompletionTokens(task.getJudgeCompletionTokens() + jc.completionTokens());
                }
                JsonNode node = parseJson(jc.content());
                int f = node.path("faithfulness").asInt(-1);
                int rel = node.path("relevancy").asInt(-1);
                if (f < 1 || f > 5 || rel < 1 || rel > 5) {
                    throw new IllegalStateException("score out of range");
                }
                r.setFaithfulness(f);
                r.setRelevancy(rel);
                r.setVerdict(node.path("verdict").asText(""));
                r.setUnsupportedClaims(joinList(node.path("unsupported_claims")));
                r.setReason(node.path("reason").asText(""));
                return r;
            } catch (Exception e) {
                r.setJudgeError("judge attempt " + (attempt + 1) + " failed: " + e.getMessage());
            }
        }
        synchronized (task) {
            task.setJudgeErrors(task.getJudgeErrors() + 1);
        }
        return r;
    }

    private JsonNode parseJson(String raw) throws Exception {
        String s = raw.trim();
        if (s.startsWith("```")) {
            s = s.replaceAll("^```(json)?", "").replaceAll("```$", "").trim();
        }
        int from = s.indexOf('{');
        int to = s.lastIndexOf('}');
        if (from >= 0 && to > from) {
            s = s.substring(from, to + 1);
        }
        return objectMapper.readTree(s);
    }

    private String joinList(JsonNode arr) {
        if (!arr.isArray() || arr.isEmpty()) {
            return "";
        }
        List<String> items = new ArrayList<>();
        arr.forEach(n -> items.add(n.asText()));
        return String.join("；", items);
    }

    private boolean isRefusal(String answer) {
        return REFUSAL_MARKERS.stream().anyMatch(answer::contains);
    }

    private JudgeDtos.TaskStatus toStatus(JudgeTask task) {
        JudgeDtos.TaskStatus st = new JudgeDtos.TaskStatus();
        st.setTaskId(task.getTaskId());
        st.setKbId(task.getKbId());
        st.setStatus(task.getStatus());
        st.setTotal(task.getTotal());
        st.setDone(task.getRows().size());
        st.setJudgeErrors(task.getJudgeErrors());
        st.setStartedAt(task.getStartedAt());
        st.setFinishedAt(task.getFinishedAt());
        if (task.getStartedAt() != null) {
            java.time.Duration d = java.time.Duration.between(task.getStartedAt(),
                    task.getFinishedAt() == null ? LocalDateTime.now() : task.getFinishedAt());
            st.setElapsedMs(d.toMillis());
        }
        st.setJudgePromptTokens(task.getJudgePromptTokens());
        st.setJudgeCompletionTokens(task.getJudgeCompletionTokens());
        st.setError(task.getError());
        st.setSummary(summarize(task.getRows()));
        return st;
    }

    private List<JudgeDtos.GroupSummary> summarize(List<JudgeDtos.Row> rows) {
        List<JudgeDtos.GroupSummary> list = new ArrayList<>();
        for (String group : GROUPS) {
            List<JudgeDtos.Row> grp = rows.stream().filter(r -> group.equals(r.getGroup())).toList();
            JudgeDtos.GroupSummary s = new JudgeDtos.GroupSummary();
            s.setGroup(group);
            s.setSamples(grp.size());
            s.setHits((int) grp.stream().filter(JudgeDtos.Row::isHit).count());
            s.setHitRate(grp.isEmpty() ? 0.0 : Math.round(s.getHits() * 1000.0 / grp.size()) / 10.0);
            s.setRefusals((int) grp.stream().filter(JudgeDtos.Row::isRefusal).count());
            s.setCorrectRefusals((int) grp.stream().filter(JudgeDtos.Row::isCorrectRefusal).count());
            List<JudgeDtos.Row> judged = grp.stream().filter(r -> r.getFaithfulness() != null).toList();
            s.setJudged(judged.size());
            if (!judged.isEmpty()) {
                s.setAvgFaithfulness(round1(judged.stream().mapToInt(JudgeDtos.Row::getFaithfulness).average().orElse(0)));
                s.setAvgRelevancy(round1(judged.stream().mapToInt(JudgeDtos.Row::getRelevancy).average().orElse(0)));
            }
            s.setAvgRetrievalMs(grp.isEmpty() ? 0 : Math.round(grp.stream().mapToLong(JudgeDtos.Row::getRetrievalMs).average().orElse(0)));
            s.setAvgGenMs(grp.isEmpty() ? 0 : Math.round(grp.stream().mapToLong(JudgeDtos.Row::getGenMs).average().orElse(0)));
            s.setJudgeErrors((int) grp.stream().filter(r -> r.getJudgeError() != null).count());
            list.add(s);
        }
        return list;
    }

    private double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    private List<Qa> loadQas(Long kbId, int cap) {
        for (String base : List.of("../eval", "eval")) {
            try {
                Path p = Path.of(base, "qa_set.json");
                if (!Files.exists(p)) {
                    continue;
                }
                JsonNode arr = objectMapper.readTree(p.toFile());
                List<Qa> qas = new ArrayList<>();
                for (JsonNode node : arr) {
                    if (!node.path("kbId").canConvertToLong() || node.path("kbId").asLong() != kbId) {
                        continue;
                    }
                    String q = node.path("question").asText("");
                    String k = node.path("keyword").asText("");
                    if (!q.isBlank() && !k.isBlank()) {
                        qas.add(new Qa(q.trim(), k.trim()));
                    }
                    if (qas.size() >= cap) {
                        break;
                    }
                }
                return qas;
            } catch (Exception e) {
                log.warn("judge load qa_set.json failed: {}", e.getMessage());
            }
        }
        return List.of();
    }

    private Path resolveCsvPath(String fileName) {
        for (String base : List.of("../eval", "eval")) {
            Path dir = Path.of(base);
            if (Files.isDirectory(dir)) {
                return dir.resolve(fileName);
            }
        }
        Path dir = Path.of("eval");
        try {
            Files.createDirectories(dir);
        } catch (Exception ignored) {
        }
        return dir.resolve(fileName);
    }

    private String csvLine(JudgeDtos.Row r) {
        return String.join(",",
                csv(String.valueOf(r.getIdx())),
                csv(r.getGroup()),
                csv(r.getQuestion()),
                csv(r.getKeyword()),
                csv(String.valueOf(r.isHit() ? 1 : 0)),
                csv(String.valueOf(r.isRefusal() ? 1 : 0)),
                csv(String.valueOf(r.isCorrectRefusal() ? 1 : 0)),
                csv(r.getVerdict()),
                csv(r.getFaithfulness() == null ? "" : String.valueOf(r.getFaithfulness())),
                csv(r.getRelevancy() == null ? "" : String.valueOf(r.getRelevancy())),
                csv(r.getUnsupportedClaims()),
                csv(r.getReason()),
                csv(r.getError()),
                csv(r.getJudgeError()),
                csv(String.valueOf(r.getRetrievalMs())),
                csv(String.valueOf(r.getGenMs())),
                csv(r.getAnswer()),
                csv(r.getFragments()));
    }

    private String csv(String v) {
        if (v == null) {
            return "";
        }
        if (v.contains(",") || v.contains("\"") || v.contains("\n")) {
            return '"' + v.replace("\"", "\"\"") + '"';
        }
        return v;
    }

    public List<JudgeDtos.Row> adversarial(Long kbId, int n, long seed) {
        if (!llmClient.available()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "未配置 DEEPSEEK_API_KEY");
        }
        List<Qa> qas = loadQas(kbId, 50);
        if (qas.size() < 2) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "题量不足（至少 2 题）");
        }
        List<Integer> idx = new ArrayList<>();
        for (int i = 0; i < qas.size(); i++) {
            idx.add(i);
        }
        java.util.Collections.shuffle(idx, new Random(seed));
        List<Integer> picked = new ArrayList<>(idx.subList(0, Math.min(Math.max(n, 1), idx.size())));

        List<JudgeDtos.Row> out = new ArrayList<>();
        int scoredLow = 0;
        for (int k = 0; k < picked.size(); k++) {
            int i = picked.get(k);
            int donor = picked.get((k + 1) % picked.size());
            Qa qa = qas.get(i);
            Qa donorQa = qas.get(donor);
            JudgeDtos.Row r = new JudgeDtos.Row();
            r.setIdx(i);
            r.setGroup("对抗样本");
            r.setQuestion(qa.question());
            r.setKeyword(qa.keyword());
            try {
                List<SearchHit> donorHits = retrievalService.search(kbId, donorQa.question(), 20, 60, 5, true, true, null);
                String answer = llmClient.complete(null, List.of(
                        Map.of("role", "system", "content", PromptBuilder.systemPrompt(donorHits)),
                        Map.of("role", "user", "content", donorQa.question())));
                r.setAnswer(answer);
                if (answer == null || answer.isBlank()) {
                    r.setError("generation failed");
                    out.add(r);
                    continue;
                }
                List<SearchHit> ownHits = retrievalService.search(kbId, qa.question(), 20, 60, 5, true, true, null);
                String judgeUser = "【问题】\n" + qa.question()
                        + "\n\n【参考片段】\n" + PromptBuilder.fragments(ownHits)
                        + "\n【答案】\n" + answer
                        + "\n\n请按系统规则输出 JSON。";
                LlmClient.JudgeCompletion jc = llmClient.judgeComplete(judgeModel, List.of(
                        Map.of("role", "system", "content", RUBRIC),
                        Map.of("role", "user", "content", judgeUser)));
                JsonNode node = parseJson(jc.content());
                int f = node.path("faithfulness").asInt(-1);
                r.setFaithfulness(f);
                r.setRelevancy(node.path("relevancy").asInt(-1));
                r.setVerdict(node.path("verdict").asText(""));
                r.setUnsupportedClaims(joinList(node.path("unsupported_claims")));
                r.setReason(node.path("reason").asText(""));
                if (f >= 1 && f <= 2) {
                    scoredLow++;
                }
            } catch (Exception e) {
                r.setJudgeError(e.getMessage());
            }
            out.add(r);
        }
        try (BufferedWriter w = Files.newBufferedWriter(
                resolveCsvPath("judge-adversarial-" + seed + ".csv"), StandardCharsets.UTF_8)) {
            w.write("question,keyword,verdict,faithfulness,relevancy,unsupported_claims,reason,judge_error,answer");
            w.newLine();
            for (JudgeDtos.Row r : out) {
                w.write(String.join(",",
                        csv(r.getQuestion()), csv(r.getKeyword()), csv(r.getVerdict()),
                        csv(r.getFaithfulness() == null ? "" : String.valueOf(r.getFaithfulness())),
                        csv(r.getRelevancy() == null ? "" : String.valueOf(r.getRelevancy())),
                        csv(r.getUnsupportedClaims()), csv(r.getReason()), csv(r.getJudgeError()), csv(r.getAnswer())));
                w.newLine();
            }
        } catch (Exception e) {
            log.warn("adversarial csv write failed: {}", e.getMessage());
        }
        log.info("adversarial judge: kbId={}, n={}, scoredLow={}", kbId, out.size(), scoredLow);
        return out;
    }

    @PreDestroy
    public void shutdown() {
        judgePool.shutdownNow();
    }

    @Data
    public static class JudgeTask {
        private String taskId;
        private Long kbId;
        private String status;
        private int total;
        private int done;
        private int judgeErrors;
        private LocalDateTime startedAt;
        private LocalDateTime finishedAt;
        private String error;
        private long judgePromptTokens;
        private long judgeCompletionTokens;
        private final List<JudgeDtos.Row> rows = new ArrayList<>();
    }

    private record Qa(String question, String keyword) {}
}
