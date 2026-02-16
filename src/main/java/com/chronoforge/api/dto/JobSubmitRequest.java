package com.chronoforge.api.dto;

import jakarta.validation.constraints.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.validator.constraints.URL;

import java.util.Map;

@Getter
@Setter
@NoArgsConstructor
public class JobSubmitRequest {

    @NotBlank(message = "jobType is required")
    @Size(max = 100, message = "jobType must not exceed 100 characters")
    private String jobType;

    private Map<String, Object> payload;

    @NotBlank(message = "callbackUrl is required")
    @URL(message = "callbackUrl must be a valid URL")
    @Size(max = 2048, message = "callbackUrl must not exceed 2048 characters")
    private String callbackUrl;

    @Size(max = 255, message = "idempotencyKey must not exceed 255 characters")
    private String idempotencyKey;

    @Min(value = 0, message = "delaySeconds must be >= 0")
    @Max(value = 86400 * 30L, message = "delaySeconds must not exceed 30 days")
    private Long delaySeconds;

    @Size(max = 100, message = "cronExpression must not exceed 100 characters")
    private String cronExpression;

    @Min(value = 1, message = "maxAttempts must be >= 1")
    @Max(value = 10, message = "maxAttempts must not exceed 10")
    private Integer maxAttempts = 3;
}
