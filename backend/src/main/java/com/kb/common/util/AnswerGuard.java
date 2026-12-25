package com.kb.common.util;

/**
 * 回答规范化守卫：
 * 检索不到相关内容时，模型可能沉默（空输出）、含糊托塞或自由发挥拒答措辞。
 * 统一收敛为固定话术——空输出 / 拒答模板命中 → 标准话术，保证用户永远得到明确答复。
 */
public final class AnswerGuard {

    public static final String NO_ANSWER = "本知识库中未涵盖该问题的具体内容，请尝试换个问法。";

    /** 仅"短文本 + 命中拒答词"才算无答案；长回答里出现拒答措辞属于部分回答，必须保留 */
    public static final int MAX_LENGTH = 30;

    public static String[] getRefusalMarks() {
        return REFUSAL_MARKS.clone();
    }

    /** 拒答模板关键词（模型自由发挥的拒答措辞也归一为标准话术） */
    private static final String[] REFUSAL_MARKS = {
            "没有足够信息", "没有相关信息", "未检索到相关", "知识库中没有",
            "无法回答", "未找到相关", "没有相关内容", "未涵盖",
            "未查阅到", "未查到", "未找到"
    };

    private AnswerGuard() {}

    /** 是否为空输出或拒答 */
    public static boolean isNoAnswer(String text) {
        if (text == null || text.isBlank()) {
            return true;
        }
        if (text.trim().length() > MAX_LENGTH) {
            return false;
        }
        for (String mark : REFUSAL_MARKS) {
            if (text.contains(mark)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 规范化：空输出或拒答 → 标准话术；正常回答原样返回。
     *
     * <p>另加一条矛盾检测：长答案里出现系统拒答话术（"知识库中未涵盖"），说明模型一边承认答不了、
     * 一边继续编造（实测出现过"入团流程 + [资料未提供具体条文] + 知识库中未涵盖该内容"）。
     * 这种自我否认比纯编造更危险——用户会以为有依据。一律收敛为拒答。
     */
    public static String standardize(String raw) {
        return isNoAnswer(raw) || isSelfContradicting(raw) ? NO_ANSWER : raw;
    }

    /**
     * 拒答话术为主体：短、无引用角标、含拒答词。
     *
     * <p>三个条件缺一不可。只看长度会把"约 100 字、含未涵盖字样"的正常答案误判成拒答
     * （实测：养猫、开车两条被误杀）。带 [n] 说明有依据，更不可能是拒答。
     */
    public static boolean isRefusalOnly(String text) {
        if (text == null || text.isBlank()) {
            return true;
        }
        String flat = text.replaceAll("[\\s\\u00A0\\u3000]+", "");
        if (flat.length() > 60 || flat.matches(".*\\[\\d+].*")) {
            return false;
        }
        for (String mark : REFUSAL_MARKS) {
            if (flat.contains(mark)) {
                return true;
            }
        }
        return flat.contains("未查阅到") || flat.contains("未查到") || flat.contains("未找到");
    }

    /** 长答案里混入系统拒答话术 = 自认无依据仍作答 */
    public static boolean isSelfContradicting(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String flat = text.replaceAll("[\\s\\u00A0\\u3000]+", "");
        if (flat.length() <= MAX_LENGTH) {
            return false;
        }
        return flat.contains("知识库中未涵盖") || flat.contains("本知识库中未涵盖")
                || flat.contains("知识库未覆盖") || flat.contains("资料未提供具体条文");
    }
}
