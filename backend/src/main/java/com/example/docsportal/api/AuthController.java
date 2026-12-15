package com.example.docsportal.api;

import com.example.docsportal.dto.UserRecord;
import com.example.docsportal.domain.UserRepository;
import com.example.docsportal.security.JwtService;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

@RestController
@RequestMapping("/api")
public class AuthController {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    public AuthController(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService
    ) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
    }

    public record LoginRequest(
            @JsonProperty("username") String username,
            @JsonProperty("email") String email,
            @JsonProperty("password") String password
    ) {
        public String resolvedLogin() {
            if (username != null && !username.isBlank()) return username.trim();
            if (email != null && !email.isBlank()) return email.trim();
            return "";
        }
    }

    @PostMapping("/auth/login")
    public Map<String, Object> login(@RequestBody LoginRequest request) {
        String loginId = request == null ? "" : request.resolvedLogin();
        String password = request == null ? "" : (request.password() != null ? request.password() : "");

        if (loginId.isBlank() || password.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Thiếu thông tin đăng nhập");
        }

        UserRecord user = userRepository.findByUsernameOrEmail(loginId)
                .filter(UserRecord::enabled)
                .filter(u -> passwordEncoder.matches(password, u.passwordHash()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sai tài khoản hoặc mật khẩu"));

        String token = jwtService.generateToken(user);
        return Map.of(
                "token", token,
                "token_type", "Bearer",
                "expires_in_ms", jwtService.getExpirationMs(),
                "user", Map.of(
                        "id", user.id(),
                        "username", user.username(),
                        "email", user.email() != null ? user.email() : "",
                        "role", user.role().name()
                )
        );
    }

    @GetMapping("/me")
    public Map<String, Object> me(@AuthenticationPrincipal UserRecord currentUser) {
        if (currentUser == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Chưa đăng nhập");
        }
        UserRecord fresh = userRepository.findById(currentUser.id())
                .filter(UserRecord::enabled)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Tài khoản không tồn tại hoặc đã bị khóa"));

        return Map.of(
                "id", fresh.id(),
                "username", fresh.username(),
                "email", fresh.email() != null ? fresh.email() : "",
                "role", fresh.role().name(),
                "enabled", fresh.enabled()
        );
    }
}