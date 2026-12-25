package com.kb.common.util;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;

/**
 * 进程内轻量指标：只保留最近 N 个样本，够回答"P95 多少、拒答率多少"，
 * 不引入 Prometheus 依赖。重启清零，属于运行态观测而非业务数据。
 */
public final class Metrics {

    private static final int WINDOW = 200;
    private static final AtomicLongArray RETRIEVAL_MS = new AtomicLongArray(WINDOW);
    private static final AtomicLongArray FIRST_TOKEN_MS = new AtomicLongArray(WINDOW);
    private static final AtomicLongArray PLAN_MS = new AtomicLongArray(WINDOW);
    private static final AtomicLongArray HYDE_MS = new AtomicLongArray(WINDOW);
    private static final AtomicLongArray QUOTE_MS = new AtomicLongArray(WINDOW);
    private static final AtomicLong PLAN_N = new AtomicLong();
    private static final AtomicLong HYDE_N = new AtomicLong();
    private static final AtomicLong QUOTE_N = new AtomicLong();
    private static final AtomicLong RETRIEVAL_N = new AtomicLong();
    private static final AtomicLong FIRST_N = new AtomicLong();
    private static final AtomicLong ANSWERS = new AtomicLong();
    private static final AtomicLong REFUSALS = new AtomicLong();
    private static final AtomicLong LLM_ERRORS = new AtomicLong();
    private static final AtomicLong QUOTE_EMPTY = new AtomicLong();

    private Metrics() {
    }

    private static void put(AtomicLongArray arr, AtomicLong n, long value) {
        if (value <= 0) {
            return;
        }
        long i = n.getAndIncrement();
        arr.set((int) (i % WINDOW), value);
    }

    private static long p95(AtomicLongArray arr, AtomicLong n) {
        int size = (int) Math.min(n.get(), WINDOW);
        if (size == 0) {
            return 0;
        }
        long[] values = new long[size];
        for (int i = 0; i < size; i++) {
            values[i] = arr.get(i);
        }
        java.util.Arrays.sort(values);
        return values[Math.min(size - 1, (int) Math.ceil(size * 0.95) - 1)];
    }

    public static void retrieval(long ms) {
        put(RETRIEVAL_MS, RETRIEVAL_N, ms);
    }

    public static void firstToken(long ms) {
        put(FIRST_TOKEN_MS, FIRST_N, ms);
    }

    public static void plan(long ms) {
        put(PLAN_MS, PLAN_N, ms);
    }

    public static void hyde(long ms) {
        put(HYDE_MS, HYDE_N, ms);
    }

    public static void quote(long ms) {
        put(QUOTE_MS, QUOTE_N, ms);
    }

    public static void answer(boolean refusal) {
        ANSWERS.incrementAndGet();
        if (refusal) {
            REFUSALS.incrementAndGet();
        }
    }

    public static void llmError() {
        LLM_ERRORS.incrementAndGet();
    }

    public static void quoteEmpty() {
        QUOTE_EMPTY.incrementAndGet();
    }

    public static Map<String, Object> snapshot() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("answers", ANSWERS.get());
        out.put("refusals", REFUSALS.get());
        out.put("refusalRate", ANSWERS.get() == 0 ? 0
                : Math.round(REFUSALS.get() * 1000.0 / ANSWERS.get()) / 1000.0);
        out.put("retrievalP95Ms", p95(RETRIEVAL_MS, RETRIEVAL_N));
        out.put("firstTokenP95Ms", p95(FIRST_TOKEN_MS, FIRST_N));
        out.put("planP95Ms", p95(PLAN_MS, PLAN_N));
        out.put("hydeP95Ms", p95(HYDE_MS, HYDE_N));
        out.put("quoteP95Ms", p95(QUOTE_MS, QUOTE_N));
        out.put("llmErrors", LLM_ERRORS.get());
        out.put("quoteEmpty", QUOTE_EMPTY.get());
        return out;
    }
}
