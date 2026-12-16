package com.example.docsportal.domain;

import com.example.docsportal.dto.UserRecord;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public class UserRepository {

    private final JdbcTemplate jdbcTemplate;

    public UserRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public Optional<UserRecord> findByUsernameOrEmail(String login) {
        if (login == null || login.isBlank()) {
            return Optional.empty();
        }
        String trimmed = login.trim();
        String sql = """
                SELECT id, username, email, password_hash, role, enabled, created_at
                FROM users
                WHERE username = ? OR email = ?
                LIMIT 1
                """;
        try {
            return Optional.ofNullable(jdbcTemplate.queryForObject(sql, this::mapRow, trimmed, trimmed));
        } catch (EmptyResultDataAccessException ex) {
            return Optional.empty();
        }
    }

    public Optional<UserRecord> findById(Long id) {
        if (id == null) {
            return Optional.empty();
        }
        String sql = """
                SELECT id, username, email, password_hash, role, enabled, created_at
                FROM users
                WHERE id = ?
                """;
        try {
            return Optional.ofNullable(jdbcTemplate.queryForObject(sql, this::mapRow, id));
        } catch (EmptyResultDataAccessException ex) {
            return Optional.empty();
        }
    }

    public boolean existsAnyAdmin() {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM users WHERE UPPER(role) = 'ADMIN'",
                Integer.class
        );
        return count != null && count > 0;
    }

    public Long insertUser(String username, String email, String passwordHash, UserRole role, boolean enabled) {
        String sql = """
                INSERT INTO users (username, email, password_hash, role, enabled)
                VALUES (?, ?, ?, ?, ?)
                """;
        jdbcTemplate.update(sql, username, email, passwordHash, role.name(), enabled);
        return jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    public List<UserRecord> findAll() {
        String sql = """
                SELECT id, username, email, password_hash, role, enabled, created_at
                FROM users
                ORDER BY id ASC
                """;
        return jdbcTemplate.query(sql, this::mapRow);
    }

    public void updateRole(Long userId, UserRole role) {
        jdbcTemplate.update(
                "UPDATE users SET role = ?, updated_at = CURRENT_TIMESTAMP WHERE id = ?",
                role.name(),
                userId
        );
    }

    public void updateEnabled(Long userId, boolean enabled) {
        jdbcTemplate.update(
                "UPDATE users SET enabled = ?, updated_at = CURRENT_TIMESTAMP WHERE id = ?",
                enabled,
                userId
        );
    }

    private UserRecord mapRow(ResultSet rs, int rowNum) throws SQLException {
        Timestamp ts = rs.getTimestamp("created_at");
        Instant created = ts != null ? ts.toInstant() : null;
        return new UserRecord(
                rs.getLong("id"),
                rs.getString("username"),
                rs.getString("email"),
                rs.getString("password_hash"),
                UserRole.fromValue(rs.getString("role")),
                rs.getBoolean("enabled"),
                created
        );
    }

    public boolean existsByUsername(String username) {
        if (username == null || username.isBlank()) {
            return false;
        }
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM users WHERE username = ?",
                Integer.class,
                username.trim()
        );
        return count != null && count > 0;
    }

    public boolean existsByEmail(String email) {
        if (email == null || email.isBlank()) {
            return false;
        }
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM users WHERE email = ?",
                Integer.class,
                email.trim()
        );
        return count != null && count > 0;
    }

    public boolean existsByUsernameExcludingId(String username, Long excludeUserId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM users WHERE username = ? AND id <> ?",
                Integer.class,
                username.trim(),
                excludeUserId
        );
        return count != null && count > 0;
    }

    public boolean existsByEmailExcludingId(String email, Long excludeUserId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM users WHERE email = ? AND id <> ?",
                Integer.class,
                email.trim(),
                excludeUserId
        );
        return count != null && count > 0;
    }

    public long countAdmins() {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM users WHERE UPPER(role) = 'ADMIN' AND enabled = TRUE",
                Long.class
        );
        return count != null ? count : 0L;
    }

    public void updateProfile(Long userId, String username, String email) {
        jdbcTemplate.update(
                "UPDATE users SET username = ?, email = ?, updated_at = CURRENT_TIMESTAMP WHERE id = ?",
                username.trim(),
                email.trim(),
                userId
        );
    }

    public void updatePasswordHash(Long userId, String passwordHash) {
        jdbcTemplate.update(
                "UPDATE users SET password_hash = ?, updated_at = CURRENT_TIMESTAMP WHERE id = ?",
                passwordHash,
                userId
        );
    }

    public int deleteById(Long userId) {
        return jdbcTemplate.update("DELETE FROM users WHERE id = ?", userId);
    }
}