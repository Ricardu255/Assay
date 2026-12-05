package io.assay.server.api;

import io.assay.execution.QueuedRun;
import io.assay.execution.RunIds;
import io.assay.execution.RunJobs;
import io.assay.execution.RunSpec;
import io.assay.server.api.dto.RunAcceptedResponse;
import io.assay.server.api.dto.RunSubmitRequest;
import io.assay.support.Names;
import java.nio.file.Path;

/** Translates between the HTTP DTOs and the protocol-independent run model. */
public final class RunApiMapper {

    private RunApiMapper() {
    }

    public static RunSpec toSpec(RunSubmitRequest request) {
        String requestedRunId = blank(request.runId()) ? null : request.runId();
        boolean resume = Boolean.TRUE.equals(request.resume());
        String generatedRunId = requestedRunId != null
                ? requestedRunId
                : RunIds.newRunId(Names.safeName(blank(request.suite()) ? "smoke" : request.suite(), "suite"));
        String metricsFile = blank(request.metricsFile())
                ? null
                : Path.of(request.metricsFile()).toAbsolutePath().normalize().toString();
        return new RunSpec(
                request.adapter(),
                request.adapterClass(),
                request.cases(),
                request.suite(),
                request.source(),
                generatedRunId,
                requestedRunId,
                resume,
                request.metricsPreset(),
                metricsFile);
    }

    public static RunAcceptedResponse accepted(QueuedRun queued) {
        return new RunAcceptedResponse(
                queued.runId(),
                queued.jobId(),
                RunJobs.status(queued.status()),
                "/api/runs/" + queued.runId());
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
