package com.kb.common.util;

import java.util.regex.Pattern;

/**
 * 入库文本的页脚/版权杂质清洗：网络抓取与 PDF 转换常混入
 * “律所团队|地址|电话：010-xxxx 53 / 101”之类的页脚行，占 token 且干扰检索。
 * 只删整行且行长受限，避免误伤含电话号码的正常正文。
 */
public final class BoilerplateCleaner {

    private static final Pattern PHONE = Pattern.compile(
            "(?:\\+?86[- ]?)?1[3-9]\\d{9}|0\\d{2,3}[- ]?\\d{7,8}|\\d{3,4}-\\d{7,8}");
    private static final Pattern PAGE_MARK = Pattern.compile("\\d{1,3}\\s*/\\s*\\d{1,3}\\s*$");
    private static final Pattern SITE_MARK = Pattern.compile(
            "(www\\.|https?://|\\.com|\\.cn|\\.net|\\.org)", Pattern.CASE_INSENSITIVE);

    private BoilerplateCleaner() {
    }

    public static String clean(String text) {
        if (text == null || text.isBlank()) {
            return text;
        }
        StringBuilder out = new StringBuilder(text.length());
        for (String line : text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1)) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty() && isBoilerplate(trimmed)) {
                continue;
            }
            out.append(line).append('\n');
        }
        String result = out.toString().replaceAll("\\n{3,}", "\n\n").trim();
        return result.isEmpty() ? text : result;
    }

    static boolean isBoilerplate(String line) {
        if (line.length() > 120) {
            return false;
        }
        boolean hasPhone = PHONE.matcher(line).find();
        if (hasPhone && (line.contains("电话") || line.contains("手机") || line.contains("联系"))) {
            return true;
        }
        if (hasPhone && (line.contains("大厦") || line.contains("街道") || line.contains("号楼")
                || line.contains("号院") || line.contains("地址"))) {
            return true;
        }
        if (PAGE_MARK.matcher(line).find() && line.length() <= 40) {
            return true;
        }
        if ((line.contains("版权所有") || line.contains("©") || line.contains("All Rights Reserved"))
                && line.length() <= 60) {
            return true;
        }
        return SITE_MARK.matcher(line).find() && hasPhone;
    }
}
