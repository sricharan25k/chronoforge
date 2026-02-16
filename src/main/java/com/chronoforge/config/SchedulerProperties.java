package com.chronoforge.config;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

@Component
@ConfigurationProperties(prefix = "chronoforge.scheduler")
@Validated
@Getter
@Setter
public class SchedulerProperties {

    @Min(500)
    private long pollIntervalMs = 2000;

    @Min(1)
    private int batchSize = 10;

    @Min(10)
    private int leaseDurationSeconds = 30;

    @NotBlank
    private String workerInstanceId = "local-dev";
}
