package com.kb.module.kb;

import com.kb.module.kb.service.KbService;
import com.kb.security.SecurityContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;

@Tag("integration")
@SpringBootTest(properties = {
        "lucene.index-dir=target/test-lucene",
        "ocr.cache-dir=target/test-ocr",
        "experiment.dir=target/test-experiments"
})
class KbCascadeDeleteTest {

    private static final long KB_ID = 888L;
    private static final long SESSION_ID = 8881L;

    @Autowired
    private KbService kbService;
    @Autowired
    private JdbcTemplate jdbc;

    private Long ownerId;

    @BeforeEach
    void setUp() {
        ownerId = jdbc.queryForObject(
                "SELECT id FROM sys_user WHERE deleted = 0 ORDER BY id LIMIT 1", Long.class);
        clean();
        jdbc.update("INSERT INTO kb_knowledge_base (id, name, owner_id, visibility, deleted, create_time, update_time) "
                + "VALUES (?, '__cascade_test__', ?, 'PRIVATE', 0, NOW(), NOW())", KB_ID, ownerId);
        jdbc.update("INSERT INTO kb_chat_session (id, kb_id, user_id, title, deleted, create_time, update_time) "
                + "VALUES (?, ?, ?, 'test', 0, NOW(), NOW())", SESSION_ID, KB_ID, ownerId);
        jdbc.update("INSERT INTO kb_chat_session (id, kb_id, user_id, title, deleted, create_time, update_time) "
                + "VALUES (?, ?, ?, 'deleted-before', 1, NOW(), NOW())", SESSION_ID + 1, KB_ID, ownerId);
        jdbc.update("INSERT INTO kb_chat_message (session_id, role, content, create_time) VALUES (?, 'USER', 'hi', NOW())",
                SESSION_ID);
        jdbc.update("INSERT INTO kb_chat_message (session_id, role, content, create_time) VALUES (?, 'ASSISTANT', 'hello', NOW())",
                SESSION_ID + 1);
        SecurityContext.set(new SecurityContext.LoginUser(ownerId, "cascade-test", "USER"));
    }

    @AfterEach
    void tearDown() {
        SecurityContext.clear();
        clean();
    }

    private void clean() {
        jdbc.update("DELETE FROM kb_chat_message WHERE session_id IN (SELECT id FROM kb_chat_session WHERE kb_id = ?)", KB_ID);
        jdbc.update("DELETE FROM kb_chat_session WHERE kb_id = ?", KB_ID);
        jdbc.update("DELETE FROM kb_member WHERE kb_id = ?", KB_ID);
        jdbc.update("DELETE FROM kb_knowledge_base WHERE id = ?", KB_ID);
    }

    @Test
    void deletePhysicallyRemovesSessionsAndMessages() {
        assertEquals(2, count("SELECT COUNT(*) FROM kb_chat_session WHERE kb_id = ?", KB_ID));
        assertEquals(2, count("SELECT COUNT(*) FROM kb_chat_message WHERE session_id IN "
                + "(SELECT id FROM kb_chat_session WHERE kb_id = ?)", KB_ID));

        kbService.delete(KB_ID);

        assertEquals(0, count("SELECT COUNT(*) FROM kb_chat_session WHERE kb_id = ?", KB_ID));
        assertEquals(0, count("SELECT COUNT(*) FROM kb_chat_message WHERE session_id IN (?, ?)", SESSION_ID, SESSION_ID + 1));
        assertEquals(1, count("SELECT COUNT(*) FROM kb_knowledge_base WHERE id = ? AND deleted = 1", KB_ID));
    }

    private int count(String sql, Object... args) {
        Integer n = jdbc.queryForObject(sql, Integer.class, args);
        return n == null ? 0 : n;
    }
}
