package com.example.docsportal.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record UpdateProfileRequest(
        @JsonProperty("username")
        @Size(min = 3, max = 50, message = "username phải từ 3 đến 50 ký tự")
        @Pattern(regexp = "^[a-zA-Z0-9._-]+$", message = "username chỉ được chứa chữ, số, dấu chấm, gạch dưới hoặc gạch ngang")
        String username,

        @JsonProperty("email")
        @Email(message = "email không đúng định dạng")
        @Size(max = 100, message = "email tối đa 100 ký tự")
        String email,

        @JsonProperty("password")
        @Size(min = 8, max = 72, message = "password mới phải từ 8 đến 72 ký tự")
        @Pattern(
                regexp = "^(?=.*[A-Za-z])(?=.*\\d).+$",
                message = "password mới phải chứa ít nhất 1 chữ cái và 1 chữ số"
        )
        String password
) {}