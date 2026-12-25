package com.kb.common.util;

/**
 * 解析块与分块结果。pageNo / heading 会一路带到索引和引用卡片。
 */
public final class ChunkModels {

    private ChunkModels() {}

    public record ChunkSource(String text, Integer pageNo, String heading) {}

    public record ChunkPiece(String content, Integer pageNo, String heading) {}
}
