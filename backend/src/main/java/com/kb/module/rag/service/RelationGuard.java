package com.kb.module.rag.service;

import com.kb.module.rag.dto.SearchHit;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 关系断言标注：资料里两个对象各自出现、但没有一句话把它们连起来时，模型建立的关系属于推断。
 *
 * <p>不删句，只在句末标注「（据资料推断）」——删掉会让用户丢失信息，
 * 放行又会让推断冒充原文。分级标注是唯一同时保住两者的做法。
 *
 * <p>判据是<b>三元共现</b>：存在一个片段同时包含 A、B 和关系词，才算有直接依据。
 * 只共现 A、B 不够——同一段里出现两件独立的事很常见。
 *
 * <p>不依赖任何领域词表：换库后 A、B 自动从答案里抽，关系词是通用动词。
 */
@Slf4j
public final class RelationGuard {

    /** 只处理资格/权益类关系词，避免把"影响效率"这类普通表达也拦掉 */
    private static final String RELATION_WORDS = "影响|决定|取消|丧失|剥夺|不具备|不予保留|不再享有";
    private static final Pattern RELATION = Pattern.compile(
            "([\\u4e00-\\u9fa5]{2,8}?)(?:会|将|可能|必然|直接|均|都)?(?:影响|决定|取消|丧失|剥夺)([\\u4e00-\\u9fa5]{2,8})");
    private static final Pattern ALREADY_HEDGED = Pattern.compile(
            "(未规定|未明确|没有规定|无法确认|未提及|不构成|不存在)");
    private static final Pattern SENTENCE = Pattern.compile("[^。！？!?；;\\n]{6,}[。！？!?；;]?");
    private static final List<String> STOP = List.of("这", "那", "它", "该", "其", "此", "上述", "以上", "同时", "因此");

    private RelationGuard() {
    }

    /** 标在推断句末，前端可直接识别；文案与 Prompt 里的「据资料推断」保持一致 */
    private static final String MARK = "（据资料推断）";

    public static String filter(String answer, List<SearchHit> hits) {
        if (answer == null || answer.isBlank() || hits == null || hits.isEmpty()) {
            return answer;
        }
        if (!Pattern.compile(RELATION_WORDS).matcher(answer).find()) {
            return answer;
        }
        Matcher matcher = SENTENCE.matcher(answer);
        StringBuilder sb = new StringBuilder();
        int last = 0;
        int marked = 0;
        while (matcher.find()) {
            sb.append(answer, last, matcher.start());
            String sentence = matcher.group();
            if (unsupported(sentence, hits) && !sentence.contains(MARK)) {
                sb.append(mark(sentence));
                marked++;
            } else {
                sb.append(sentence);
            }
            last = matcher.end();
        }
        sb.append(answer.substring(last));
        if (marked == 0) {
            return answer;
        }
        log.info("relation guard marked {} sentence(s) as inference", marked);
        return sb.toString();
    }

    /** 在句末标点前插入推断标记；没有句末标点就追加 */
    private static String mark(String sentence) {
        String core = sentence.stripTrailing();
        char end = core.isEmpty() ? '\0' : core.charAt(core.length() - 1);
        if ("。！？!?；;".indexOf(end) >= 0) {
            return core.substring(0, core.length() - 1) + MARK + end;
        }
        return core + MARK;
    }

    /** 句中每个"A 关系词 B"都必须能在某个片段里找到三元共现，否则这句无依据 */
    private static boolean unsupported(String sentence, List<SearchHit> hits) {
        if (ALREADY_HEDGED.matcher(sentence).find()) {
            return false;
        }
        Matcher matcher = RELATION.matcher(sentence);
        boolean found = false;
        while (matcher.find()) {
            String a = clean(matcher.group(1));
            String b = clean(matcher.group(2));
            if (a.length() < 2 || b.length() < 2) {
                continue;
            }
            found = true;
            if (!coOccurs(a, b, matcher.group(), hits)) {
                return true;
            }
        }
        return false;
    }

    /** 是否存在一个片段同时含 A、B 和关系词 */
    private static boolean coOccurs(String a, String b, String whole, List<SearchHit> hits) {
        for (SearchHit hit : hits) {
            String text = hit.getContent() == null ? "" : hit.getContent();
            if (text.isBlank() && hit.getContext() != null) {
                text = hit.getContext();
            }
            String flat = text.replaceAll("[\\s\\u00A0\\u3000]+", "");
            if (flat.contains(a) && flat.contains(b)
                    && Pattern.compile(RELATION_WORDS).matcher(flat).find()) {
                return true;
            }
        }
        return false;
    }

    private static String clean(String text) {
        String out = text == null ? "" : text.trim();
        for (String stop : STOP) {
            if (out.startsWith(stop)) {
                out = out.substring(stop.length());
            }
        }
        return out;
    }
}
