package com.example.docsportal.api;

import com.example.docsportal.auth.UserManagementService;
import com.example.docsportal.dto.UserRecord;
import com.example.docsportal.dto.AdminCreateUserRequest;
import com.example.docsportal.domain.AdminUpdateUserRequest;
import com.example.docsportal.dto.UpdateUserRoleRequest;
import com.example.docsportal.dto.UpdateUserStatusRequest;
import com.example.docsportal.dto.UserResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@RestController
@RequestMapping("/api/users")
@PreAuthorize("hasRole('ADMIN')")
public class UserAdminController {

    private final UserManagementService userManagementService;

    public UserAdminController(UserManagementService userManagementService) {
        this.userManagementService = userManagementService;
    }

    // Lấy danh sách tất cả người dùng
    @GetMapping
    public List<UserResponse> listUsers() {
        return userManagementService.getAllUsers();
    }

    // Xem chi tiết một người dùng theo ID
    @GetMapping("/{id}")
    public UserResponse getUser(@PathVariable("id") Long id) {
        return userManagementService.getUserById(id);
    }

    // Tạo người dùng mới và gán vai trò
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public UserResponse createUser(@Valid @RequestBody AdminCreateUserRequest request) {
        return userManagementService.createUserByAdmin(request);
    }

    // Cập nhật thông tin, vai trò, mật khẩu hoặc trạng thái của người dùng
    @PutMapping("/{id}")
    public UserResponse updateUser(
            @AuthenticationPrincipal UserRecord admin,
            @PathVariable("id") Long id,
            @Valid @RequestBody AdminUpdateUserRequest request
    ) {
        return userManagementService.updateUserByAdmin(requireAdminId(admin), id, request);
    }

    // Đổi vai trò của người dùng
    @PatchMapping("/{id}/role")
    public UserResponse changeRole(
            @AuthenticationPrincipal UserRecord admin,
            @PathVariable("id") Long id,
            @Valid @RequestBody UpdateUserRoleRequest request
    ) {
        return userManagementService.updateUserRole(requireAdminId(admin), id, request.role());
    }

    // Bật hoặc khóa tài khoản người dùng (enabled)
    @PatchMapping("/{id}/status")
    public UserResponse changeStatus(
            @AuthenticationPrincipal UserRecord admin,
            @PathVariable("id") Long id,
            @Valid @RequestBody UpdateUserStatusRequest request
    ) {
        return userManagementService.updateUserEnabled(requireAdminId(admin), id, request.enabled());
    }

    // Xóa người dùng theo ID
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteUser(
            @AuthenticationPrincipal UserRecord admin,
            @PathVariable("id") Long id
    ) {
        userManagementService.deleteUserByAdmin(requireAdminId(admin), id);
    }

    private Long requireAdminId(UserRecord admin) {
        if (admin == null || admin.id() == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Chưa xác thực ADMIN");
        }
        return admin.id();
    }
}