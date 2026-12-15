package io.assay.store;

import io.assay.model.CaseResult;
import io.assay.model.CheckResult;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BiFunction;

/**
 * The persistence surface the evaluation, evolution, and CLI layers depend on.
 *
 * <p>Everything downstream only needs these methods, so a different backend — a JDBC store, an object
 * store, an in-memory double used by tests — can be dropped in without touching the engine. {@link
 * ResultStore} is the default implementation.
 */
public interface Results extends AutoCloseable {

    /** A held run lock; closing it releases the lock and its underlying resource. */
    interface RunLock extends AutoCloseable {
        @Override
        void close();
    }

    /** Holds the run's cross-process lock for the duration of a suite execution. */
    RunLock lockRun(String runId);

    void startRun(String runId, String adapter, String suite, String source, Map<String, Object> metadata);

    void startRun(
            String runId,
            String adapter,
            String suite,
            String source,
            Map<String, Object> metadata,
            boolean resume,
            Map<String, String> caseManifest);

    void finishRun(String runId, String status);

    boolean hasCase(String runId, String caseId);

    void saveCase(CaseResult result);

    void saveCases(List<CaseResult> results);

    List<Map<String, Object>> listResults(String runId);

    /**
     * Lists the persisted runs, newest first.
     *
     * <p>Backends that cannot enumerate runs keep this default; the server falls back to the runs
     * it started in this process. Implementations should return the same record shape the engine
     * persists: run_id, adapter, suite, source, status, started_at, finished_at, metadata_json.
     */
    default List<Map<String, Object>> listRuns() {
        throw new UnsupportedOperationException("this result store does not support listing runs");
    }

    /** Returns one persisted run record, or {@code null} when the run does not exist. */
    default Map<String, Object> getRun(String runId) {
        throw new UnsupportedOperationException("this result store does not support reading runs");
    }

    void addCaseCheck(String runId, String caseId, CheckResult check);

    void saveReview(String runId, String caseId, String decision, String finalConclusion);

    /** Joins reviews with their case results; a {@code null} decision returns every decision. */
    List<Map<String, Object>> listReviewedResults(String decision);

    /** Reviews arrive in write order. Filter after deduplication so a superseded decision stays hidden. */
    static List<Map<String, Object>> joinReviews(
            List<Map<String, Object>> reviews,
            String decision,
            BiFunction<String, String, Map<String, Object>> findCase) {
        /** The same case can be reviewed independently in different runs. */
        record Key(String runId, String caseId) {}
        Map<Key, Map<String, Object>> latest = new LinkedHashMap<>();
        for (Map<String, Object> review : reviews) {
            latest.put(new Key(String.valueOf(review.get("run_id")), String.valueOf(review.get("case_id"))), review);
        }
        List<Map<String, Object>> selected = latest.values().stream()
                .filter(review -> decision == null || decision.equals(review.get("decision")))
                .sorted(Comparator.comparing((Map<String, Object> review) -> String.valueOf(review.get("reviewed_at")))
                        .thenComparing(review -> String.valueOf(review.get("case_id"))))
                .toList();
        List<Map<String, Object>> results = new ArrayList<>();
        for (Map<String, Object> review : selected) {
            Map<String, Object> result = findCase.apply(
                    String.valueOf(review.get("run_id")), String.valueOf(review.get("case_id")));
            if (result != null) {
                Map<String, Object> copy = new LinkedHashMap<>(result);
                copy.put("human_decision", review.get("decision"));
                copy.put("human_final_conclusion", review.get("final_conclusion"));
                results.add(copy);
            }
        }
        return results;
    }

    void saveEvolution(String experimentId, String candidateId, String decision, Map<String, Object> result);

    Map<String, Object> getEvolution(String experimentId);

    /**
     * Deletes finished runs older than the cutoff while always keeping the newest {@code keepLatest}.
     *
     * <p>Running runs are never deleted. A dry run returns the would-be-deleted run ids without
     * touching storage, which lets an operator review the list before a destructive cleanup.
     *
     * @return run ids that were deleted, or would be deleted in dry-run mode
     */
    default List<String> pruneRuns(Instant cutoff, int keepLatest, boolean dryRun) {
        throw new UnsupportedOperationException("this result store does not support pruning");
    }

    @Override
    void close();

    /**
     * Strips the metadata fields that legitimately change across a resume, so the resume identity
     * check compares only configuration a caller actually chose.
     *
     * <p>{@code case_count} is refreshed on every append, and {@code dataset_hash} changes when
     * append-only resume adds cases; the per-case manifest is the authoritative check for changed
     * content. Shared by every backend so the identity semantics cannot drift between them.
     */
    static Map<String, Object> metadataWithoutDerivedFields(Map<String, Object> metadata) {
        Map<String, Object> result = new LinkedHashMap<>(metadata);
        result.remove("case_count");
        result.remove("dataset_hash");
        return result;
    }

    /**
     * Validates a stored per-case manifest against the incoming one and returns the append-only
     * merged manifest.
     *
     * <p>A legacy run (cases but no manifest) cannot be resumed safely, and a case that vanished
     * from or changed in the incoming dataset must stop the resume instead of mixing identities.
     * Shared by every backend so those semantics cannot drift between them.
     *
     * @param stored persisted case ids to content hashes; empty for a run without a manifest
     * @param savedCount number of case results already persisted for the run
     * @param caseManifest the incoming run's case identities
     * @return stored entries plus any new case ids from {@code caseManifest}
     * @throws IllegalArgumentException when the stored manifest cannot be reconciled
     */
    static Map<String, String> reconcileResumeManifest(
            Map<String, String> stored, int savedCount, Map<String, String> caseManifest) {
        if (stored.isEmpty() && savedCount > 0) {
            throw new IllegalArgumentException("cannot safely resume a legacy run without case identities");
        }
        List<String> missing = new ArrayList<>();
        for (String caseId : stored.keySet()) {
            if (!caseManifest.containsKey(caseId)) {
                missing.add(caseId);
            }
        }
        List<String> changed = new ArrayList<>();
        for (Map.Entry<String, String> entry : stored.entrySet()) {
            if (caseManifest.containsKey(entry.getKey())
                    && !caseManifest.get(entry.getKey()).equals(entry.getValue())) {
                changed.add(entry.getKey());
            }
        }
        missing.sort(Comparator.naturalOrder());
        changed.sort(Comparator.naturalOrder());
        if (!missing.isEmpty() || !changed.isEmpty()) {
            List<String> details = new ArrayList<>();
            if (!missing.isEmpty()) {
                details.add("missing case_id: " + String.join(", ", missing));
            }
            if (!changed.isEmpty()) {
                details.add("changed case_id: " + String.join(", ", changed));
            }
            throw new IllegalArgumentException("resume dataset changed; " + String.join("; ", details));
        }
        Map<String, String> merged = new TreeMap<>(stored);
        for (Map.Entry<String, String> entry : caseManifest.entrySet()) {
            merged.putIfAbsent(entry.getKey(), entry.getValue());
        }
        return merged;
    }
}
