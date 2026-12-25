package com.kb.module.rag.service;

import com.kb.module.rag.dto.SearchHit;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
public final class CitationVerifier {

    private static final Pattern MARKER = Pattern.compile("\\[(\\d{1,3})]");
    private static final Pattern SENTENCE = Pattern.compile("(?<=[。！？!?；;\n])");
    private static final Pattern EVIDENCE = Pattern.compile(
            "\\d+(?:\\.\\d+)?(?:个工作日|工作日|小时|分钟|个月|月|日|天|年|周|%|％)");
    private static final Pattern QUOTE = Pattern.compile("[“\"「]([^”\"」]{6,60})[”\"」]");
    private static final Pattern ARTICLE = Pattern.compile("第[一二三四五六七八九十百零\\d]{1,6}条");
    private static final Pattern YEAR = Pattern.compile("\\d{4}年");
    private static final int MAX_TOKENS = 5;

    private CitationVerifier() {
    }

    public static String verify(String answer, List<SearchHit> hits) {
        if (answer == null || answer.isBlank() || hits == null || hits.isEmpty() || answer.indexOf('[') < 0) {
            return answer;
        }
        Map<Integer, String> texts = new HashMap<>();
        for (SearchHit hit : hits) {
            if (hit.getIndex() == null) {
                continue;
            }
            String source = hit.getContent() == null || hit.getContent().isBlank()
                    ? hit.getContext() : hit.getContent();
            texts.put(hit.getIndex(), normalize(source));
        }
        if (texts.isEmpty()) {
            return answer;
        }
        StringBuilder out = new StringBuilder(answer.length() + 16);
        for (String sentence : SENTENCE.split(answer, -1)) {
            if (sentence.indexOf('[') < 0 || !MARKER.matcher(sentence).find()) {
                out.append(sentence);
                continue;
            }
            List<String> tokens = tokens(sentence);
            if (tokens.isEmpty()) {
                out.append(sentence);
                continue;
            }
            Matcher matcher = MARKER.matcher(sentence);
            StringBuffer sb = new StringBuffer(sentence.length());
            while (matcher.find()) {
                int index = Integer.parseInt(matcher.group(1));
                String own = texts.get(index);
                Integer target = own == null || containsAll(own, tokens) ? null : unique(texts, tokens, index);
                if (target != null) {
                    log.info("citation repointed: [{}] -> [{}] tokens={}", index, target, tokens);
                }
                matcher.appendReplacement(sb, target == null ? matcher.group() : "[" + target + "]");
            }
            matcher.appendTail(sb);
            out.append(sb);
        }
        return out.toString();
    }

    private static List<String> tokens(String sentence) {
        LinkedHashSet<String> found = new LinkedHashSet<>();
        Matcher matcher = EVIDENCE.matcher(sentence);
        while (matcher.find() && found.size() < 3) {
            String token = matcher.group();
            if (YEAR.matcher(token).matches()) {
                continue;
            }
            found.add(token);
        }
        Matcher quotes = QUOTE.matcher(sentence);
        while (quotes.find() && found.size() < MAX_TOKENS) {
            found.add(normalize(quotes.group(1)));
        }
        Matcher articles = ARTICLE.matcher(sentence);
        while (articles.find() && found.size() < MAX_TOKENS) {
            found.add(articles.group());
        }
        return new ArrayList<>(found);
    }

    private static boolean containsAll(String text, List<String> tokens) {
        for (String token : tokens) {
            if (!text.contains(token)) {
                return false;
            }
        }
        return true;
    }

    private static Integer unique(Map<Integer, String> texts, List<String> tokens, int current) {
        Integer found = null;
        for (Map.Entry<Integer, String> entry : texts.entrySet()) {
            if (entry.getKey() == current || !containsAll(entry.getValue(), tokens)) {
                continue;
            }
            if (found != null) {
                return null;
            }
            found = entry.getKey();
        }
        return found;
    }

    private static String normalize(String text) {
        if (text == null) {
            return "";
        }
        return text.replaceAll("[\\s\\u00A0\\u3000]+", "");
    }
}
