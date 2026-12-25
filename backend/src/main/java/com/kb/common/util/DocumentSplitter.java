package com.kb.common.util;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 文档边界识别。
 *
 * <p>一份 TXT/PDF 常把多部法律、办法、章程首尾相接（学生手册就是 20 部法规拼起来的），
 * 每部都有自己的「第一条」「第一章 总则」，条号在部与部之间重复，引用卡只能给出一个指代不明的
 * 「第一章 总则 · 第六条」。这里按「标题行 + 紧跟通过日期或目录」两个证据同时命中才切，
 * 单看标题会把正文里提到的法律名也当成边界。
 */
public final class DocumentSplitter {

    /** 标题行：整行只有法律/办法/准则/章程名，且不以「（一）」或编号开头 */
    private static final Pattern TITLE = Pattern.compile(
            "^\\s*(?![（(\\d])(?:中华人民共和国[^\\s]{2,24}法|[^\\s]{2,30}(?:办法|规定|准则|条例|章程|细则)\\s*)$");

    /**
     * 结构证据：紧跟标题的下一行必须是「通过日期 / 目录 / 第一章 / 第一条」之一。
     * 只认这两种章节和条号，是因为每部法规只出现一次「第一章」「第一条」——
     * 标题在页眉重复出现时，后面跟的永远是第X条（X&gt;1）或第X章，不会被误判成边界。
     */
    private static final Pattern EVIDENCE = Pattern.compile(
            "^\\s*(?:[（(]\\s*\\d{4}\\s*年.*"
                    + "|目[\\s\\u3000]*录[\\s\\u3000]*"
                    + "|第[一1]章.*"
                    + "|第[一1]条.*)$");

    /** 证据行只认紧邻的下一行：标题折成两行时，中间那半截不能当证据用 */
    private static final int LOOKAHEAD = 1;

    /** 折行标题：上一行短、不成句、不是条章号，就把两行拼起来当标题 */
    private static final int STITCH_MAX = 18;
    private static final Pattern STITCH_SKIP = Pattern.compile(
            "^\\s*(?:第[0-9０-９一二三四五六七八九十百千]+[条章节]|[（(]?\\d|目[\\s\\u3000]*录).*$");

    private DocumentSplitter() {
    }

    public record Segment(String title, String text) {
    }

    /** 没有识别出边界时返回单个 Segment(title=null)，调用方行为与改造前一致 */
    public static List<Segment> split(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        String[] lines = text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        List<Cut> cuts = new ArrayList<>();
        for (int i = 0; i < lines.length; i++) {
            String title = lines[i].trim();
            if (title.isEmpty() || !TITLE.matcher(title).matches()) {
                continue;
            }
            if (!hasEvidence(lines, i + 1)) {
                continue;
            }
            int from = i;
            int prev = prevNonEmpty(lines, i);
            if (prev >= 0) {
                String head = lines[prev].trim();
                String joined = head + title;
                if (head.length() <= STITCH_MAX && !head.contains("。") && !STITCH_SKIP.matcher(head).matches()
                        && TITLE.matcher(joined).matches()) {
                    from = prev;
                    title = joined;
                }
            }
            cuts.add(new Cut(from, title));
        }
        if (cuts.isEmpty()) {
            return List.of(new Segment(null, text));
        }
        List<Segment> segments = new ArrayList<>();
        if (cuts.get(0).line() > 0) {
            segments.add(new Segment(null, join(lines, 0, cuts.get(0).line())));
        }
        for (int i = 0; i < cuts.size(); i++) {
            int from = cuts.get(i).line();
            int to = i + 1 < cuts.size() ? cuts.get(i + 1).line() : lines.length;
            segments.add(new Segment(cuts.get(i).title(), join(lines, from, to)));
        }
        return segments;
    }

    private record Cut(int line, String title) {
    }

    /** 去掉正文里与标题同名的行（标题在每页页眉会重复出现） */
    public static String stripTitle(Segment segment) {
        if (segment == null || segment.text() == null) {
            return "";
        }
        if (segment.title() == null) {
            return segment.text();
        }
        StringBuilder sb = new StringBuilder(segment.text().length());
        for (String line : segment.text().replace("\r\n", "\n").split("\n", -1)) {
            if (line.trim().equals(segment.title())) {
                continue;
            }
            sb.append(line).append('\n');
        }
        return sb.toString();
    }

    private static boolean hasEvidence(String[] lines, int from) {
        int seen = 0;
        for (int i = from; i < lines.length && seen < LOOKAHEAD; i++) {
            String t = lines[i].trim();
            if (t.isEmpty()) {
                continue;
            }
            return EVIDENCE.matcher(t).matches();
        }
        return false;
    }

    private static int prevNonEmpty(String[] lines, int from) {
        for (int i = from - 1; i >= 0; i--) {
            if (!lines[i].trim().isEmpty()) {
                return i;
            }
        }
        return -1;
    }

    private static String join(String[] lines, int from, int to) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < to; i++) {
            sb.append(lines[i]).append('\n');
        }
        return sb.toString();
    }
}
