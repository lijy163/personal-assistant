package com.personal.assistant.module.reminder.controller;

import com.personal.assistant.common.response.ApiResponse;
import com.personal.assistant.common.security.*;
import com.personal.assistant.module.reminder.service.WeatherDelivery;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.LocalDate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
public class WeatherController {
    private final WeatherDelivery delivery;
    public WeatherController(WeatherDelivery delivery) { this.delivery = delivery; }

    public record Report(@NotNull LocalDate date, @NotBlank @Size(max=4000) String content) {}

    @PostMapping(PatAuthenticationFilter.SEND_PATH)
    @PreAuthorize("hasAuthority('notification:send')")
    public ApiResponse<String> send(@Valid @RequestBody Report report) {
        return ApiResponse.success(delivery.deliver(SecurityContextHelper.currentUserId(),
                report.date(), "CODEX", report.content()));
    }
}
