package com.chronoforge.api;

import com.chronoforge.api.dto.JobSubmitRequest;
import com.chronoforge.api.dto.JobStatusResponse;
import com.chronoforge.domain.Job;
import com.chronoforge.domain.JobStatus;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@Slf4j
@RestController
@RequestMapping("/api/v1/jobs")
@RequiredArgsConstructor
public class JobController {

    private final JobService jobService;

    /**
     * POST /api/v1/jobs
     * Submit a new job (immediate, delayed, or cron).
     * <p>
     * 201 Created    — new job
     * 200 OK         — idempotent re-submission (same job returned)
     * 400 Bad Request — validation failure
     * 409 Conflict   — race-condition duplicate idempotency key
     * 422 Unprocessable — invalid cron / mutual exclusivity
     */
    @PostMapping
    public ResponseEntity<JobStatusResponse> submit(@Valid @RequestBody JobSubmitRequest request) {
        boolean isResubmission = request.getIdempotencyKey() != null
                && jobService.existsByIdempotencyKey(request.getIdempotencyKey());

        Job job = jobService.submit(request);

        HttpStatus status = isResubmission ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(JobStatusResponse.from(job));
    }

    /**
     * GET /api/v1/jobs/{id}
     * Retrieve a job by UUID.
     */
    @GetMapping("/{id}")
    public ResponseEntity<JobStatusResponse> getById(@PathVariable UUID id) {
        return ResponseEntity.ok(JobStatusResponse.from(jobService.getById(id)));
    }

    /**
     * GET /api/v1/jobs?status=PENDING
     * List jobs filtered by status. Omit status param for all jobs.
     */
    @GetMapping
    public ResponseEntity<List<JobStatusResponse>> list(
            @RequestParam(required = false) JobStatus status) {

        List<Job> jobs = status != null
                ? jobService.getByStatus(status)
                : jobService.getAll();

        return ResponseEntity.ok(jobs.stream().map(JobStatusResponse::from).toList());
    }

    /**
     * DELETE /api/v1/jobs/{id}
     * Cancel a PENDING job.
     * Returns 204 No Content on success, 409 if job is not PENDING.
     */
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> cancel(@PathVariable UUID id) {
        jobService.cancel(id);
        return ResponseEntity.noContent().build();
    }
}
