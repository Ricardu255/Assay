package io.assay.evolve;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.assay.model.EvalCase;
import io.assay.model.NormalizedTrace;
import io.assay.model.TraceEvent;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Missing and added candidate cases are distinct transitions, never invented regressions. */
class EvolutionComparisonTest {

    private static EvalCase evalCase(String caseId) {
        return new EvalCase(
                caseId,
                Map.of("message", "request " + caseId),
                Map.of("route", "SUPPORT"),
                "routing",
                Map.of(),
                "suite");
    }

    private static Map<String, Object> result(String runId, String caseId, boolean pass) {
        NormalizedTrace trace = new NormalizedTrace(
                "trace-" + caseId,
                Map.of("route", pass ? "SUPPORT" : "GENERAL"),
                List.of(
                        new TraceEvent("Router", "plan", 1),
                        new TraceEvent("Router", "route", "ok", 2, null,
                                Map.of("route", pass ? "SUPPORT" : "GENERAL"))),
                Map.of("route", pass ? "SUPPORT" : "GENERAL"));
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("run_id", runId);
        row.put("case", evalCase(caseId).toJson());
        row.put("trace", trace.toJson());
        row.put("checks", List.of());
        row.put("hard_pass", pass);
        row.put("soft_warning_count", 0);
        return row;
    }

    private static Map<String, Object> summary(String runId, List<Map<String, Object>> results) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("run_id", runId);
        summary.put("results", new ArrayList<>(results));
        return summary;
    }

    @Test
    void missingCandidateCaseIsNotARegression() {
        List<EvalCase> cases = List.of(evalCase("A"), evalCase("B"));
        Map<String, Object> baseline = summary(
                "baseline", List.of(result("baseline", "A", true), result("baseline", "B", true)));
        Map<String, Object> candidate = summary(
                "candidate", List.of(result("candidate", "A", true)));

        Map<String, Object> transitions = EvolutionComparison.compareCases(cases, baseline, candidate);

        assertEquals(1, transitions.get("stable_pass_count"));
        assertEquals(0, transitions.get("regressed_count"));
        assertEquals(1, transitions.get("missing_count"));
        assertEquals(0, transitions.get("added_count"));
        Map<String, Object> missing = asMap(asList(transitions.get("missing")).get(0));
        assertEquals("B", missing.get("case_id"));
    }

    @Test
    void addedCandidateCaseIsCountedSeparately() {
        List<EvalCase> cases = List.of(evalCase("A"), evalCase("NEW"));
        Map<String, Object> baseline = summary(
                "baseline", List.of(result("baseline", "A", true)));
        Map<String, Object> candidate = summary(
                "candidate",
                List.of(result("candidate", "A", true), result("candidate", "NEW", false)));

        Map<String, Object> transitions = EvolutionComparison.compareCases(cases, baseline, candidate);

        assertEquals(0, transitions.get("regressed_count"));
        assertEquals(0, transitions.get("recovered_count"));
        assertEquals(0, transitions.get("missing_count"));
        assertEquals(1, transitions.get("added_count"));
        assertEquals("NEW", asMap(asList(transitions.get("added")).get(0)).get("case_id"));
        assertTrue(asList(transitions.get("regressed")).isEmpty());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        return value instanceof Map ? (Map<String, Object>) value : Map.of();
    }

    @SuppressWarnings("unchecked")
    private static List<Object> asList(Object value) {
        return value instanceof List ? (List<Object>) value : List.of();
    }
}
