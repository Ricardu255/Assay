package io.assay.server.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * HTTP request body for submitting an evaluation run.
 *
 * <p>This is a transport DTO only: it carries the wire field names and is translated to a
 * protocol-independent {@link io.assay.execution.RunSpec} by the API mapper.
 */
public record RunSubmitRequest(
        String adapter,
        @JsonProperty("adapter_class") String adapterClass,
        String cases,
        String suite,
        String source,
        @JsonProperty("run_id") String runId,
        Boolean resume,
        @JsonProperty("metrics_preset") String metricsPreset,
        @JsonProperty("metrics_file") String metricsFile) {
}
