package com.personal.assistant.module.auth.dto;

import jakarta.validation.constraints.NotBlank;

public record LoginRequest(
        @NotBlank(message = "用户名不能为空") String username,
        @NotBlank(message = "密码不能为空") String password,
        @jakarta.validation.constraints.Size(max=40) String code
) {
}
