package com.example.docsportal.security;

import com.example.docsportal.ai.ChatAgentService;
import com.example.docsportal.api.RequestIdFilter;
import com.example.docsportal.client.Group21Client;
import com.example.docsportal.domain.UserRepository;
import com.example.docsportal.domain.UserRole;
import com.example.docsportal.dto.UserRecord;
import com.example.docsportal.ingestion.AnalysisJobService;
import com.example.docsportal.ingestion.AnalysisStatus;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.ExpiredJwtException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:authorization_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.flyway.enabled=false",
        "spring.sql.init.mode=always",
        "security.bootstrap-admin.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuthorizationIntegrationTest {

    private static final long PROJECT_ID = 1L;
    private static final String PASSWORD = "AuthorizationTest@123";
    private static final String COMMIT_SHA = "58629bb3d8713716511c1c59263c3f8c86816474";
    private static final String REPO_URL = "https://github.com/test/authorization.git";
    private static final String QUESTION = "How does authentication work?";
    private static final String ANSWER = "Authentication uses JWT.";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private UserRepository users;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtService jwtService;

    @Value("${security.jwt.secret}")
    private String jwtSecret;

    // Mock các dịch vụ bên ngoài để chỉ kiểm thử phân quyền.
    @MockitoBean
    private ChatAgentService chatAgentService;

    @MockitoBean
    private AnalysisJobService analysisJobService;

    // Spring dùng field này để thay thế client khi kiểm tra health lúc khởi động.
    @MockitoBean
    @SuppressWarnings("unused")
    private Group21Client group21Client;

    @BeforeEach
    void stubExternalOperations() throws Exception {
        when(chatAgentService.ask(PROJECT_ID, null, COMMIT_SHA, QUESTION, null))
                .thenReturn(new ChatAgentService.ChatResponse(ANSWER, List.of(), true));

        when(analysisJobService.enqueue(REPO_URL, "authorization", "main"))
                .thenReturn(new AnalysisStatus(PROJECT_ID, "auth-test-job", "queued", "queued",
                        0, null, 0, Instant.now(), null, null, null));
    }

    // Không có token, kể cả giả mạo header role, phải trả 401.
    @Test
    void unauthenticatedRequestsAreRejectedEvenWithRoleHeader() throws Exception {
        chat("/api/chat", null).andExpect(status().isUnauthorized())
                .andExpect(commonError("SESSION_EXPIRED"));
        chat("/api/projects/1/chat", null).andExpect(status().isUnauthorized());
        analyze(null).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/users")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/me")).andExpect(status().isUnauthorized());

        mvc.perform(post("/api/chat")
                        .header("X-User-Role", "ADMIN")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(chatBody()))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(chatAgentService, analysisJobService);
    }

    // Kiểm tra quyền đọc, Chat, phân tích và quản lý user của cả ba vai trò.
    @ParameterizedTest(name = "{0} has the expected permissions")
    @EnumSource(UserRole.class)
    void permissionsMatchRole(UserRole role) throws Exception {
        UserRecord user = createUser(role);
        String token = login(user);

        mvc.perform(authenticated(get("/api/me"), token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value(role.name()));
        mvc.perform(authenticated(get("/api/projects"), token))
                .andExpect(status().isOk());

        if (role == UserRole.VIEWER) {
            chat("/api/chat", token).andExpect(status().isForbidden())
                    .andExpect(commonError("FORBIDDEN"));
            chat("/api/projects/1/chat", token).andExpect(status().isForbidden());
            analyze(token).andExpect(status().isForbidden());
            verifyNoInteractions(chatAgentService, analysisJobService);
        } else {
            assertChatAllowed("/api/chat", token);
            assertChatAllowed("/api/projects/1/chat", token);
            assertAnalysisAllowed(token);
            verify(chatAgentService, times(2)).ask(PROJECT_ID, null, COMMIT_SHA, QUESTION, null);
            verify(analysisJobService).enqueue(REPO_URL, "authorization", "main");
        }

        mvc.perform(authenticated(get("/api/users"), token))
                .andExpect(role == UserRole.ADMIN ? status().isOk() : status().isForbidden());

        if (role != UserRole.ADMIN) {
            // VIEWER và DEV không được tự nâng quyền.
            mvc.perform(authenticated(patch("/api/users/{id}/role", user.id()), token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"role\":\"ADMIN\"}"))
                    .andExpect(status().isForbidden());
            assertEquals(role, users.findById(user.id()).orElseThrow().role());
        }
    }

    // Token hết hạn của mọi vai trò phải trả 401.
    @ParameterizedTest(name = "Expired {0} token is rejected")
    @EnumSource(UserRole.class)
    void expiredTokenIsUnauthorized(UserRole role) throws Exception {
        UserRecord user = createUser(role);
        // Cấp JWT bằng cùng secret với thời hạn đã hết từ 60 giây trước.
        JwtService expiredTokenIssuer = new JwtService(jwtSecret, -60_000L);
        String expiredToken = expiredTokenIssuer.generateToken(user);

        assertThrows(ExpiredJwtException.class, () -> jwtService.parseAndValidate(expiredToken));
        chat("/api/chat", expiredToken).andExpect(status().isUnauthorized())
                .andExpect(commonError("SESSION_EXPIRED"));
        chat("/api/projects/1/chat", expiredToken).andExpect(status().isUnauthorized());
        analyze(expiredToken).andExpect(status().isUnauthorized());
        mvc.perform(authenticated(get("/api/users"), expiredToken))
                .andExpect(status().isUnauthorized());
        mvc.perform(authenticated(get("/api/me"), expiredToken))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(chatAgentService, analysisJobService);
    }

    // Nâng và hạ quyền qua API ADMIN phải có hiệu lực với token cũ.
    @Test
    void roleChangesTakeEffectImmediatelyWithTheOriginalToken() throws Exception {
        UserRecord viewer = createUser(UserRole.VIEWER);
        String viewerToken = login(viewer);
        String adminToken = login(createUser(UserRole.ADMIN));

        chat("/api/chat", viewerToken).andExpect(status().isForbidden());
        analyze(viewerToken).andExpect(status().isForbidden());

        changeRole(adminToken, viewer.id(), UserRole.DEV);
        assertCurrentRole(viewerToken, UserRole.DEV);
        assertChatAllowed("/api/chat", viewerToken);
        assertAnalysisAllowed(viewerToken);
        mvc.perform(authenticated(get("/api/users"), viewerToken))
                .andExpect(status().isForbidden());

        changeRole(adminToken, viewer.id(), UserRole.ADMIN);
        assertCurrentRole(viewerToken, UserRole.ADMIN);
        mvc.perform(authenticated(get("/api/users"), viewerToken))
                .andExpect(status().isOk());

        changeRole(adminToken, viewer.id(), UserRole.VIEWER);
        assertCurrentRole(viewerToken, UserRole.VIEWER);
        chat("/api/chat", viewerToken).andExpect(status().isForbidden());
        analyze(viewerToken).andExpect(status().isForbidden());
        mvc.perform(authenticated(get("/api/users"), viewerToken))
                .andExpect(status().isForbidden());

        // JWT giữ role ban đầu, quyền thực tế lấy từ database.
        assertEquals("VIEWER", jwtService.parseAndValidate(viewerToken).get("role", String.class));
        verify(chatAgentService).ask(PROJECT_ID, null, COMMIT_SHA, QUESTION, null);
        verify(analysisJobService).enqueue(REPO_URL, "authorization", "main");
    }

    // Token DEV/ADMIN đang hợp lệ phải mất quyền ngay khi bị hạ xuống VIEWER.
    @ParameterizedTest(name = "Existing {0} token loses privileges after demotion")
    @EnumSource(value = UserRole.class, names = {"DEV", "ADMIN"})
    void privilegedTokenLosesAccessImmediatelyAfterDemotion(UserRole role) throws Exception {
        UserRecord privilegedUser = createUser(role);
        String originalToken = login(privilegedUser);
        String adminToken = login(createUser(UserRole.ADMIN));

        assertChatAllowed("/api/chat", originalToken);
        assertAnalysisAllowed(originalToken);
        mvc.perform(authenticated(get("/api/users"), originalToken))
                .andExpect(role == UserRole.ADMIN ? status().isOk() : status().isForbidden());

        changeRole(adminToken, privilegedUser.id(), UserRole.VIEWER);

        assertEquals(role.name(), jwtService.parseAndValidate(originalToken).get("role", String.class));
        assertCurrentRole(originalToken, UserRole.VIEWER);
        chat("/api/chat", originalToken).andExpect(status().isForbidden());
        analyze(originalToken).andExpect(status().isForbidden());
        mvc.perform(authenticated(get("/api/users"), originalToken))
                .andExpect(status().isForbidden());

        verify(chatAgentService).ask(PROJECT_ID, null, COMMIT_SHA, QUESTION, null);
        verify(analysisJobService).enqueue(REPO_URL, "authorization", "main");
    }

    private ResultMatcher commonError(String code) {
        return result -> {
            String requestId = result.getResponse().getHeader(RequestIdFilter.HEADER);
            assertNotNull(requestId);
            jsonPath("$.code").value(code).match(result);
            jsonPath("$.message").isNotEmpty().match(result);
            jsonPath("$.request_id").value(requestId).match(result);
            jsonPath("$.status").value(result.getResponse().getStatus()).match(result);
            jsonPath("$.path").value(result.getRequest().getRequestURI()).match(result);
            jsonPath("$.timestamp").isNotEmpty().match(result);
            jsonPath("$.details").isMap().match(result);
            jsonPath("$.trace").doesNotExist().match(result);
        };
    }

    private UserRecord createUser(UserRole role) {
        String username = "auth_" + role.name().toLowerCase(Locale.ROOT) + "_" + UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (username, email, password_hash, role, enabled)
                VALUES (?, ?, ?, ?, TRUE)
                """, username, username + "@example.test", passwordEncoder.encode(PASSWORD), role.name());
        return users.findByUsernameOrEmail(username).orElseThrow();
    }

    private String login(UserRecord user) throws Exception {
        String response = mvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "username", user.username(), "password", PASSWORD))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.role").value(user.role().name()))
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(response).get("token").asText();
    }

    private void changeRole(String adminToken, long userId, UserRole role) throws Exception {
        mvc.perform(authenticated(patch("/api/users/{id}/role", userId), adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("role", role.name()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value(role.name()));
        assertEquals(role, users.findById(userId).orElseThrow().role());
    }

    private void assertCurrentRole(String token, UserRole role) throws Exception {
        mvc.perform(authenticated(get("/api/me"), token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value(role.name()));
    }

    private void assertChatAllowed(String path, String token) throws Exception {
        chat(path, token).andExpect(status().isOk())
                .andExpect(jsonPath("$.answer").value(ANSWER));
    }

    private void assertAnalysisAllowed(String token) throws Exception {
        analyze(token).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("queued"))
                .andExpect(jsonPath("$.job_id").value("auth-test-job"));
    }

    private ResultActions chat(String path, String token) throws Exception {
        return mvc.perform(authenticated(post(path), token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(chatBody()));
    }

    private String chatBody() throws Exception {
        return mapper.writeValueAsString(Map.of(
                "project_id", PROJECT_ID, "question", QUESTION, "commit_sha", COMMIT_SHA));
    }

    private ResultActions analyze(String token) throws Exception {
        return mvc.perform(authenticated(post("/api/projects/analyze"), token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("repo_url", REPO_URL, "branch", "main"))));
    }

    private MockHttpServletRequestBuilder authenticated(MockHttpServletRequestBuilder request, String token) {
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return request;
    }
}
