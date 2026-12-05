package io.assay.server.run;

import io.assay.execution.RunJobs;
import io.assay.json.Json;
import io.assay.runner.Job;
import io.assay.runner.JobStatus;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Shapes persisted run records and queue jobs into the maps exposed by the HTTP API.
 *
 * <p>Keeping the field whitelist and artifact paths here stops storage/queue schemas from leaking
 * into the controller and makes the response surface reviewable in one place.
 */
final class RunViewAssembler {

    private static final List<String> SUMMARY_KEYS = List.of(
            "status",
            "case_count",
            "requested_case_count",
            "skipped_case_count",
            "hard_failures",
            "soft_warnings",
            "budget",
            "retry_policy",
            "circuit_breaker",
            "metric_stats");

    private final String outputDir;

    RunViewAssembler(String outputDir) {
        this.outputDir = outputDir;
    }

    Map<String, Object> decorate(Map<String, Object> run) {
        Map<String, Object> row = new LinkedHashMap<>(run);
        Object rawRunId = run.get("run_id");
        if (rawRunId != null) {
            Path reports = Path.of(outputDir).resolve(String.valueOf(rawRunId));
            Path report = reports.resolve("report.md");
            if (Files.isRegularFile(report)) {
                row.put("report_dir", reports.toString());
                row.put("report_path", report.toString());
            }
            mergeSummary(row, reports.resolve("run-summary.json"));
        }
        return row;
    }

    Map<String, Object> jobRow(Job job, String runId) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("run_id", runId);
        row.put("job_id", job.id());
        row.put("status", RunJobs.status(job.status()));
        if (job.error() != null) {
            row.put("error", job.error());
        }
        row.put("attempts", job.attempts());
        row.put("max_attempts", job.maxAttempts());
        if (job.createdAt() != null) {
            row.put("submitted_at", job.createdAt().toString());
        }
        if (job.startedAt() != null) {
            row.put("started_at", job.startedAt().toString());
        }
        if (job.finishedAt() != null) {
            row.put("finished_at", job.finishedAt().toString());
        }
        return Collections.unmodifiableMap(row);
    }

    /** True while a run record is terminal but its queue worker is still finalizing the summary. */
    static boolean finalizing(Map<String, Object> run, Job job) {
        if (job.status() != JobStatus.RUNNING) {
            return false;
        }
        Object status = run.get("status");
        return status != null && (status.equals("passed") || status.equals("failed")
                || status.equals("budget_exhausted") || status.equals("cancelled"));
    }

    private static void mergeSummary(Map<String, Object> row, Path summaryFile) {
        if (!Files.isRegularFile(summaryFile)) {
            return;
        }
        try {
            Map<String, Object> summary = Json.parseObject(Files.readString(summaryFile));
            for (String key : SUMMARY_KEYS) {
                if (summary.containsKey(key)) {
                    row.put(key, summary.get(key));
                }
            }
        } catch (IOException | RuntimeException failure) {
            // The summary file is optional; the persisted run record remains authoritative.
        }
    }
}
