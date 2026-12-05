package io.assay.server.run;

import io.assay.bootstrap.Stores;
import io.assay.execution.JobRunQueue;
import io.assay.execution.QueuedRun;
import io.assay.execution.RunOptions;
import io.assay.execution.RunSpec;
import io.assay.execution.SuiteRunner;
import io.assay.runner.JobStore;
import io.assay.runner.RetryPolicy;
import io.assay.server.config.AssayServerProperties;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Service;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Owns this instance's queue workers and submits protocol-independent run specs.
 *
 * <p>Reads are delegated to {@link RunQueryService}; the HTTP layer translates DTOs to
 * {@link RunSpec} before calling {@link #start(RunSpec, String)}.
 */
@Service
public class RunService {

    private final JobStore jobs;
    private final JobRunQueue queue;
    private final RunQueryService queries;

    public RunService(AssayServerProperties properties) {
        String storePath = text(properties.getStore(), ".assay/store");
        String outputDir = text(properties.getOutput(), ".assay/runs");
        this.jobs = Stores.openJobs(storePath, RetryPolicy.defaults());
        RunViewAssembler views = new RunViewAssembler(Path.of(outputDir));
        RunOptions options = new RunOptions(
                properties.getWorkers(),
                properties.getRetries(),
                properties.getTimeoutSeconds(),
                properties.isCollectFewShot());
        this.queue = new JobRunQueue(
                jobs,
                () -> Stores.open(storePath),
                new SuiteRunner(),
                options,
                Path.of(outputDir),
                properties.getWorkerThreads(),
                Duration.ofSeconds(properties.getJobLeaseSeconds()),
                properties.getPollMillis(),
                properties.getJobMaxAttempts());
        this.queries = new RunQueryService(storePath, queue, views);
    }

    /** Starts this instance's share of the durable queue workers. */
    @PostConstruct
    void startWorkers() {
        queue.start();
    }

    /**
     * Queues a validated, protocol-independent run spec.
     *
     * @param idempotencyKey optional client retry key; the same key and spec return the same job
     */
    public QueuedRun start(RunSpec spec, String idempotencyKey) {
        return queue.submit(spec, idempotencyKey);
    }

    /** Persisted runs plus still-queued or running jobs, newest first. */
    public List<Map<String, Object>> list() {
        return queries.list();
    }

    /** A persisted run, or the queue record of a run that has not started yet. */
    public Optional<Map<String, Object>> get(String runId) {
        return queries.get(runId);
    }

    /** The persisted per-case facts of a run; empty while the run has not started writing cases. */
    public List<Map<String, Object>> cases(String runId) {
        return queries.cases(runId);
    }

    /** Stops this instance's workers and releases the job store on application shutdown. */
    @PreDestroy
    void shutdown() {
        queue.close();
        jobs.close();
    }

    private static String text(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }
}
