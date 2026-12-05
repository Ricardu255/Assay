package io.assay.server.run;

import io.assay.bootstrap.Stores;
import io.assay.execution.JobRunQueue;
import io.assay.execution.RunJobs;
import io.assay.runner.Job;
import io.assay.runner.JobStore;
import io.assay.store.Results;
import io.assay.support.Names;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Reads run state from the results store and the durable queue.
 *
 * <p>Queries intentionally degrade to the other source when one backend is unavailable; the
 * persisted record stays authoritative once it exists.
 */
final class RunQueryService {

    private static final Logger LOGGER = LoggerFactory.getLogger(RunQueryService.class);

    private final String storePath;
    private final JobRunQueue queue;
    private final RunViewAssembler views;

    RunQueryService(String storePath, JobRunQueue queue, RunViewAssembler views) {
        this.storePath = storePath;
        this.queue = queue;
        this.views = views;
    }

    /** Persisted runs plus still-queued or running jobs, newest first. */
    List<Map<String, Object>> list() {
        Map<String, Map<String, Object>> merged = new LinkedHashMap<>();
        try (Results store = Stores.open(storePath)) {
            for (Map<String, Object> run : store.listRuns()) {
                String runId = String.valueOf(run.get("run_id"));
                merged.put(runId, views.decorate(run));
            }
        } catch (UnsupportedOperationException unsupported) {
            // Backends without run listing still expose live queue jobs below.
            LOGGER.debug("run store does not support listing; using queue jobs only", unsupported);
        } catch (RuntimeException failure) {
            // Listing must stay available even when the store is temporarily unavailable.
            LOGGER.warn("cannot list persisted runs; using queue jobs only", failure);
        }
        try {
            for (Job job : queue.jobs(JobStore.DEFAULT_LIST_LIMIT)) {
                String runId = RunJobs.runId(job.payload());
                if (runId == null) {
                    continue;
                }
                Map<String, Object> existing = merged.get(runId);
                if (existing == null || RunViewAssembler.finalizing(existing, job)) {
                    merged.put(runId, views.jobRow(job, runId));
                }
            }
        } catch (RuntimeException failure) {
            // The queue may be unavailable while the store is reachable; persisted runs still list.
            LOGGER.warn("cannot list queued jobs; returning persisted runs only", failure);
        }
        List<Map<String, Object>> result = new ArrayList<>(merged.values());
        result.sort(Comparator.comparing((Map<String, Object> run) -> String.valueOf(
                        run.getOrDefault("started_at", run.getOrDefault("submitted_at", ""))))
                .reversed());
        return result;
    }

    /** A persisted run, or the queue record of a run that has not started yet. */
    Optional<Map<String, Object>> get(String runId) {
        String safe = Names.safeName(runId, "run_id");
        Map<String, Object> persisted = null;
        try (Results store = Stores.open(storePath)) {
            persisted = store.getRun(safe);
        } catch (UnsupportedOperationException unsupported) {
            // Fall through to the queue record.
            LOGGER.debug("run store does not support get; using the queue record", unsupported);
        } catch (RuntimeException failure) {
            // Fall through to the queue record.
            LOGGER.warn("cannot read persisted run {}; using the queue record", safe, failure);
        }
        Job job;
        try {
            job = queue.findJobByRunId(safe).orElse(null);
        } catch (RuntimeException failure) {
            if (persisted == null) {
                throw failure;
            }
            // A stored run remains readable even when the job store is temporarily unavailable.
            LOGGER.warn("cannot read queued job for run {}; using the persisted record", safe, failure);
            job = null;
        }
        if (persisted != null) {
            if (job != null && RunViewAssembler.finalizing(persisted, job)) {
                // The engine finished but the worker has not written run-summary.json yet.
                return Optional.of(views.jobRow(job, safe));
            }
            return Optional.of(views.decorate(persisted));
        }
        return job == null ? Optional.empty() : Optional.of(views.jobRow(job, safe));
    }

    /** The persisted per-case facts of a run; empty while the run has not started writing cases. */
    List<Map<String, Object>> cases(String runId) {
        String safe = Names.safeName(runId, "run_id");
        try (Results store = Stores.open(storePath)) {
            return store.listResults(safe);
        } catch (RuntimeException failure) {
            LOGGER.warn("cannot list cases for run {}", safe, failure);
            return List.of();
        }
    }
}
