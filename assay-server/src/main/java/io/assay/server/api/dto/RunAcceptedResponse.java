package io.assay.server.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Response body returned when a run has been queued. */
public record RunAcceptedResponse(
        @JsonProperty("run_id") String runId,
        @JsonProperty("job_id") String jobId,
        String status,
        @JsonProperty("status_url") String statusUrl) {
}
