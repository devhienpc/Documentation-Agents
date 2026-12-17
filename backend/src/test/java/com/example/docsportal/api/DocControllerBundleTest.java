package com.example.docsportal.api;

import com.example.docsportal.domain.ProjectQueryRepository;
import com.example.docsportal.search.DbDocumentSource;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Kiểm thử endpoint {@code GET /api/docs} trả về gói tài liệu dự án hiện hành cho trang Tài liệu
 * khi người dùng chuyển tab hoặc tải lại trang (không còn bị HTTP 404).
 */
class DocControllerBundleTest {

    @Test
    void getDocsReturnsEmptyBundleWhenNoProjectsAndFullBundleWhenProjectExists() throws Exception {
        String dbName = "doc_bundle_" + UUID.randomUUID().toString().replace("-", "");
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:" + dbName + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "sa",
                ""
        );
        ds.setDriverClassName("org.h2.Driver");

        JdbcTemplate jdbc = new JdbcTemplate(ds);
        NamedParameterJdbcTemplate namedJdbc = new NamedParameterJdbcTemplate(ds);

        jdbc.execute("""
                CREATE TABLE projects (
                    id BIGINT AUTO_INCREMENT PRIMARY KEY,
                    repo_url VARCHAR(512) NOT NULL UNIQUE,
                    name VARCHAR(255) NOT NULL,
                    display_name VARCHAR(255) NULL,
                    branch VARCHAR(255) NOT NULL DEFAULT 'main',
                    latest_commit_sha VARCHAR(64),
                    last_job_id VARCHAR(128),
                    status VARCHAR(32) NOT NULL DEFAULT 'ready',
                    last_analyzed_at TIMESTAMP NULL DEFAULT NULL,
                    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
                )
                """);
        jdbc.execute("""
                CREATE TABLE documents (
                    id BIGINT AUTO_INCREMENT PRIMARY KEY,
                    project_id BIGINT NOT NULL,
                    doc_id VARCHAR(128) NOT NULL,
                    title VARCHAR(512) NOT NULL,
                    path VARCHAR(512) NOT NULL,
                    markdown LONGTEXT,
                    mermaid_diagram TEXT,
                    source_node_ids JSON,
                    is_stale TINYINT(1) NOT NULL DEFAULT 0,
                    stale_reason TEXT NULL,
                    source_commit_sha VARCHAR(40) NULL,
                    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    UNIQUE (project_id, doc_id)
                )
                """);
        jdbc.execute("""
                CREATE TABLE doc_specs (
                    id BIGINT AUTO_INCREMENT PRIMARY KEY,
                    document_id BIGINT NOT NULL,
                    spec_key VARCHAR(255) NOT NULL,
                    spec_value TEXT NOT NULL
                )
                """);
        jdbc.execute("""
                CREATE TABLE code_map_nodes (
                    id BIGINT AUTO_INCREMENT PRIMARY KEY,
                    project_id BIGINT NOT NULL,
                    node_id VARCHAR(128) NOT NULL,
                    name VARCHAR(255) NOT NULL,
                    file_path VARCHAR(512) NOT NULL,
                    start_line INT NOT NULL,
                    end_line INT NOT NULL,
                    UNIQUE (project_id, node_id)
                )
                """);
        jdbc.execute("""
                CREATE TABLE node_calls (
                    id BIGINT AUTO_INCREMENT PRIMARY KEY,
                    project_id BIGINT NOT NULL,
                    caller_pk BIGINT NULL,
                    caller_node_id VARCHAR(128) NOT NULL,
                    callee_node_id VARCHAR(128) NOT NULL,
                    callee_pk BIGINT NULL,
                    analysis_status VARCHAR(32) NOT NULL DEFAULT 'analyzed'
                )
                """);

        ObjectMapper mapper = new ObjectMapper();
        ProjectQueryRepository queryRepo = new ProjectQueryRepository(jdbc);
        DbDocumentSource dbSource = new DbDocumentSource(namedJdbc, mapper);
        DocController controller = new DocController(queryRepo, dbSource, mapper);
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(controller).build();

        // 1) Khi DB chưa có dự án: trả 200 OK kèm danh sách rỗng, không trả 404
        mockMvc.perform(get("/api/docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("empty"))
                .andExpect(jsonPath("$.documents").isEmpty());

        // 2) Khi DB đã có dự án được phân tích: trả 200 OK kèm đầy đủ documents + code_map
        jdbc.update("INSERT INTO projects (id, repo_url, name, latest_commit_sha, last_job_id, status) VALUES (2, 'https://github.com/example/todo.git', 'todo', 'sha-todo-999', 'job-999', 'ready')");
        jdbc.update("INSERT INTO documents (id, project_id, doc_id, title, path, markdown, source_node_ids) VALUES (20, 2, 'doc_overview', 'Overview', 'overview.md', '# Overview', CAST('[\"fn_main\"]' AS JSON))");
        jdbc.update("INSERT INTO doc_specs (document_id, spec_key, spec_value) VALUES (20, 'Kiến trúc', 'REST + React')");
        jdbc.update("INSERT INTO code_map_nodes (id, project_id, node_id, name, file_path, start_line, end_line) VALUES (200, 2, 'fn_main', 'startServer', 'server/index.js', 10, 35)");

        mockMvc.perform(get("/api/docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.project_id").value(2))
                .andExpect(jsonPath("$.status").value("done"))
                .andExpect(jsonPath("$.commit_sha").value("sha-todo-999"))
                .andExpect(jsonPath("$.documents[0].doc_id").value("doc_overview"))
                .andExpect(jsonPath("$.documents[0].specs[0].key").value("Kiến trúc"))
                .andExpect(jsonPath("$.code_map[0].node_id").value("fn_main"));
    }
}
