package com.example.docsportal.api;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.util.Optional;
import java.util.Set;

/**
 * Kiểm tra quyền gọi endpoint Chat (chỉ DEV và ADMIN; VIEWER nhận 403) và lấy {@code user_id} để lưu vào {@code chat_messages}.
 * <p>
 * Tương thích cả 2 giai đoạn:
 * <ul>
 *     <li>Khi đã ghép Spring Security của Vy: đọc {@code Principal} và {@code request.isUserInRole("DEV"|"ADMIN")}, đồng thời tra {@code user_id} từ bảng {@code users}.</li>
 *     <li>Trước khi bật Spring Security (dev/test cục bộ): hỗ trợ kiểm tra qua header {@code X-User-Role} / {@code X-User-Id} / {@code X-Username} để test 403 cho VIEWER mà không làm hỏng giao diện hiện tại.</li>
 * </ul>
 */
@Component
public class ChatAccessGuard {

    public static final Set<String> ALLOWED_ROLES = Set.of("DEV", "ADMIN");
    public static final String USER_HEADER = "X-Username";
    public static final String ROLE_HEADER = "X-User-Role";
    public static final String USER_ID_HEADER = "X-User-Id";

    public record CurrentUser(Long id, String username, String role) {}

    private final JdbcTemplate jdbcTemplate;

    public ChatAccessGuard(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public CurrentUser authorize(HttpServletRequest request) {
        if (request == null) {
            return new CurrentUser(null, "anonymous", "DEV");
        }

        // 1. Luồng chính khi Spring Security đã bật (request có Principal)
        Principal principal = request.getUserPrincipal();
        if (principal != null && principal.getName() != null && !principal.getName().isBlank()) {
            String username = principal.getName().trim();
            boolean isAdmin = request.isUserInRole("ADMIN") || request.isUserInRole("ROLE_ADMIN");
            boolean isDev = request.isUserInRole("DEV") || request.isUserInRole("ROLE_DEV");

            Optional<CurrentUser> dbUser = lookupUserInDb(username);
            if (isAdmin || isDev) {
                return new CurrentUser(
                        dbUser.map(CurrentUser::id).orElse(parseUserIdHeader(request)),
                        username,
                        isAdmin ? "ADMIN" : "DEV"
                );
            }
            if (dbUser.isPresent()) {
                enforceRole(dbUser.get().role());
                return dbUser.get();
            }
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Bạn không có quyền sử dụng chức năng Chat (chỉ DEV và ADMIN)");
        }

        // 2. Luồng tương thích trước khi Vy bật Spring Security: kiểm tra qua header dev/test nếu có gửi
        String roleHeader = request.getHeader(ROLE_HEADER);
        String usernameHeader = request.getHeader(USER_HEADER);
        Long userIdHeader = parseUserIdHeader(request);

        if (roleHeader != null && !roleHeader.isBlank()) {
            String normalizedRole = enforceRole(roleHeader);
            Long resolvedId = userIdHeader;
            if (resolvedId == null && usernameHeader != null && !usernameHeader.isBlank()) {
                resolvedId = lookupUserInDb(usernameHeader.trim()).map(CurrentUser::id).orElse(null);
            }
            return new CurrentUser(resolvedId, usernameHeader != null ? usernameHeader.trim() : "dev", normalizedRole);
        }

        if (usernameHeader != null && !usernameHeader.isBlank()) {
            Optional<CurrentUser> dbUser = lookupUserInDb(usernameHeader.trim());
            if (dbUser.isPresent()) {
                enforceRole(dbUser.get().role());
                return dbUser.get();
            }
            return new CurrentUser(userIdHeader, usernameHeader.trim(), "DEV");
        }

        // Chưa bật Spring Security và không truyền header phân quyền: cho phép chạy cục bộ với user_id = null
        return new CurrentUser(userIdHeader, "local-dev", "DEV");
    }

    private String enforceRole(String rawRole) {
        String role = rawRole == null ? "" : rawRole.trim().toUpperCase();
        if (role.startsWith("ROLE_")) {
            role = role.substring("ROLE_".length());
        }
        if (!ALLOWED_ROLES.contains(role)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Vai trò " + role + " không được phép dùng Chat (chỉ DEV và ADMIN)");
        }
        return role;
    }

    private Long parseUserIdHeader(HttpServletRequest request) {
        String raw = request.getHeader(USER_ID_HEADER);
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    /**
     * Tra cứu bảng {@code users} (do Vy tạo) một cách an toàn:
     * hỗ trợ cả cột {@code username} lẫn {@code email}, không lỗi nếu bảng {@code users} chưa tồn tại.
     */
    Optional<CurrentUser> lookupUserInDb(String identity) {
        if (jdbcTemplate == null || identity == null || identity.isBlank()) {
            return Optional.empty();
        }
        for (String col : new String[]{"username", "email"}) {
            try {
                var rows = jdbcTemplate.query(
                        "SELECT id, " + col + " AS uname, role FROM users WHERE " + col + " = ? LIMIT 1",
                        (rs, n) -> new CurrentUser(rs.getLong("id"), rs.getString("uname"), rs.getString("role")),
                        identity
                );
                if (!rows.isEmpty()) {
                    return Optional.of(rows.get(0));
                }
            } catch (DataAccessException ignored) {
                // Bảng users chưa tồn tại hoặc không có cột này -> thử cột còn lại hoặc bỏ qua an toàn
            }
        }
        return Optional.empty();
    }
}
