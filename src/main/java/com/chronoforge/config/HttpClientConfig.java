package com.chronoforge.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Duration;

@Configuration
public class HttpClientConfig {

    /**
     * RestClient for job callback HTTP calls.
     * <p>
     * connectTimeout: 5s — if a service can't accept a TCP connection in 5s, it's down.
     * readTimeout: 30s  — matches lease-duration-seconds. Jobs that take longer
     * will have their lease expire and be recovered by the watchdog.
     */
    @Bean
    public RestClient callbackRestClient() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout((int) Duration.ofSeconds(5).toMillis());
        factory.setReadTimeout((int) Duration.ofSeconds(30).toMillis());

        return RestClient.builder()
                .requestFactory(factory)
                .defaultHeader("Content-Type", "application/json")
                .defaultHeader("User-Agent", "ChronoForge-Scheduler/1.0")
                .build();
    }
}
