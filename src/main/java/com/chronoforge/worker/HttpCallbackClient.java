package com.chronoforge.worker;

import com.chronoforge.domain.Job;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.util.Map;

@Slf4j
@Component
@RequiredArgsConstructor
public class HttpCallbackClient {

    private final RestClient callbackRestClient;

    /**
     * POSTs the job payload to its callback URL.
     * Any non-2xx or network failure throws CallbackException.
     * <p>
     * The callback service receives the jobId and should use it
     * as an idempotency key — ChronoForge guarantees at-least-once delivery.
     */
    public void invoke(Job job) {
        String url = job.getCallbackUrl();
        Map<String, Object> payload = buildCallbackPayload(job);

        log.info("Invoking callback [id={}, url={}, attempt={}/{}]",
                job.getId(), url, job.getAttemptCount(), job.getMaxAttempts());

        try {
            callbackRestClient
                    .post()
                    .uri(url)
                    .body(payload)
                    .retrieve()
                    .toBodilessEntity();

            log.info("Callback succeeded [id={}, url={}]", job.getId(), url);

        } catch (HttpClientErrorException e) {
            String detail = String.format("HTTP %d: %s",
                    e.getStatusCode().value(), e.getResponseBodyAsString());
            log.warn("Callback client error [id={}, url={}]: {}", job.getId(), url, detail);
            throw new CallbackException(detail, e);

        } catch (HttpServerErrorException e) {
            String detail = String.format("HTTP %d: %s",
                    e.getStatusCode().value(), e.getResponseBodyAsString());
            log.warn("Callback server error [id={}, url={}]: {}", job.getId(), url, detail);
            throw new CallbackException(detail, e);

        } catch (ResourceAccessException e) {
            String detail = String.format("Network error: %s", e.getMessage());
            log.warn("Callback network error [id={}, url={}]: {}", job.getId(), url, detail);
            throw new CallbackException(detail, e);
        }
    }

    private Map<String, Object> buildCallbackPayload(Job job) {
        return Map.of(
                "jobId", job.getId().toString(),
                "jobType", job.getJobType(),
                "payload", job.getPayload() != null ? job.getPayload() : Map.of(),
                "attemptCount", job.getAttemptCount(),
                "scheduledAt", job.getScheduledAt().toString()
        );
    }

    public static class CallbackException extends RuntimeException {
        public CallbackException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
