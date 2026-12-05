package io.assay.execution;

import io.assay.runner.JobStatus;
import java.util.Objects;

/** The durable identity of a run that has just been queued. */
public record QueuedRun(String runId, String jobId, JobStatus status) {

    public QueuedRun {
        Objects.requireNonNull(runId, "runId");
        Objects.requireNonNull(jobId, "jobId");
        Objects.requireNonNull(status, "status");
    }
}
