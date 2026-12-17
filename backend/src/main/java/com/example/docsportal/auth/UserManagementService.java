package com.example.docsportal.auth;

import com.example.docsportal.domain.UserRepository;
import com.example.docsportal.domain.UserRole;
import com.example.docsportal.dto.*;
import com.example.docsportal.domain.AdminUpdateUserRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@Service
public class UserManagementService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    public UserManagementService(UserRepository userRepository, PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional
    public UserResponse register(RegisterUserRequest request) {
        String username = request.username().trim();
        String email = request.email().trim();

        if (userRepository.existsByUsername(username)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "username đã tồn tại");
        }
        if (userRepository.existsByEmail(email)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "email đã tồn tại");
        }

        Long id = userRepository.insertUser(
                username,
                email,
                passwordEncoder.encode(request.password()),
                UserRole.VIEWER,
                true
        );

        UserRecord created = userRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Không thể tải user vừa tạo"));
        return UserResponse.fromRecord(created);
    }

    @Transactional
    public UserResponse updateCurrentUser(Long currentUserId, UpdateProfileRequest request) {
        UserRecord current = getActiveUserOrThrow(currentUserId);

        String nextUsername = (request.username() != null && !request.username().isBlank())
                ? request.username().trim()
                : current.username();
        String nextEmail = (request.email() != null && !request.email().isBlank())
                ? request.email().trim()
                : current.email();

        if (userRepository.existsByUsernameExcludingId(nextUsername, currentUserId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "username đã được sử dụng");
        }
        if (nextEmail != null && !nextEmail.isBlank() && userRepository.existsByEmailExcludingId(nextEmail, currentUserId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "email đã được sử dụng");
        }

        userRepository.updateProfile(currentUserId, nextUsername, nextEmail);

        if (request.password() != null && !request.password().isBlank()) {
            userRepository.updatePasswordHash(currentUserId, passwordEncoder.encode(request.password()));
        }

        UserRecord updated = userRepository.findById(currentUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy tài khoản"));
        return UserResponse.fromRecord(updated);
    }

    @Transactional
    public void deleteCurrentUser(Long currentUserId) {
        UserRecord current = getActiveUserOrThrow(currentUserId);
        if (current.role() == UserRole.ADMIN && userRepository.countAdmins() <= 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Không thể tự xóa tài khoản ADMIN hoạt động cuối cùng");
        }
        int deleted = userRepository.deleteById(currentUserId);
        if (deleted == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy tài khoản");
        }
    }

    public List<UserResponse> getAllUsers() {
        return userRepository.findAll().stream()
                .map(UserResponse::fromRecord)
                .toList();
    }

    public UserResponse getUserById(Long targetUserId) {
        UserRecord user = userRepository.findById(targetUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy user id=" + targetUserId));
        return UserResponse.fromRecord(user);
    }

    @Transactional
    public UserResponse createUserByAdmin(AdminCreateUserRequest request) {
        String username = request.username().trim();
        String email = request.email().trim();

        if (userRepository.existsByUsername(username)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "username đã tồn tại");
        }
        if (userRepository.existsByEmail(email)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "email đã tồn tại");
        }

        UserRole role = (request.role() != null && !request.role().isBlank())
                ? parseRoleOrBadRequest(request.role())
                : UserRole.VIEWER;
        boolean enabled = request.enabled() == null || request.enabled();

        Long id = userRepository.insertUser(
                username,
                email,
                passwordEncoder.encode(request.password()),
                role,
                enabled
        );

        UserRecord created = userRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Không thể tải user vừa tạo"));
        return UserResponse.fromRecord(created);
    }

    @Transactional
    public UserResponse updateUserByAdmin(Long adminId, Long targetUserId, AdminUpdateUserRequest request) {
        UserRecord target = userRepository.findById(targetUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy user id=" + targetUserId));

        String nextUsername = (request.username() != null && !request.username().isBlank())
                ? request.username().trim()
                : target.username();
        String nextEmail = (request.email() != null && !request.email().isBlank())
                ? request.email().trim()
                : target.email();
        UserRole nextRole = (request.role() != null && !request.role().isBlank())
                ? parseRoleOrBadRequest(request.role())
                : target.role();
        boolean nextEnabled = request.enabled() != null ? request.enabled() : target.enabled();

        if (adminId.equals(targetUserId) && !nextEnabled) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Không thể tự khóa tài khoản ADMIN đang đăng nhập");
        }
        if (target.role() == UserRole.ADMIN && target.enabled()
                && (nextRole != UserRole.ADMIN || !nextEnabled)
                && userRepository.countAdmins() <= 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Hệ thống phải giữ ít nhất một tài khoản ADMIN đang hoạt động");
        }
        if (userRepository.existsByUsernameExcludingId(nextUsername, targetUserId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "username đã được sử dụng");
        }
        if (nextEmail != null && !nextEmail.isBlank() && userRepository.existsByEmailExcludingId(nextEmail, targetUserId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "email đã được sử dụng");
        }

        userRepository.updateProfile(targetUserId, nextUsername, nextEmail);
        userRepository.updateRole(targetUserId, nextRole);
        userRepository.updateEnabled(targetUserId, nextEnabled);

        if (request.password() != null && !request.password().isBlank()) {
            userRepository.updatePasswordHash(targetUserId, passwordEncoder.encode(request.password()));
        }

        UserRecord updated = userRepository.findById(targetUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy user id=" + targetUserId));
        return UserResponse.fromRecord(updated);
    }

    @Transactional
    public UserResponse updateUserRole(Long adminId, Long targetUserId, String rawRole) {
        UserRecord target = userRepository.findById(targetUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy user id=" + targetUserId));
        UserRole nextRole = parseRoleOrBadRequest(rawRole);

        if (target.role() == UserRole.ADMIN && target.enabled()
                && nextRole != UserRole.ADMIN
                && userRepository.countAdmins() <= 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Không thể hạ quyền tài khoản ADMIN hoạt động cuối cùng");
        }

        userRepository.updateRole(targetUserId, nextRole);
        UserRecord updated = userRepository.findById(targetUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy user id=" + targetUserId));
        return UserResponse.fromRecord(updated);
    }

    @Transactional
    public UserResponse updateUserEnabled(Long adminId, Long targetUserId, boolean enabled) {
        UserRecord target = userRepository.findById(targetUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy user id=" + targetUserId));

        if (adminId.equals(targetUserId) && !enabled) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Không thể tự khóa tài khoản ADMIN đang đăng nhập");
        }
        if (target.role() == UserRole.ADMIN && target.enabled() && !enabled && userRepository.countAdmins() <= 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Không thể khóa tài khoản ADMIN hoạt động cuối cùng");
        }

        userRepository.updateEnabled(targetUserId, enabled);
        UserRecord updated = userRepository.findById(targetUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy user id=" + targetUserId));
        return UserResponse.fromRecord(updated);
    }

    @Transactional
    public void deleteUserByAdmin(Long adminId, Long targetUserId) {
        if (adminId.equals(targetUserId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Không thể tự xóa chính tài khoản ADMIN đang đăng nhập qua API quản trị");
        }
        UserRecord target = userRepository.findById(targetUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy user id=" + targetUserId));

        if (target.role() == UserRole.ADMIN && target.enabled() && userRepository.countAdmins() <= 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Không thể xóa tài khoản ADMIN hoạt động cuối cùng");
        }

        userRepository.deleteById(targetUserId);
    }

    private UserRecord getActiveUserOrThrow(Long userId) {
        if (userId == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Chưa đăng nhập");
        }
        return userRepository.findById(userId)
                .filter(UserRecord::enabled)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Tài khoản không tồn tại hoặc đã bị khóa"));
    }

    private UserRole parseRoleOrBadRequest(String rawRole) {
        try {
            return UserRole.fromValue(rawRole);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Role chỉ chấp nhận VIEWER, DEV hoặc ADMIN");
        }
    }
}