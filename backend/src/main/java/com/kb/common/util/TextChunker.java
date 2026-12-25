package com.kb.common.util;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 标题感知 + 递归字符分块。参数 chunkSize / overlap 可配置。
 */
public class TextChunker {

    private static final Pattern HEADING = Pattern.compile(
            "^(#{1,6}\\s+.+|第[0-9０-９一二三四五六七八九十百千]+(?:分)?[编章节篇部].{0,40})$");

    /** 条款行必须锚定行首：正文里的"依照本法第一百四十三条"不能当作新条款 */
    private static final Pattern ARTICLE_LINE = Pattern.compile(
            "^[\\s\\u3000]*第[0-9０-９一二三四五六七八九十百千]+条", Pattern.MULTILINE);

    /** 条号本身，用于给超长条的续块补回锚点（只认块首，避免抓到正文里的交叉引用） */
    private static final Pattern ARTICLE_NO = Pattern.compile("^第[0-9０-９一二三四五六七八九十百千]+条");

    /** 项界/句界：句号、分号、换行后切，碰到「（一）」前切 */
    private static final Pattern UNIT_SPLIT = Pattern.compile(
            "(?<=[。；！？\\n])|(?=[（(][一二三四五六七八九十]{1,3}[)）])");

    /** 法规抬头的制定/修正日期行 */
    private static final Pattern PREAMBLE = Pattern.compile(
            "\\d{4}年.{0,120}(通过|修正|修订|公布|施行|核准)");

    /** 编号式目录行：「1、中华人民共和国高等教育法…………1」，点线 + 页码结尾 */
    private static final Pattern TOC_LINE = Pattern.compile(".*(?:\\.{3,}|…{2,})\\s*\\d{1,4}\\s*$");

    /** 目录判定：连续标题行数下限，以及单行长度上限 */
    private static final int TOC_MIN_LINES = 3;
    private static final int TOC_MAX_LINE = 20;

    /** 段落最小正文长度：短于此值的 section 与相邻段合并 */
    private static final int MIN_SECTION = 80;

    /** 单条正文长度下限：短于此值的法条与下一条合并，避免条文碎片 */
    private static final int MIN_ARTICLE = 50;

    private static final String[] SEPARATORS = {"\n\n", "\n", "。", "；", "！", "？", ". ", " "};

    public List<ChunkModels.ChunkPiece> chunk(List<ChunkModels.ChunkSource> sources, int chunkSize, int overlap) {
        return chunk(sources, chunkSize, overlap, Integer.MAX_VALUE);
    }

    /**
     * maxPieces 上限在切分过程中生效：达到即停止，不再把剩余文本物化成片段。
     */
    public List<ChunkModels.ChunkPiece> chunk(List<ChunkModels.ChunkSource> sources, int chunkSize, int overlap,
                                              int maxPieces) {
        int size = Math.max(80, chunkSize);
        int ov = Math.max(0, Math.min(overlap, size / 2));
        int limit = Math.max(1, maxPieces);
        List<ChunkModels.ChunkPiece> result = new ArrayList<>();
        if (sources == null) {
            return result;
        }
        for (ChunkModels.ChunkSource source : sources) {
            if (source == null || source.text() == null || source.text().isBlank()) {
                continue;
            }
            String baseHeading = blankToNull(source.heading());
            // 页眉频次必须在整篇上统计：按法规切开后，每部只剩 1~2 次，单段统计必然漏掉
            Map<String, Integer> headerFreq = headerFrequency(source.text());
            for (DocumentSplitter.Segment segment : DocumentSplitter.split(source.text())) {
                String body = dropRepeatedHeaders(DocumentSplitter.stripTitle(segment), headerFreq);
                String segBase = segment.title() == null ? baseHeading : null;
                for (Section section : splitSections(body, segBase)) {
                    String heading = compose(segment.title(), section.heading());
                    for (Section article : splitByArticle(section.text(), heading, size)) {
                        for (String piece : recursiveSplit(article.text(), size, ov, limit - result.size())) {
                            String cleaned = piece.trim();
                            if (cleaned.length() < 2 || isMeta(cleaned)) {
                                continue;
                            }
                            result.add(new ChunkModels.ChunkPiece(cleaned, source.pageNo(), article.heading()));
                            if (result.size() >= limit) {
                                return result;
                            }
                        }
                    }
                }
            }
        }
        return result;
    }

    /**
     * 切段：孤立标题不单独成段、目录整段丢弃、短段并入相邻段。
     *
     * <p>原实现遇到标题就 flush，而 flush 出的 buf 里只有标题本身——目录里连续多行
     * "第X章 XXX" 时，每一行都成为独立 section，最终变成 17 字的碎块，
     * 检索时又因词面精确匹配抢占高分，把真正的条文挤下去。
     */
    private List<Section> splitSections(String text, String baseHeading) {
        String[] lines = text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        boolean[] inFence = fenceMask(lines);
        boolean[] isHeading = new boolean[lines.length];
        boolean[] isToc = new boolean[lines.length];
        for (int i = 0; i < lines.length; i++) {
            isHeading[i] = !inFence[i] && HEADING.matcher(lines[i].trim()).matches();
            isToc[i] = !inFence[i] && TOC_LINE.matcher(lines[i].trim()).matches();
        }
        boolean[] drop = dropToc(lines, isHeading, isToc);
        List<Section> sections = new ArrayList<>();
        String heading = baseHeading;
        StringBuilder buf = new StringBuilder();
        for (int i = 0; i < lines.length; i++) {
            if (drop[i]) {
                continue;
            }
            String trimmed = lines[i].trim();
            if (isHeading[i]) {
                if (hasBody(buf)) {
                    sections.add(new Section(heading, buf.toString()));
                    buf.setLength(0);
                }
                heading = stripHashes(trimmed);
            }
            buf.append(lines[i]).append('\n');
        }
        if (buf.length() > 0) {
            sections.add(new Section(heading, buf.toString()));
        }
        return mergeTinySections(sections);
    }

    /**
     * 删除重复页眉：同一文档里出现 >=3 次、长度 <30 字、不含句号的短行，
     * 是 PDF 每页的页眉（「東華大學 / DONGHUA UNIVERSITY / 本科生学生手册」）。
     * 它们插在正文中间，会稀释向量并干扰 BM25。
     */
    private static Map<String, Integer> headerFrequency(String text) {
        Map<String, Integer> freq = new HashMap<>();
        for (String line : text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1)) {
            String t = line.trim();
            if (t.isEmpty() || t.length() > 30 || t.contains("。")) {
                continue;
            }
            freq.merge(t, 1, Integer::sum);
        }
        return freq;
    }

    private static String dropRepeatedHeaders(String text, Map<String, Integer> freq) {
        StringBuilder sb = new StringBuilder(text.length());
        for (String line : text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1)) {
            String t = line.trim();
            boolean header = freq.getOrDefault(t, 0) >= 3
                    && !ARTICLE_LINE.matcher(t).find()
                    && !HEADING.matcher(t).matches();
            if (header) {
                continue;
            }
            sb.append(line).append('\n');
        }
        return sb.toString();
    }

    /** 代码围栏内的行不参与标题判定，否则笔记里的 "#### selenium" 会被当成章节 */
    private static boolean[] fenceMask(String[] lines) {
        boolean[] mask = new boolean[lines.length];
        boolean inFence = false;
        for (int i = 0; i < lines.length; i++) {
            String t = lines[i].trim();
            if (t.startsWith("~~~") || t.startsWith("```")) {
                inFence = !inFence;
                mask[i] = true;
                continue;
            }
            mask[i] = inFence;
        }
        return mask;
    }

    /** 连续多个短标题行判定为目录：没有正文、只会抢占检索分数 */
    private static boolean[] dropToc(String[] lines, boolean[] isHeading, boolean[] isToc) {
        boolean[] drop = new boolean[lines.length];
        // 编号式目录：连续 3 行以上「标题点线页码」，整段丢弃
        for (int i = 0; i < lines.length; ) {
            if (!isToc[i]) {
                i++;
                continue;
            }
            int j = i;
            while (j < lines.length && (isToc[j] || lines[j].trim().isEmpty())) {
                j++;
            }
            int hits = 0;
            for (int k = i; k < j; k++) {
                if (isToc[k]) {
                    hits++;
                }
            }
            if (hits >= 3) {
                for (int k = i; k < j; k++) {
                    drop[k] = true;
                }
            }
            i = j > i ? j : i + 1;
        }
        for (int i = 0; i < lines.length; ) {
            if (drop[i] || !isHeading[i]) {
                i++;
                continue;
            }
            int j = i;
            int count = 0;
            int longCount = 0;
            while (j < lines.length && (isHeading[j] || lines[j].trim().isEmpty())) {
                if (isHeading[j]) {
                    count++;
                    if (lines[j].trim().length() >= TOC_MAX_LINE) {
                        longCount++;
                    }
                }
                j++;
            }
            // 允许少量长标题：民法典目录 138 行里只有「第五章 国家所有权和集体所有权、私人所有权」
            // 21 字，原来「全部短于 20 字」的条件被这一行击穿，整块目录留了下来。
            if (count >= TOC_MIN_LINES && longCount <= Math.max(1, count / 10)) {
                for (int k = i; k < j; k++) {
                    drop[k] = true;
                }
            }
            i = j > i ? j : i + 1;
        }
        return drop;
    }

    /**
     * 按「第X条」切分：条款类文本以条号为语义边界，一条一块。
     * 单条不足 MIN_ARTICLE 字时与下一条合并，块内保留各自条号，避免"消灭目录碎片、制造条文碎片"。
     */
    private List<Section> splitByArticle(String text, String heading, int size) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        Matcher matcher = ARTICLE_LINE.matcher(text);
        List<Integer> starts = new ArrayList<>();
        while (matcher.find()) {
            starts.add(matcher.start());
        }
        if (starts.size() < 2) {
            return isPreambleMeta(text) ? List.of() : List.of(new Section(heading, text));
        }
        List<Section> articles = new ArrayList<>();
        if (starts.get(0) > 0) {
            String pre = text.substring(0, starts.get(0)).trim();
            // 前言里常带整段目录（标题 + 通过日期 + 目录 + 各编章节），目录对检索无用且会抢占分数，
            // 只保留"目录"之前的文档头
            int toc = pre.indexOf("目录");
            if (toc > 0) {
                pre = pre.substring(0, toc).trim();
            }
            if (pre.replaceAll("\\s", "").length() > 20 && !isPreambleMeta(pre)) {
                articles.add(new Section(heading, pre));
            }
        }
        for (int i = 0; i < starts.size(); i++) {
            int from = starts.get(i);
            int to = i + 1 < starts.size() ? starts.get(i + 1) : text.length();
            String body = text.substring(from, to).trim();
            if (!body.isEmpty()) {
                articles.add(new Section(heading, body));
            }
        }
        List<Section> merged = new ArrayList<>();
        for (Section article : articles) {
            if (bodyLength(article.text()) > size) {
                merged.addAll(splitLongArticle(article, size));
                continue;
            }
            if (!merged.isEmpty() && bodyLength(article.text()) < MIN_ARTICLE) {
                Section prev = merged.remove(merged.size() - 1);
                merged.add(new Section(prev.heading(), prev.text() + "\n" + article.text()));
            } else {
                merged.add(article);
            }
        }
        return merged;
    }

    /**
     * 超长条按款切。一条超过窗口时原先由 recursiveSplit 从「。」处硬切，续块丢掉「第X条」开头，
     * 引用卡按块内条号定位就会指到后面那一条（宿舍管理规定第十四条 800 字，曾被切成 3 块，
     * 续块的第一个条号是第十七条）。这里按「（一）（二）」项界贪心打包，续块补回条号。
     */
    private List<Section> splitLongArticle(Section article, int size) {
        String body = article.text();
        String no = "";
        Matcher matcher = ARTICLE_NO.matcher(body);
        if (matcher.find()) {
            no = matcher.group();
        }
        String prefix = no.isEmpty() ? "" : no + "（续）\n";
        int budget = Math.max(120, size - prefix.length());
        List<String> parts = packUnits(body, budget);
        List<Section> out = new ArrayList<>(parts.size());
        for (int i = 0; i < parts.size(); i++) {
            out.add(new Section(article.heading(), i == 0 ? parts.get(i) : prefix + parts.get(i)));
        }
        return out;
    }

    /** 按项界/句界切单元，贪心装到 budget 以内；单个单元超预算时再硬切 */
    private List<String> packUnits(String body, int budget) {
        List<String> parts = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String unit : UNIT_SPLIT.split(body)) {
            if (unit.isEmpty()) {
                continue;
            }
            if (unit.length() > budget) {
                if (current.length() > 0) {
                    parts.add(current.toString());
                    current.setLength(0);
                }
                parts.addAll(hardWindow(unit, budget, 0, Integer.MAX_VALUE));
                continue;
            }
            if (current.length() > 0 && current.length() + unit.length() > budget) {
                parts.add(current.toString());
                current.setLength(0);
            }
            current.append(unit);
        }
        if (current.length() > 0) {
            parts.add(current.toString());
        }
        return parts.isEmpty() ? List.of(body) : parts;
    }

    /** 法规抬头：只有制定/修正日期、没有完整句子，进库只会蹭检索分 */
    private static boolean isPreambleMeta(String text) {
        String flat = text.replaceAll("\\s", "");
        if (flat.contains("。") || flat.length() > 400) {
            return false;
        }
        return PREAMBLE.matcher(flat).find();
    }

    /** 短段并入前一段：残留的标题碎片、说明行不再独立成块 */
    private List<Section> mergeTinySections(List<Section> sections) {
        List<Section> out = new ArrayList<>();
        for (Section section : sections) {
            if (!out.isEmpty() && bodyLength(section.text()) < MIN_SECTION) {
                Section prev = out.remove(out.size() - 1);
                out.add(new Section(prev.heading(), prev.text() + section.text()));
            } else {
                out.add(section);
            }
        }
        return out;
    }

    /**
     * 文档元信息块：属性分隔符 + 字段名，且整块没有完整句子。
     * 民法典首块是「制定机关/公布日期/文号/施行日期」，进库后只会蹭检索分。
     */
    private static boolean isMeta(String text) {
        String flat = text.replaceAll("\\s", "");
        // OCR 占位符：封面上的空图形区，没有任何检索价值
        if (flat.contains("（无文字内容）") || flat.contains("(无文字内容)")) {
            return true;
        }
        boolean hasField = flat.contains("【") && flat.contains("】");
        boolean hasBox = flat.contains("□") || flat.contains("■");
        return (hasField || hasBox) && !flat.contains("。");
    }

    private static boolean hasBody(StringBuilder buf) {
        return !buf.toString().replaceAll("\\s", "").isEmpty();
    }

    private static int bodyLength(String text) {
        return text == null ? 0 : text.replaceAll("\\s", "").length();
    }

    private List<String> recursiveSplit(String text, int size, int overlap, int maxOut) {
        if (maxOut <= 0) {
            return List.of();
        }
        if (text.length() <= size) {
            return List.of(text);
        }
        String separator = pickSeparator(text);
        if (separator == null) {
            return hardWindow(text, size, overlap, maxOut);
        }
        String[] parts = text.split(Pattern.quote(separator), -1);
        List<String> merged = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i];
            String glue = i < parts.length - 1 ? separator : "";
            String unit = part + glue;
            if (unit.length() > size) {
                flush(merged, current);
                int remain = maxOut - merged.size();
                if (remain <= 0) {
                    return merged;
                }
                if (unit.length() >= text.length()) {
                    merged.addAll(hardWindow(part.isEmpty() ? unit : part, size, overlap, remain));
                } else {
                    merged.addAll(recursiveSplit(unit, size, overlap, remain));
                }
                if (merged.size() >= maxOut) {
                    return merged;
                }
                continue;
            }
            if (current.length() > 0 && current.length() + unit.length() > size) {
                String done = current.toString();
                merged.add(done);
                if (merged.size() >= maxOut) {
                    return merged;
                }
                String tail = tail(done, overlap);
                current.setLength(0);
                current.append(tail);
            }
            current.append(unit);
        }
        flush(merged, current);
        return merged;
    }

    private void flush(List<String> merged, StringBuilder current) {
        if (current.length() > 0) {
            merged.add(current.toString());
            current.setLength(0);
        }
    }

    private String pickSeparator(String text) {
        for (String sep : SEPARATORS) {
            if (text.contains(sep)) {
                return sep;
            }
        }
        return null;
    }

    private List<String> hardWindow(String text, int size, int overlap, int maxOut) {
        List<String> out = new ArrayList<>();
        int step = Math.max(1, size - overlap);
        int i = 0;
        while (i < text.length()) {
            int s = i;
            int end = Math.min(text.length(), s + size);
            if (s > 0) {
                // 与 tail() 同规则：起点对齐到最近句界（先向后、再向前，各限 overlap/2）
                int backLimit = Math.max(0, s - Math.max(4, overlap / 2));
                boolean aligned = false;
                for (int k = s - 1; k >= backLimit; k--) {
                    if (isBoundary(text.charAt(k))) {
                        s = k + 1;
                        aligned = true;
                        break;
                    }
                }
                if (!aligned) {
                    int limit = Math.min(text.length(), s + Math.max(4, overlap / 2));
                    for (int k = s; k < limit; k++) {
                        if (isBoundary(text.charAt(k))) {
                            s = k + 1;
                            break;
                        }
                    }
                }
                end = Math.min(text.length(), s + size);
            }
            out.add(text.substring(s, end));
            if (end >= text.length() || out.size() >= maxOut) {
                break;
            }
            i = s + step;
        }
        return out;
    }

    private String tail(String text, int overlap) {
        if (overlap <= 0 || text.isEmpty()) {
            return "";
        }
        int start = Math.max(0, text.length() - overlap);
        // 对齐到最近的句界（。；！？，、：\n），避免下一块以半个词开头（如“惯用过程模型”被截成“用过程模型”）
        // 先向后扫（重叠区略涨），再向前扫（重叠区缩水），各限 overlap/2，都找不到才保留原起点
        int backLimit = Math.max(0, start - Math.max(4, overlap / 2));
        for (int i = start - 1; i >= backLimit; i--) {
            if (isBoundary(text.charAt(i))) {
                return text.substring(i + 1);
            }
        }
        int limit = Math.min(text.length(), start + Math.max(4, overlap / 2));
        for (int i = start; i < limit; i++) {
            if (isBoundary(text.charAt(i))) {
                return text.substring(i + 1);
            }
        }
        return text.substring(start);
    }

    private static boolean isBoundary(char c) {
        return c == '。' || c == '；' || c == '！' || c == '？' || c == '\n'
                || c == '，' || c == ',' || c == '、' || c == '：' || c == ':';
    }

    private String stripHashes(String heading) {
        return heading.replaceFirst("^#{1,6}\\s+", "").trim();
    }

    /** 引用卡路径 = 法规名 · 章名，条号在文档内重复时靠它区分 */
    private static String compose(String title, String heading) {
        if (title == null) {
            return heading;
        }
        if (heading == null || heading.isBlank()) {
            return title;
        }
        return title + " · " + heading;
    }

    private String blankToNull(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        return s.trim();
    }

    private record Section(String heading, String text) {}
}
