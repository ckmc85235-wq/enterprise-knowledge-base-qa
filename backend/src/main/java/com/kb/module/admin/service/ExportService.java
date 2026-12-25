package com.kb.module.admin.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonGenerator;
import com.kb.common.exception.BusinessException;
import com.kb.common.api.ErrorCode;
import com.kb.module.admin.entity.AuditLog;
import com.kb.module.admin.mapper.AuditLogMapper;
import com.kb.module.chat.entity.ChatMessage;
import com.kb.module.chat.entity.ChatSession;
import com.kb.module.chat.mapper.ChatMessageMapper;
import com.kb.module.chat.mapper.ChatSessionMapper;
import com.kb.module.document.entity.KbDocument;
import com.kb.module.document.mapper.KbDocumentMapper;
import com.kb.module.ingestion.entity.KbChunk;
import com.kb.module.ingestion.mapper.KbChunkMapper;
import com.kb.module.kb.entity.KnowledgeBase;
import com.kb.module.kb.mapper.KnowledgeBaseMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * 数据导出（阶段 3）：仅导出分块 JSON（不含 MinIO 原件，规避大文件 OOM）与对话/审计 CSV。
 * CSV 统一带 UTF-8 BOM（Excel 直开不乱码）；文件名做 URL 编码（Content-Disposition 仅 ASCII）。
 */
@Service
@RequiredArgsConstructor
public class ExportService {

    private final KbChunkMapper chunkMapper;
    private final KbDocumentMapper documentMapper;
    private final ChatSessionMapper sessionMapper;
    private final ChatMessageMapper messageMapper;
    private final AuditLogMapper auditLogMapper;
    private final KnowledgeBaseMapper kbMapper;

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyyMMdd");

    /** 知识库分块 JSON：流式写（JsonGenerator 直推输出流），不一次性加载全部分块到内存对象图 */
    public void exportChunks(Long kbId, OutputStream out) throws IOException {
        KnowledgeBase kb = kbMapper.selectById(kbId);
        if (kb == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "知识库不存在");
        }
        List<KbDocument> docs = documentMapper.selectList(new LambdaQueryWrapper<KbDocument>()
                .eq(KbDocument::getKbId, kbId)
                .eq(KbDocument::getDeleted, 0));

        JsonGenerator gen = new JsonFactory().createGenerator(out);
        gen.useDefaultPrettyPrinter();
        gen.writeStartObject();
        gen.writeObjectFieldStart("kb");
        gen.writeNumberField("id", kbId);
        gen.writeStringField("name", kb.getName());
        gen.writeStringField("exportedAt", LocalDateTime.now().format(TS));
        gen.writeEndObject();
        gen.writeNumberField("documentCount", docs.size());

        // 分块按 chunkIndex 升序流式写出；documentCount/chunkCount 元信息随写随算
        gen.writeFieldName("documents");
        gen.writeStartArray();
        for (KbDocument d : docs) {
            gen.writeStartObject();
            gen.writeNumberField("id", d.getId());
            gen.writeStringField("title", d.getTitle());
            gen.writeStringField("fileName", d.getFileName());
            gen.writeNumberField("chunkCount", d.getChunkCount() == null ? 0 : d.getChunkCount());
            gen.writeEndObject();
        }
        gen.writeEndArray();

        long total = chunkMapper.selectCount(new LambdaQueryWrapper<KbChunk>().eq(KbChunk::getKbId, kbId));
        gen.writeFieldName("chunkCount");
        gen.writeNumber(total);
        gen.writeFieldName("chunks");
        gen.writeStartArray();
        for (KbDocument d : docs) {
            List<KbChunk> chunks = chunkMapper.selectList(new LambdaQueryWrapper<KbChunk>()
                    .eq(KbChunk::getKbId, kbId)
                    .eq(KbChunk::getDocumentId, d.getId())
                    .orderByAsc(KbChunk::getChunkIndex));
            for (KbChunk c : chunks) {
                gen.writeStartObject();
                gen.writeNumberField("id", c.getId());
                gen.writeNumberField("documentId", d.getId());
                gen.writeStringField("documentTitle", d.getTitle());
                gen.writeNumberField("index", c.getChunkIndex() == null ? 0 : c.getChunkIndex());
                gen.writeStringField("heading", c.getHeading() == null ? "" : c.getHeading());
                gen.writeNumberField("pageNo", c.getPageNo() == null ? 0 : c.getPageNo());
                gen.writeStringField("content", c.getContent() == null ? "" : c.getContent());
                gen.writeEndObject();
            }
        }
        gen.writeEndArray();
        gen.writeEndObject();
        gen.flush();
        gen.close();
    }

    /** 对话记录 CSV（带 BOM）：会话ID,时间,用户ID,会话ID标题,角色,内容,反馈 */
    public void exportConversations(Long kbId, LocalDateTime from, LocalDateTime to, OutputStream out) throws IOException {
        List<ChatSession> sessions = sessionMapper.selectList(new LambdaQueryWrapper<ChatSession>()
                .eq(kbId != null, ChatSession::getKbId, kbId));
        StringBuilder sb = new StringBuilder();
        sb.append('\uFEFF'); // UTF-8 BOM：Excel 直开中文不乱码
        sb.append("会话ID,会话标题,时间,角色,内容,反馈\n");
        for (ChatSession s : sessions) {
            List<ChatMessage> msgs = messageMapper.selectList(new LambdaQueryWrapper<ChatMessage>()
                    .eq(ChatMessage::getSessionId, s.getId())
                    .ge(from != null, ChatMessage::getCreateTime, from)
                    .le(to != null, ChatMessage::getCreateTime, to)
                    .orderByAsc(ChatMessage::getId));
            for (ChatMessage m : msgs) {
                sb.append(csv(s.getId())).append(',')
                  .append(csv(s.getTitle())).append(',')
                  .append(csv(m.getCreateTime() == null ? "" : m.getCreateTime().format(TS))).append(',')
                  .append(csv(m.getRole())).append(',')
                  .append(csv(m.getContent())).append(',')
                  .append(csv(m.getFeedback() == null ? "" : m.getFeedback()))
                  .append('\n');
            }
        }
        out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
    }

    /** 审计日志 CSV（带 BOM）：时间,用户ID,动作,目标,详情 */
    public void exportAuditLogs(LocalDateTime from, LocalDateTime to, String action, OutputStream out) throws IOException {
        List<AuditLog> logs = auditLogMapper.selectList(new LambdaQueryWrapper<AuditLog>()
                .ge(from != null, AuditLog::getCreateTime, from)
                .le(to != null, AuditLog::getCreateTime, to)
                .eq(action != null && !action.isBlank(), AuditLog::getAction, action)
                .orderByAsc(AuditLog::getCreateTime));
        StringBuilder sb = new StringBuilder();
        sb.append('\uFEFF');
        sb.append("时间,用户ID,动作,目标,详情\n");
        for (AuditLog l : logs) {
            sb.append(csv(l.getCreateTime() == null ? "" : l.getCreateTime().format(TS))).append(',')
              .append(csv(l.getUserId())).append(',')
              .append(csv(l.getAction())).append(',')
              .append(csv(l.getTarget())).append(',')
              .append(csv(l.getDetail()))
              .append('\n');
        }
        out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
    }

    /** 导出文件名：{库名/类型}-…-{日期}.json/csv，文件名 URL 编码 */
    public String encodedFilename(String base, String ext) {
        String name = base + "-" + LocalDateTime.now().format(DATE) + "." + ext;
        return URLEncoder.encode(name, StandardCharsets.UTF_8).replace("+", "%20");
    }

    /** CSV 字段转义：含逗号/引号/换行时加引号，内部引号翻倍 */
    private String csv(Object v) {
        String s = v == null ? "" : String.valueOf(v).replace("\r", " ").replace("\n", " ");
        if (s.contains(",") || s.contains("\"")) {
            return '"' + s.replace("\"", "\"\"") + '"';
        }
        return s;
    }
}
