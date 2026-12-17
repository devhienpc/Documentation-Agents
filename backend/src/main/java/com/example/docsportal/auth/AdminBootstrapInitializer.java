package com.example.docsportal.auth;

import com.example.docsportal.domain.UserRepository;
import com.example.docsportal.domain.UserRole;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

@Component
@Order(2)
public class AdminBootstrapInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminBootstrapInitializer.class);

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final boolean enabled;
    private final String username;
    private final String email;
    private final String password;

    public AdminBootstrapInitializer(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            @Value("${security.bootstrap-admin.enabled:true}") boolean enabled,
            @Value("${security.bootstrap-admin.username:admin}") String username,
            @Value("${security.bootstrap-admin.email:admin@example.local}") String email,
            @Value("${security.bootstrap-admin.password:}") String password
    ) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.enabled = enabled;
        this.username = username;
        this.email = email;
        this.password = password;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!enabled || userRepository.existsAnyAdmin()) {
            return;
        }
        if (password == null || password.isBlank()) {
            log.warn("Chưa có ADMIN trong DB và chưa cấu hình BOOTSTRAP_ADMIN_PASSWORD");
            return;
        }
        String resolvedUsername = (username != null && !username.isBlank()) ? username.trim() : "admin";
        if (userRepository.findByUsernameOrEmail(resolvedUsername).isEmpty()) {
            userRepository.insertUser(
                    resolvedUsername,
                    email,
                    passwordEncoder.encode(password),
                    UserRole.ADMIN,
                    true
            );
            log.info("Đã khởi tạo tài khoản ADMIN đầu tiên: {}", resolvedUsername);
        }
    }
}