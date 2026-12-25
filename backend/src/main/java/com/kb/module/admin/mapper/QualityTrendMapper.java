package com.kb.module.admin.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 质量趋势聚合查询（只读，纯增量）。
 * 注意：kb_audit_log.target 为 varchar，语义因 action 而异——
 * 引用类（CITE_WEAK_REFERENCE/CITE_HALLUCINATION）的 target 是数量 → 用 SUM；
 * 追问类（REPEAT_ASK/REPEAT_ASK_LIKELY）的 target 是 sessionId → 用 COUNT。
 * 两类绝不能混用同一个聚合函数。
 */
@Mapper
public interface QualityTrendMapper {

    /** 每日助手回答数 */
    @Select("SELECT DATE(create_time) d, COUNT(*) c FROM kb_chat_message "
          + "WHERE role = 'ASSISTANT' AND create_time >= #{from} "
          + "GROUP BY DATE(create_time) ORDER BY d")
    List<Map<String, Object>> dailyAnswers(@Param("from") LocalDateTime from);

    /** 每日赞/踩数 */
    @Select("SELECT DATE(create_time) d, feedback f, COUNT(*) c FROM kb_chat_message "
          + "WHERE feedback IS NOT NULL AND create_time >= #{from} "
          + "GROUP BY DATE(create_time), feedback ORDER BY d")
    List<Map<String, Object>> dailyFeedback(@Param("from") LocalDateTime from);

    /** 每日引用类信号计数（弱引用/幻觉）：target 是数量，用 SUM */
    @Select("SELECT DATE(create_time) d, action a, SUM(CAST(target AS UNSIGNED)) c "
          + "FROM kb_audit_log WHERE create_time >= #{from} "
          + "AND action IN ('CITE_WEAK_REFERENCE', 'CITE_HALLUCINATION', 'CITE_ALL_WEAK') "
          + "GROUP BY DATE(create_time), action ORDER BY d")
    List<Map<String, Object>> dailyCiteAudit(@Param("from") LocalDateTime from);

    /** 每日追问类信号计数（显式/疑似追问）：target 是 sessionId，用 COUNT */
    @Select("SELECT DATE(create_time) d, action a, COUNT(*) c "
          + "FROM kb_audit_log WHERE create_time >= #{from} "
          + "AND action IN ('REPEAT_ASK', 'REPEAT_ASK_LIKELY') "
          + "GROUP BY DATE(create_time), action ORDER BY d")
    List<Map<String, Object>> dailyRepeatAudit(@Param("from") LocalDateTime from);
}
