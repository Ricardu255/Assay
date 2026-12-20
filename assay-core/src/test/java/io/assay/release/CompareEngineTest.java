package io.assay.release;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.assay.compare.CompareGate;
import io.assay.model.CheckResult;
import io.assay.model.EvalCase;
import io.assay.model.NormalizedTrace;
import io.assay.model.TraceEvent;
import io.assay.report.CompareReport;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The comparison report: transitions, scenario slices, estimates, and the gate verdict. */
class CompareEngineTest {

    private static Map<String, Object> result(
            String runId, String caseId, String scenario, boolean critical, boolean pass, String route) {
        Map<String, Object> metadata = critical ? Map.of("critical", true) : Map.of();
        EvalCase evalCase = new EvalCase(
                caseId,
                Map.of("message", "request " + caseId),
                Map.of("route", "SUPPORT"),
                scenario,
                metadata,
                "suite");
        NormalizedTrace trace = new NormalizedTrace(
                "trace-" + caseId,
                Map.of("route", route),
                List.of(
                        new TraceEvent("Router", "plan", 1),
                        new TraceEvent("Router", "route", "ok", 2, null, Map.of("route", route))),
                Map.of("route", route));
        CheckResult check = new CheckResult("structure", "hard", "route", pass, route, "SUPPORT");
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("run_id", runId);
        row.put("suite", "suite");
        row.put("source", "online");
        row.put("case", evalCase.toJson());
        row.put("trace", trace.toJson());
        row.put("checks", List.of(check.toJson()));
        row.put("hard_pass", pass);
        row.put("soft_warning_count", 0);
        return row;
    }

    private static Map<String, Object> summary(String runId, List<Map<String, Object>> results) {
        int failures = 0;
        for (Map<String, Object> result : results) {
            if (!Boolean.TRUE.equals(result.get("hard_pass"))) {
                failures++;
            }
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("run_id", runId);
        summary.put("suite", "suite");
        summary.put("source", "online");
        summary.put("status", failures == 0 ? "passed" : "failed");
        summary.put("case_count", results.size());
        summary.put("hard_failures", failures);
        summary.put("soft_warnings", 0);
        summary.put("results", new ArrayList<>(results));
        return summary;
    }

    @Test
    void reportsRegressionsSlicesAndFirstDivergence() {
        Map<String, Object> baseline = summary(
                "baseline",
                List.of(
                        result("baseline", "A", "routing", false, true, "SUPPORT"),
                        result("baseline", "B", "refund", true, true, "SUPPORT")));
        Map<String, Object> candidate = summary(
                "candidate",
                List.of(
                        result("candidate", "A", "routing", false, true, "SUPPORT"),
                        result("candidate", "B", "refund", true, false, "GENERAL")));

        CompareGate gate = CompareGate.fromDict(Map.of(
                "maximum_hard_pass_rate_drop", 0.0,
                "maximum_critical_task_regressions", 0));
        Map<String, Object> report = CompareEngine.compare("baseline", "candidate", baseline, candidate, gate);

        Map<String, Object> transitions = asMap(report.get("transitions"));
        assertEquals(1, transitions.get("regressed_count"));
        assertEquals(0, transitions.get("recovered_count"));

        Map<String, Object> regression = asMap(asList(report.get("regressions")).get(0));
        assertEquals("B", regression.get("case_id"));
        assertEquals(true, regression.get("critical"));
        assertTrue(asMap(regression.get("first_divergence")).containsKey("category"));

        Map<String, Object> refund = asMap(asMap(report.get("scenarios")).get("refund"));
        assertEquals(1, refund.get("regressions"));
        assertEquals(1, refund.get("critical_regressions"));
        assertEquals(0.0, ((Number) refund.get("candidate_hard_pass_rate")).doubleValue(), 0.0001);

        assertEquals("BLOCK", asMap(report.get("gate")).get("status"));
        assertTrue(((Number) asMap(report.get("estimated_efficiency")).get("mean_total_tokens")).doubleValue() > 0);
    }

    @Test
    void incompleteRunsBlockTheComparison() {
        Map<String, Object> baseline = summary(
                "baseline", List.of(result("baseline", "A", "routing", false, true, "SUPPORT")));
        baseline.put("status", "budget_exhausted");
        baseline.put("skipped_case_count", 2);
        Map<String, Object> candidate = summary(
                "candidate", List.of(result("candidate", "A", "routing", false, true, "SUPPORT")));

        Map<String, Object> report =
                CompareEngine.compare("baseline", "candidate", baseline, candidate, CompareGate.defaults());

        assertEquals("BLOCK", asMap(report.get("gate")).get("status"));
        assertTrue(asList(asMap(report.get("gate")).get("violations")).stream()
                .map(CompareEngineTest::asMap)
                .anyMatch(item -> "run_completeness".equals(item.get("rule"))));
        assertEquals("budget_exhausted", asMap(report.get("baseline")).get("status"));
    }

    @Test
    void missingCandidateCaseIsReportedInsteadOfThrowing() {
        Map<String, Object> baseline = summary(
                "baseline",
                List.of(
                        result("baseline", "A", "routing", false, true, "SUPPORT"),
                        result("baseline", "B", "refund", true, true, "SUPPORT")));
        Map<String, Object> candidate = summary(
                "candidate", List.of(result("candidate", "A", "routing", false, true, "SUPPORT")));

        Map<String, Object> report =
                CompareEngine.compare("baseline", "candidate", baseline, candidate, CompareGate.defaults());

        Map<String, Object> transitions = asMap(report.get("transitions"));
        assertEquals(0, transitions.get("regressed_count"));
        assertEquals(1, transitions.get("missing_count"));
        assertEquals("B", asMap(asList(transitions.get("missing")).get(0)).get("case_id"));
        Map<String, Object> dataset = asMap(report.get("dataset_check"));
        assertEquals("mismatch", dataset.get("status"));
        assertEquals(1, dataset.get("baseline_only_count"));
        assertEquals("BLOCK", asMap(report.get("gate")).get("status"));
    }

    @Test
    void changedExpectedAnswerMakesDatasetsIncomparable() {
        Map<String, Object> baselineResult = result("baseline", "A", "routing", false, true, "SUPPORT");
        Map<String, Object> candidateResult = result("candidate", "A", "routing", false, true, "SUPPORT");
        asMap(candidateResult.get("case")).put("expected", Map.of("route", "GENERAL"));
        Map<String, Object> baseline = summary("baseline", List.of(baselineResult));
        Map<String, Object> candidate = summary("candidate", List.of(candidateResult));

        Map<String, Object> report =
                CompareEngine.compare("baseline", "candidate", baseline, candidate, CompareGate.defaults());

        Map<String, Object> dataset = asMap(report.get("dataset_check"));
        assertEquals("mismatch", dataset.get("status"));
        assertEquals(1, dataset.get("changed_case_count"));
        assertEquals(true, asMap(asList(dataset.get("changed_cases")).get(0)).get("expected_changed"));
        assertEquals("BLOCK", asMap(report.get("gate")).get("status"));
    }

    @Test
    void subsetOfHardCasesCannotHideAsAnImprovement() {
        Map<String, Object> baseline = summary(
                "baseline",
                List.of(
                        result("baseline", "EASY", "routing", false, true, "SUPPORT"),
                        result("baseline", "HARD", "refund", true, false, "GENERAL")));
        Map<String, Object> candidate = summary(
                "candidate", List.of(result("candidate", "EASY", "routing", false, true, "SUPPORT")));

        Map<String, Object> report = CompareEngine.compare(
                "baseline", "candidate", baseline, candidate, CompareGate.profile("strict"));

        assertEquals(1.0, asMap(report.get("candidate")).get("hard_pass_rate"));
        assertEquals("mismatch", asMap(report.get("dataset_check")).get("status"));
        assertEquals("BLOCK", asMap(report.get("gate")).get("status"));
    }

    @Test
    void reportsPairedMcNemarSignificanceForDiscordantTransitions() {
        List<Map<String, Object>> baselineResults = new ArrayList<>();
        List<Map<String, Object>> candidateResults = new ArrayList<>();
        for (int index = 0; index < 10; index++) {
            String id = "C" + index;
            baselineResults.add(result("baseline", id, "routing", false, true, "SUPPORT"));
            candidateResults.add(result("candidate", id, "routing", false, index < 2, "SUPPORT"));
        }
        Map<String, Object> report = CompareEngine.compare(
                "baseline", "candidate",
                summary("baseline", baselineResults),
                summary("candidate", candidateResults),
                CompareGate.profile("none"));

        Map<String, Object> statistics = asMap(report.get("statistics"));
        assertEquals(10, statistics.get("paired_cases"));
        assertEquals(8, statistics.get("discordant_pairs"));
        assertEquals(8, statistics.get("regressed"));
        assertEquals(0, statistics.get("recovered"));
        assertEquals(0.0078125, ((Number) statistics.get("mcnemar_p_value")).doubleValue(), 1e-9);
        assertEquals(true, statistics.get("significant_at_0_05"));
        assertEquals(2, ((List<?>) statistics.get("baseline_confidence_95")).size());
        assertTrue(CompareReport.markdown(report).contains("## Statistical significance"));
        assertTrue(CompareReport.markdown(report).contains("McNemar exact two-sided p: 0.0078"));
        assertEquals(0.0078125, CompareEngine.mcnemarExactP(8, 0), 1e-9);
    }

    @Test
    void reportsNoSignificanceTestWhenThereAreNoDiscordantPairs() {
        Map<String, Object> report = CompareEngine.compare(
                "baseline", "candidate",
                summary("baseline", List.of(result("baseline", "A", "routing", false, true, "SUPPORT"))),
                summary("candidate", List.of(result("candidate", "A", "routing", false, true, "SUPPORT"))),
                CompareGate.profile("none"));

        Map<String, Object> statistics = asMap(report.get("statistics"));
        assertEquals(0, statistics.get("discordant_pairs"));
        assertEquals(null, statistics.get("mcnemar_p_value"));
        assertEquals(null, statistics.get("significant_at_0_05"));
        assertTrue(CompareReport.markdown(report).contains("no discordant pairs"));
        assertEquals(1.0, CompareEngine.mcnemarExactP(0, 0), 1e-9);
        assertEquals(1.0, CompareEngine.mcnemarExactP(1, 1), 1e-9);
    }

    @Test
    void markdownIsAOneScreenReleaseReport() {
        Map<String, Object> baseline = summary(
                "baseline", List.of(result("baseline", "A", "routing", false, true, "SUPPORT")));
        Map<String, Object> candidate = summary(
                "candidate", List.of(result("candidate", "A", "routing", false, true, "SUPPORT")));
        Map<String, Object> report = CompareEngine.compare(
                "baseline", "candidate", baseline, candidate, CompareGate.defaults());
        String markdown = CompareReport.markdown(report);

        assertTrue(markdown.contains("# Assay Version Comparison"));
        assertTrue(markdown.contains("## Metrics"));
        assertTrue(markdown.contains("## Scenario slices"));
        assertTrue(markdown.contains("## Regressions"));
        assertTrue(markdown.contains("No case passed"));
        assertTrue(markdown.contains("Gate: **PASS**"));
    }

    @Test
    void recomputesCountersFromCaseRows() {
        Map<String, Object> baseline = summary(
                "baseline",
                List.of(result("baseline", "A", "routing", false, true, "SUPPORT")));
        Map<String, Object> candidate = summary(
                "candidate",
                List.of(result("candidate", "A", "routing", false, false, "SUPPORT")));
        candidate.put("hard_failures", 0);
        candidate.put("status", "passed");

        CompareGate gate = CompareGate.fromDict(Map.of("minimum_hard_pass_rate", 1.0));
        Map<String, Object> report = CompareEngine.compare("baseline", "candidate", baseline, candidate, gate);

        assertEquals("BLOCK", asMap(report.get("gate")).get("status"));
        assertEquals(1, asMap(report.get("candidate")).get("hard_failures"));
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
