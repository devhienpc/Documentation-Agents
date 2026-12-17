package com.example.docsportal.domain;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ChatMessageRepository {

    private final JdbcTemplate jdbcTemplate;

    public ChatMessageRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public void save(long projectId, Long userId, String sessionId, String role, String content,
                     String citationsJson, String warning, String promptVersion, String model,
                     Integer toolCallsCount) {
        jdbcTemplate.update(
                """
                INSERT INTO chat_messages
                    (project_id, user_id, session_id, role, content, citations, warning,
                     prompt_version, model, tool_calls_count)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                projectId, userId, sessionId, role, content, citationsJson, warning,
                promptVersion, model, toolCallsCount
        );
    }
}
