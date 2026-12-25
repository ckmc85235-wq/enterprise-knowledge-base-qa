package com.kb.module.ingestion.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.kb.common.util.ChunkModels;
import com.kb.module.document.entity.KbDocument;
import com.kb.module.ingestion.entity.KbChunk;
import com.kb.module.ingestion.mapper.KbChunkMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Service
@RequiredArgsConstructor
public class ChunkStoreService {

    private final KbChunkMapper chunkMapper;

    @Transactional
    public List<KbChunk> replace(KbDocument document, List<ChunkModels.ChunkPiece> pieces) {
        chunkMapper.delete(new LambdaQueryWrapper<KbChunk>().eq(KbChunk::getDocumentId, document.getId()));
        List<KbChunk> saved = new ArrayList<>();
        int index = 0;
        for (ChunkModels.ChunkPiece piece : pieces) {
            KbChunk chunk = new KbChunk();
            chunk.setKbId(document.getKbId());
            chunk.setDocumentId(document.getId());
            chunk.setChunkIndex(index++);
            chunk.setContent(piece.content());
            chunk.setHeading(piece.heading());
            chunk.setPageNo(piece.pageNo());
            chunk.setCharCount(piece.content().length());
            chunk.setCreateTime(LocalDateTime.now());
            chunkMapper.insert(chunk);
            saved.add(chunk);
        }
        return saved;
    }

    public void deleteByDocument(Long documentId) {
        chunkMapper.delete(new LambdaQueryWrapper<KbChunk>().eq(KbChunk::getDocumentId, documentId));
    }
}
