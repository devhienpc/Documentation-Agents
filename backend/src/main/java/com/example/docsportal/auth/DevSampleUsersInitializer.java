package com.example.docsportal.auth;

import com.example.docsportal.domain.UserRepository;
import com.example.docsportal.domain.UserRole;
import lombok.Getter;
import lombok.Setter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Component
@Profile("dev")
@Order(1)
@ConfigurationProperties(prefix = "app.dev-seed")
@Getter
@Setter
public class DevSampleUsersInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DevSampleUsersInitializer.class);

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    private boolean enabled = true;
    private List<SampleUserConfig> users = new ArrayList<>();

    public DevSampleUsersInitializer(UserRepository userRepository, PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public List<SampleUserConfig> getUsers() {
        return users;
    }

    public void setUsers(List<SampleUserConfig> users) {
        this.users = users != null ? users : new ArrayList<>();
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!enabled || users.isEmpty()) {
            return;
        }
        for (SampleUserConfig u : users) {
            if (u.username() == null || u.username().isBlank() || u.password() == null || u.password().isBlank()) {
                continue;
            }
            if (userRepository.findByUsernameOrEmail(u.username()).isEmpty()) {
                userRepository.insertUser(
                        u.username().trim(),
                        u.email(),
                        passwordEncoder.encode(u.password()),
                        UserRole.fromValue(u.role()),
                        true
                );
            }
        }
        log.info("Đã khởi tạo tài khoản mẫu cho môi trường dev");
    }

    public record SampleUserConfig(String username, String email, String password, String role) {}
}