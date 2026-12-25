package com.kb.common.util;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TextChunkerTest {

    private final TextChunker chunker = new TextChunker();

    @Test
    void keepsHeadingAndPage() {
        String text = "# 年假制度\n员工入职满一年可申请年假。\n## 申请流程\n提前三个工作日在系统提交。";
        List<ChunkModels.ChunkPiece> pieces = chunker.chunk(List.of(new ChunkModels.ChunkSource(text, 2, null)), 500, 20);
        assertFalse(pieces.isEmpty());
        assertEquals(2, pieces.get(0).pageNo());
        assertTrue(pieces.stream().anyMatch(p -> "年假制度".equals(p.heading()) || "申请流程".equals(p.heading())));
        assertTrue(pieces.stream().anyMatch(p -> p.content().contains("三个工作日")));
    }

    @Test
    void splitsLongTextWithOverlap() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 40; i++) {
            sb.append("这是第").append(i).append("句用于验证递归分块是否保留重叠。");
        }
        String source = sb.toString();
        List<ChunkModels.ChunkPiece> pieces = chunker.chunk(
                List.of(new ChunkModels.ChunkSource(source, 1, "测试")), 120, 30);
        assertTrue(pieces.size() > 1);
        String piece0 = pieces.get(0).content();
        String piece1 = pieces.get(1).content();
        // 重叠区应对齐句界：下一块与上一块结尾保留完整重叠，且重叠起点紧跟句界符
        int shared = 0;
        for (int len = Math.min(piece0.length(), piece1.length()); len >= 4; len--) {
            if (piece0.endsWith(piece1.substring(0, len))) {
                shared = len;
                break;
            }
        }
        assertTrue(shared >= 4, "重叠区应≥4字");
        assertEquals('。', source.charAt(piece0.length() - shared - 1), "重叠区起点应紧跟句界");
    }

    @Test
    void overlapAlignsToCommaBoundary() {
        // 无 。；！？\n 的长顿号/逗号句走 hardWindow 路径，验证 ，、： 也参与对齐
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 12; i++) {
            sb.append("将系统化的、规范的、可量化的方法应用于软件的开发运行和维护环节").append(i).append("，");
        }
        String source = sb.toString();
        List<ChunkModels.ChunkPiece> pieces = chunker.chunk(
                List.of(new ChunkModels.ChunkSource(source, 1, "软工")), 100, 50);
        assertTrue(pieces.size() > 1);
        for (int k = 1; k < pieces.size(); k++) {
            String piece = pieces.get(k).content();
            String head = piece.substring(0, Math.min(7, piece.length()));
            int pos = source.lastIndexOf(head);
            assertTrue(pos > 0, "块" + k + "开头不在原文中: " + head);
            assertTrue("，、。；！？：,:;\n".indexOf(source.charAt(pos - 1)) >= 0,
                    "块" + k + "以半个词开头: " + head + " prevCode=" + (int) source.charAt(pos - 1));
        }
    }

    @Test
    void overlapNeverSplitsMidWord() {
        // 复刻线上真实事故：条目列表“惯用过程模型：瀑布模型；…”被重叠区截成“用过程模型：…”
        String item11 = "11. 惯用过程模型：瀑布模型；V模型；增量过程模型；原型模型，螺旋模型；并发模型；";
        StringBuilder sb = new StringBuilder();
        sb.append("10. 四种过程流：线性过程流；迭代过程流；演化过程流；并行过程流；\n");
        sb.append(item11.repeat(5));
        sb.append("\n12. 专用过程模型：基于构件；形式化方法模型；面向方面\n");
        String source = sb.toString();
        List<ChunkModels.ChunkPiece> pieces = chunker.chunk(
                List.of(new ChunkModels.ChunkSource(source, 1, "软件工程")), 150, 60);
        assertTrue(pieces.size() > 1);
        for (int k = 1; k < pieces.size(); k++) {
            String piece = pieces.get(k).content();
            String head = piece.substring(0, Math.min(8, piece.length()));
            int pos = source.lastIndexOf(head);
            assertTrue(pos > 0, "块" + k + "开头不在原文中: " + head);
            assertTrue("，、。；！？：,:;\n".indexOf(source.charAt(pos - 1)) >= 0,
                    "块" + k + "以半个词开头: " + head + " prevCode=" + (int) source.charAt(pos - 1));
        }
        for (ChunkModels.ChunkPiece p : pieces) {
            assertFalse(p.content().startsWith("用过程模型"), "“惯用过程模型”被截成“用过程模型”");
            assertFalse(p.content().startsWith("过程模型"), "“惯用过程模型”被截短");
        }
    }
}
