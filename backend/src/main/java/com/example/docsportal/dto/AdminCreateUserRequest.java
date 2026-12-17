package com.example.docsportal.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record AdminCreateUserRequest(
        @JsonProperty("username")
        @NotBlank(message = "username không được để trống")
        @Size(min = 3, max = 50, message = "username phải từ 3 đến 50 ký tự")
        @Pattern(regexp = "^[a-zA-Z0-9._-]+$", message = "username không được chứa ký tự đặc biệt")
        String username,

        @JsonProperty("email")
        @NotBlank(message = "email không được để trống")
        @Email(message = "email không đúng định dạng")
        @Size(max = 100, message = "email tối đa 100 ký tự")
        String email,

        @JsonProperty("password")
        @NotBlank(message = "password không được để trống")
        @Size(min = 8, max = 72, message = "password phải từ 8 đến 72 ký tự")
        @Pattern(
                regexp = "^(?=.*[A-Za-z])(?=.*\\d).+$",
                message = "password phải chứa ít nhất 1 chữ cái và 1 chữ số"
        )
        String password,

        @JsonProperty("role")
        String role,

        @JsonProperty("enabled")
        Boolean enabled
) {}