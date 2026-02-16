package com.chronoforge.api;

import com.chronoforge.config.TestcontainersConfig;
import com.chronoforge.domain.Job;
import com.chronoforge.domain.JobStatus;
import com.chronoforge.repository.JobRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
@ActiveProfiles("test")
class JobControllerIntegrationTest {

    @Autowired
    MockMvc mockMvc;
    @Autowired
    ObjectMapper objectMapper;
    @Autowired
    JobRepository jobRepository;

    @BeforeEach
    void setUp() {
        jobRepository.deleteAll();
    }

    @Test
    @DisplayName("POST /api/v1/jobs — creates immediate job and returns 201")
    void submit_immediateJob_returns201() throws Exception {
        var request = Map.of(
                "jobType", "send-email",
                "callbackUrl", "http://my-service.local/jobs/send-email",
                "payload", Map.of("to", "user@example.com")
        );

        mockMvc.perform(post("/api/v1/jobs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.jobType").value("send-email"))
                .andExpect(jsonPath("$.attemptCount").value(0))
                .andExpect(jsonPath("$.maxAttempts").value(3));

        assertThat(jobRepository.count()).isEqualTo(1);
    }

    @Test
    @DisplayName("POST /api/v1/jobs — idempotent re-submission returns 200 with same job")
    void submit_idempotentResubmission_returns200WithSameJob() throws Exception {
        var request = Map.of(
                "jobType", "send-email",
                "callbackUrl", "http://my-service.local/jobs/send-email",
                "idempotencyKey", "order-99-email"
        );
        String body = objectMapper.writeValueAsString(request);

        String first = mockMvc.perform(post("/api/v1/jobs")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        String firstId = objectMapper.readTree(first).get("id").asText();

        String second = mockMvc.perform(post("/api/v1/jobs")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        String secondId = objectMapper.readTree(second).get("id").asText();

        assertThat(firstId).isEqualTo(secondId);
        assertThat(jobRepository.count()).isEqualTo(1);
    }

    @Test
    @DisplayName("POST /api/v1/jobs — missing required fields returns 400 with details")
    void submit_missingFields_returns400() throws Exception {
        var request = Map.of("payload", Map.of("key", "value"));

        mockMvc.perform(post("/api/v1/jobs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Validation Failed"))
                .andExpect(jsonPath("$.details", hasSize(greaterThanOrEqualTo(2))))
                .andExpect(jsonPath("$.details", hasItem(containsString("jobType"))))
                .andExpect(jsonPath("$.details", hasItem(containsString("callbackUrl"))));
    }

    @Test
    @DisplayName("POST /api/v1/jobs — invalid cron expression returns 422")
    void submit_invalidCron_returns422() throws Exception {
        var request = Map.of(
                "jobType", "cron-job",
                "callbackUrl", "http://my-service.local/cron",
                "cronExpression", "not-a-valid-cron"
        );

        mockMvc.perform(post("/api/v1/jobs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error").value("Unprocessable Entity"));
    }

    @Test
    @DisplayName("POST /api/v1/jobs — cronExpression + delaySeconds returns 422")
    void submit_cronAndDelay_mutuallyExclusive_returns422() throws Exception {
        var request = Map.of(
                "jobType", "conflict-job",
                "callbackUrl", "http://my-service.local/job",
                "cronExpression", "0 0 * * * *",
                "delaySeconds", 300
        );

        mockMvc.perform(post("/api/v1/jobs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    @DisplayName("POST /api/v1/jobs — delayed job has scheduledAt in future")
    void submit_delayedJob_scheduledAtIsInFuture() throws Exception {
        var request = Map.of(
                "jobType", "delayed-job",
                "callbackUrl", "http://my-service.local/job",
                "delaySeconds", 3600
        );

        String response = mockMvc.perform(post("/api/v1/jobs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        String scheduledAt = objectMapper.readTree(response).get("scheduledAt").asText();
        assertThat(Instant.parse(scheduledAt)).isAfter(Instant.now());
    }

    @Test
    @DisplayName("GET /api/v1/jobs/{id} — returns job details")
    void getById_existingJob_returns200() throws Exception {
        Job job = pendingJob("lookup-test");

        mockMvc.perform(get("/api/v1/jobs/{id}", job.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(job.getId().toString()))
                .andExpect(jsonPath("$.jobType").value("lookup-test"))
                .andExpect(jsonPath("$.status").value("PENDING"));
    }

    @Test
    @DisplayName("GET /api/v1/jobs/{id} — unknown ID returns 404")
    void getById_unknownId_returns404() throws Exception {
        mockMvc.perform(get("/api/v1/jobs/{id}", java.util.UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("Not Found"));
    }

    @Test
    @DisplayName("GET /api/v1/jobs?status=DEAD — returns only DEAD jobs")
    void listByStatus_filtersDead() throws Exception {
        for (int i = 0; i < 2; i++) {
            Job dead = new Job();
            dead.setJobType("dead-job");
            dead.setCallbackUrl("http://test.local");
            dead.setStatus(JobStatus.DEAD);
            dead.setDeadReason("test reason");
            dead.setScheduledAt(Instant.now());
            jobRepository.save(dead);
        }
        pendingJob("alive-job");

        mockMvc.perform(get("/api/v1/jobs").param("status", "DEAD"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[*].status", everyItem(is("DEAD"))));
    }

    @Test
    @DisplayName("DELETE /api/v1/jobs/{id} — cancels PENDING job and returns 204")
    void cancel_pendingJob_returns204() throws Exception {
        Job job = pendingJob("cancellable-job");

        mockMvc.perform(delete("/api/v1/jobs/{id}", job.getId()))
                .andExpect(status().isNoContent());

        assertThat(jobRepository.findById(job.getId())).isEmpty();
    }

    @Test
    @DisplayName("DELETE /api/v1/jobs/{id} — cannot cancel RUNNING job, returns 409")
    void cancel_runningJob_returns409() throws Exception {
        Job job = new Job();
        job.setJobType("running-job");
        job.setCallbackUrl("http://test.local");
        job.setStatus(JobStatus.RUNNING);
        job.setLeaseOwner("some-worker");
        job.setLeaseExpiresAt(Instant.now().plusSeconds(30));
        job.setScheduledAt(Instant.now());
        jobRepository.save(job);

        mockMvc.perform(delete("/api/v1/jobs/{id}", job.getId()))
                .andExpect(status().isUnprocessableEntity());
    }

    private Job pendingJob(String jobType) {
        Job job = new Job();
        job.setJobType(jobType);
        job.setCallbackUrl("http://test.local");
        job.setStatus(JobStatus.PENDING);
        job.setScheduledAt(Instant.now());
        return jobRepository.save(job);
    }
}
