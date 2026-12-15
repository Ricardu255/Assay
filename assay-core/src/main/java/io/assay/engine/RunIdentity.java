package io.assay.engine;

import io.assay.json.Json;
import io.assay.model.EvalCase;
import io.assay.support.Hashes;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Stable case-identity helpers used by resume, dataset hashing, and run ids. */
final class RunIdentity {

    private RunIdentity() {
    }

    /**
     * Hashes each case so resume can prove the dataset did not change between the two runs.
     *
     * <p>Duplicate ids are rejected here rather than silently overwriting, because a duplicate would
     * make the run's case count disagree with the number of distinct cases it evaluated.
     */
    static Map<String, String> caseManifest(List<EvalCase> cases) {
        if (cases.isEmpty()) {
            throw new IllegalArgumentException("evaluation suite must not be empty");
        }
        Map<String, String> manifest = new LinkedHashMap<>();
        for (EvalCase evalCase : cases) {
            String caseId = evalCase.caseId().trim();
            if (caseId.isEmpty()) {
                throw new IllegalArgumentException("evaluation case requires a non-empty case_id");
            }
            if (manifest.containsKey(caseId)) {
                throw new IllegalArgumentException("evaluation suite contains duplicate case_id: " + caseId);
            }
            manifest.put(caseId, Hashes.sha256Upper(Json.canonical(evalCase.toJson())));
        }
        return manifest;
    }

    /** Order-independent hash of the case set, so two runs can prove they saw the same dataset. */
    static String datasetHash(Map<String, String> caseManifest) {
        StringBuilder material = new StringBuilder();
        for (Map.Entry<String, String> entry : new TreeMap<>(caseManifest).entrySet()) {
            material.append(entry.getKey()).append('=').append(entry.getValue()).append('\n');
        }
        return Hashes.sha256Upper(material.toString());
    }
}
