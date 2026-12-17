package com.example.docsportal.api;

import com.example.docsportal.auth.UserManagementService;
import com.example.docsportal.dto.UserRecord;
import com.example.docsportal.domain.UserRepository;
import com.example.docsportal.dto.RegisterUserRequest;
import com.example.docsportal.dto.UpdateProfileRequest;
import com.example.docsportal.dto.UserResponse;
import com.example.docsportal.security.JwtService;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

@RestController
@RequestMapping("/api")
public class AuthController {

    private final UserRepository userRepository;
    private final UserManagementService userManagementService;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    public AuthController(
            UserRepository userRepository,
            UserManagementService userManagementService,
            PasswordEncoder passwordEncoder,
            JwtService jwtService
    ) {
        this.userRepository = userRepository;
        this.userManagementService = userManagementService;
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

    @PostMapping("/auth/register")
    @ResponseStatus(HttpStatus.CREATED)
    public UserResponse register(@Valid @RequestBody RegisterUserRequest request) {
        return userManagementService.register(request);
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
    public UserResponse me(@AuthenticationPrincipal UserRecord currentUser) {
        if (currentUser == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Chưa đăng nhập");
        }
        UserRecord fresh = userRepository.findById(currentUser.id())
                .filter(UserRecord::enabled)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Tài khoản không tồn tại hoặc đã bị khóa"));

        return UserResponse.fromRecord(fresh);
    }

    @PatchMapping("/me")
    public UserResponse updateMe(
            @AuthenticationPrincipal UserRecord currentUser,
            @Valid @RequestBody UpdateProfileRequest request
    ) {
        if (currentUser == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Chưa đăng nhập");
        }
        return userManagementService.updateCurrentUser(currentUser.id(), request);
    }

    @DeleteMapping("/me")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteMe(@AuthenticationPrincipal UserRecord currentUser) {
        if (currentUser == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Chưa đăng nhập");
        }
        userManagementService.deleteCurrentUser(currentUser.id());
    }
}