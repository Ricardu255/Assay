package io.assay.release;

import static io.assay.model.Values.asList;
import static io.assay.model.Values.asMap;
import io.assay.compare.CompareGate;
import io.assay.engine.CostEstimator;
import io.assay.evolve.EvolutionEngine;
import io.assay.json.Json;
import io.assay.model.EvalCase;
import io.assay.model.Values;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Compares two stored runs of the same suite and produces one release-shaped report.
 *
 * <p>This is the light path between {@code run} and {@code evolve}: it does not re-run an agent and
 * does not require improvement, regression, and holdout datasets. It reads the case results already
 * persisted by {@link io.assay.engine.EvaluationEngine}, reuses the same transition and first-divergence
 * logic as evolution, and adds scenario slices plus a flat gate.
 */
public final class CompareEngine {

    private CompareEngine() {
    }

    /**
     * Builds the comparison report from two run summaries.
     *
     * @param baselineName fallback label when the summary has no run id
     * @param candidateName fallback label when the summary has no run id
     * @param baselineSummary a summary shaped like the object {@code run} writes to {@code results.json}
     * @param candidateSummary the candidate summary with the same suite
     * @param gate the flat release gate to evaluate, or {@code null} for a report-only comparison
     */
    public static Map<String, Object> compare(
            String baselineName,
            String candidateName,
            Map<String, Object> baselineSummary,
            Map<String, Object> candidateSummary,
            CompareGate gate) {
        CompareGate effectiveGate = gate == null ? CompareGate.defaults() : gate;
        baselineSummary = normalizeSummary(baselineSummary);
        candidateSummary = normalizeSummary(candidateSummary);
        List<Map<String, Object>> baselineResults = resultsOf(baselineSummary);
        List<Map<String, Object>> candidateResults = resultsOf(candidateSummary);
        List<EvalCase> cases = unionCases(baselineResults, candidateResults);

        Map<String, Object> baselineMetrics = EvolutionEngine.summarizeMetrics(baselineSummary, List.of());
        Map<String, Object> candidateMetrics = EvolutionEngine.summarizeMetrics(candidateSummary, List.of());
        Map<String, Object> transitions = EvolutionEngine.compareCases(cases, baselineSummary, candidateSummary);
        Map<String, Object> statistics = statistics(transitions, baselineMetrics, candidateMetrics);
        Map<String, Object> scenarios = scenarioSlices(cases, baselineResults, candidateResults);
        Map<String, Object> rules = compareRules(
                asMap(baselineMetrics.get("rule_stats")), asMap(candidateMetrics.get("rule_stats")));
        Map<String, Object> estimated = CostEstimator.estimate(candidateResults);
        Map<String, Object> baselineEstimated = CostEstimator.estimate(baselineResults);

        Map<String, Object> deltas = deltas(baselineMetrics, candidateMetrics);
        Map<String, Object> datasetCheck =
                datasetCheck(baselineSummary, candidateSummary, baselineResults, candidateResults);
        CompareGate.GateOutcome outcome = effectiveGate.evaluate(
                baselineMetrics,
                candidateMetrics,
                transitions,
                estimated,
                incomplete(baselineSummary),
                incomplete(candidateSummary),
                datasetCheck);

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("dataset", dataset(baselineSummary, candidateSummary));
        report.put("dataset_check", datasetCheck);
        report.put("baseline", runView(baselineName, baselineSummary, baselineMetrics));
        report.put("candidate", runView(candidateName, candidateSummary, candidateMetrics));
        report.put("deltas", deltas);
        report.put("transitions", transitions);
        report.put("statistics", statistics);
        report.put("regressions", transitions.get("regressed"));
        report.put("scenarios", scenarios);
        report.put("rules", rules);
        report.put("estimated_efficiency", estimated);
        report.put("baseline_estimated_efficiency", baselineEstimated);
        report.put("gate", outcome.toJson());
        report.put("gate_config", effectiveGate.toJson());
        return report;
    }

    /**
     * Paired significance evidence: McNemar's exact binomial test on discordant cases.
     *
     * <p>Only cases that changed verdict (regressed or recovered) carry information about whether
     * the candidate differs from the baseline; stable passes and persistent failures cancel out.
     * The exact two-sided binomial p-value avoids a chi-square approximation for small samples.
     */
    private static Map<String, Object> statistics(
            Map<String, Object> transitions,
            Map<String, Object> baselineMetrics,
            Map<String, Object> candidateMetrics) {
        int regressed = asList(transitions.get("regressed")).size();
        int recovered = asList(transitions.get("recovered")).size();
        int discordant = regressed + recovered;
        Double pValue = discordant == 0 ? null : mcnemarExactP(regressed, recovered);
        Map<String, Object> statistics = new LinkedHashMap<>();
        statistics.put(
                "paired_cases",
                Values.numberAsInt(transitions.getOrDefault("compared_case_count", 0)));
        statistics.put("discordant_pairs", discordant);
        statistics.put("regressed", regressed);
        statistics.put("recovered", recovered);
        statistics.put("mcnemar_p_value", pValue);
        statistics.put("significant_at_0_05", pValue == null ? null : pValue < 0.05);
        statistics.put("baseline_hard_pass_rate", baselineMetrics.get("hard_pass_rate"));
        statistics.put("candidate_hard_pass_rate", candidateMetrics.get("hard_pass_rate"));
        statistics.put("baseline_confidence_95", baselineMetrics.get("hard_pass_rate_confidence_95"));
        statistics.put("candidate_confidence_95", candidateMetrics.get("hard_pass_rate_confidence_95"));
        return statistics;
    }

    /** Exact two-sided McNemar p-value from the counts of the two discordant directions. */
    public static double mcnemarExactP(int regressed, int recovered) {
        int n = regressed + recovered;
        if (n == 0) {
            return 1.0;
        }
        int tailCount = Math.min(regressed, recovered);
        double term = Math.pow(0.5, n);
        double tail = 0;
        for (int k = 0; k <= tailCount; k++) {
            if (k > 0) {
                term *= (double) (n - k + 1) / k;
            }
            tail += term;
        }
        return Math.min(1.0, 2 * tail);
    }

    private static Map<String, Object> runView(
            String fallbackName, Map<String, Object> summary, Map<String, Object> metrics) {
        Map<String, Object> view = new LinkedHashMap<>();
        Object runId = summary.get("run_id");
        view.put("run_id", runId == null ? fallbackName : runId);
        view.put("suite", summary.get("suite"));
        view.put("source", summary.get("source"));
        view.put("status", summary.get("status"));
        view.putAll(metrics);
        return view;
    }

    /**
     * Proves that the two runs describe the same dataset before their rates are compared.
     *
     * <p>Pass rates are only comparable on a shared case set. A candidate that drops hard cases or
     * changes an expected answer can otherwise turn a regression into an apparent improvement.
     */
    private static Map<String, Object> datasetCheck(
            Map<String, Object> baselineSummary,
            Map<String, Object> candidateSummary,
            List<Map<String, Object>> baselineResults,
            List<Map<String, Object>> candidateResults) {
        Map<String, Map<String, Object>> baselineByCase = resultsByCase(baselineResults);
        Map<String, Map<String, Object>> candidateByCase = resultsByCase(candidateResults);
        List<String> baselineOnly = new ArrayList<>();
        List<String> candidateOnly = new ArrayList<>();
        List<Map<String, Object>> changed = new ArrayList<>();
        int common = 0;
        int commonBaselinePasses = 0;
        int commonCandidatePasses = 0;
        for (Map.Entry<String, Map<String, Object>> entry : baselineByCase.entrySet()) {
            String caseId = entry.getKey();
            Map<String, Object> baselineResult = entry.getValue();
            Map<String, Object> candidateResult = candidateByCase.get(caseId);
            if (candidateResult == null) {
                baselineOnly.add(caseId);
                continue;
            }
            common++;
            if (Boolean.TRUE.equals(baselineResult.get("hard_pass"))) {
                commonBaselinePasses++;
            }
            if (Boolean.TRUE.equals(candidateResult.get("hard_pass"))) {
                commonCandidatePasses++;
            }
            boolean inputChanged = !sameJson(caseInput(baselineResult), caseInput(candidateResult));
            boolean expectedChanged =
                    !sameJson(caseExpected(baselineResult), caseExpected(candidateResult));
            if (inputChanged || expectedChanged) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("case_id", caseId);
                row.put("input_changed", inputChanged);
                row.put("expected_changed", expectedChanged);
                changed.add(row);
            }
        }
        for (String caseId : candidateByCase.keySet()) {
            if (!baselineByCase.containsKey(caseId)) {
                candidateOnly.add(caseId);
            }
        }
        baselineOnly.sort(String::compareTo);
        candidateOnly.sort(String::compareTo);

        String baselineHash = textOrNull(baselineSummary.get("dataset_hash"));
        String candidateHash = textOrNull(candidateSummary.get("dataset_hash"));
        Boolean hashMatch = baselineHash != null && candidateHash != null
                ? baselineHash.equals(candidateHash)
                : null;
        boolean comparable = baselineOnly.isEmpty()
                && candidateOnly.isEmpty()
                && changed.isEmpty()
                && !Boolean.FALSE.equals(hashMatch);
        int union = baselineByCase.size() + candidateOnly.size();

        Map<String, Object> commonRates = new LinkedHashMap<>();
        double baselineRate = common == 0 ? 0.0 : (double) commonBaselinePasses / common;
        double candidateRate = common == 0 ? 0.0 : (double) commonCandidatePasses / common;
        commonRates.put("case_count", common);
        commonRates.put("baseline_hard_passes", commonBaselinePasses);
        commonRates.put("candidate_hard_passes", commonCandidatePasses);
        commonRates.put("baseline_hard_pass_rate", baselineRate);
        commonRates.put("candidate_hard_pass_rate", candidateRate);
        commonRates.put("hard_pass_rate_delta", candidateRate - baselineRate);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", comparable ? "match" : "mismatch");
        result.put("comparable", comparable);
        result.put("baseline_dataset_hash", baselineHash);
        result.put("candidate_dataset_hash", candidateHash);
        result.put("hash_match", hashMatch);
        result.put("baseline_case_count", baselineByCase.size());
        result.put("candidate_case_count", candidateByCase.size());
        result.put("common_case_count", common);
        result.put("case_overlap_rate", union == 0 ? 0.0 : (double) common / union);
        result.put("baseline_only_count", baselineOnly.size());
        result.put("candidate_only_count", candidateOnly.size());
        result.put("baseline_only_case_ids", baselineOnly);
        result.put("candidate_only_case_ids", candidateOnly);
        result.put("changed_case_count", changed.size());
        result.put("changed_cases", changed);
        result.put("common_pass_rates", commonRates);
        return result;
    }

    private static Object caseInput(Map<String, Object> result) {
        Map<String, Object> evalCase = asMap(result.get("case"));
        return evalCase.containsKey("payload") ? evalCase.get("payload") : evalCase.get("input");
    }

    private static Object caseExpected(Map<String, Object> result) {
        return asMap(result.get("case")).get("expected");
    }

    private static boolean sameJson(Object left, Object right) {
        return Json.canonical(left).equals(Json.canonical(right));
    }

    private static String textOrNull(Object value) {
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value).trim();
        return text.isEmpty() ? null : text;
    }

    private static String dataset(Map<String, Object> baseline, Map<String, Object> candidate) {
        Object left = baseline.get("suite");
        Object right = candidate.get("suite");
        if (Objects.equals(left, right)) {
            return left == null ? "custom" : String.valueOf(left);
        }
        return String.valueOf(left) + " -> " + String.valueOf(right);
    }

    private static Map<String, Object> deltas(
            Map<String, Object> baselineMetrics, Map<String, Object> candidateMetrics) {
        Map<String, Object> deltas = new LinkedHashMap<>();
        putDelta(deltas, "hard_pass_rate",
                baselineMetrics.get("hard_pass_rate"), candidateMetrics.get("hard_pass_rate"));
        putDelta(deltas, "soft_warning_count",
                baselineMetrics.get("soft_warning_count"), candidateMetrics.get("soft_warning_count"));
        putDelta(deltas, "mean_latency_ms",
                baselineMetrics.get("mean_latency_ms"), candidateMetrics.get("mean_latency_ms"));
        putDelta(deltas, "p95_latency_ms",
                baselineMetrics.get("p95_latency_ms"), candidateMetrics.get("p95_latency_ms"));
        putDelta(deltas, "mean_steps",
                baselineMetrics.get("mean_steps"), candidateMetrics.get("mean_steps"));
        Map<String, Object> baselineEfficiency = asMap(baselineMetrics.get("efficiency"));
        Map<String, Object> candidateEfficiency = asMap(candidateMetrics.get("efficiency"));
        putDelta(
                deltas,
                "mean_total_tokens",
                baselineEfficiency.get("mean_total_tokens"),
                candidateEfficiency.get("mean_total_tokens"));
        putDelta(
                deltas,
                "mean_cost_usd",
                baselineEfficiency.get("mean_cost_usd"),
                candidateEfficiency.get("mean_cost_usd"));
        return deltas;
    }

    private static void putDelta(Map<String, Object> deltas, String key, Object baseline, Object candidate) {
        Double left = number(baseline);
        Double right = number(candidate);
        deltas.put(key, left == null || right == null ? null : right - left);
    }

    /**
     * Per-scenario pass rates and regression counts, including critical regressions.
     *
     * <p>The scenario key is the case's {@code scenario}, which is also what a scenario gate uses, so
     * the table is directly actionable without a second mapping.
     */
    private static Map<String, Object> scenarioSlices(
            List<EvalCase> cases,
            List<Map<String, Object>> baselineResults,
            List<Map<String, Object>> candidateResults) {
        Map<String, Map<String, Object>> baselineByCase = resultsByCase(baselineResults);
        Map<String, Map<String, Object>> candidateByCase = resultsByCase(candidateResults);
        Map<String, Slice> slices = new TreeMap<>();
        for (EvalCase evalCase : cases) {
            Map<String, Object> baseline = baselineByCase.get(evalCase.caseId());
            Map<String, Object> candidate = candidateByCase.get(evalCase.caseId());
            boolean baselinePass = baseline != null && Boolean.TRUE.equals(baseline.get("hard_pass"));
            boolean candidatePass = candidate != null && Boolean.TRUE.equals(candidate.get("hard_pass"));
            Slice slice = slices.computeIfAbsent(evalCase.scenario(), ignored -> new Slice());
            slice.cases++;
            slice.baselinePasses += baselinePass ? 1 : 0;
            slice.candidatePasses += candidatePass ? 1 : 0;
            if (baselinePass && !candidatePass) {
                slice.regressions++;
                if (evalCase.isCritical()) {
                    slice.criticalRegressions++;
                }
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<String, Slice> entry : slices.entrySet()) {
            Slice slice = entry.getValue();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("case_count", slice.cases);
            row.put("baseline_hard_passes", slice.baselinePasses);
            row.put("candidate_hard_passes", slice.candidatePasses);
            row.put("baseline_hard_pass_rate", rate(slice.baselinePasses, slice.cases));
            row.put("candidate_hard_pass_rate", rate(slice.candidatePasses, slice.cases));
            row.put(
                    "hard_pass_rate_delta",
                    rate(slice.candidatePasses, slice.cases) - rate(slice.baselinePasses, slice.cases));
            row.put("regressions", slice.regressions);
            row.put("critical_regressions", slice.criticalRegressions);
            result.put(entry.getKey(), row);
        }
        return result;
    }

    private static Map<String, Object> compareRules(
            Map<String, Object> baselineRules, Map<String, Object> candidateRules) {
        TreeSet<String> names = new TreeSet<>(baselineRules.keySet());
        names.addAll(candidateRules.keySet());
        Map<String, Object> result = new LinkedHashMap<>();
        for (String name : names) {
            Map<String, Object> baseline = asMap(baselineRules.get(name));
            Map<String, Object> candidate = asMap(candidateRules.get(name));
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("baseline", baseline.isEmpty() ? null : baseline);
            row.put("candidate", candidate.isEmpty() ? null : candidate);
            Double left = number(baseline.get("pass_rate"));
            Double right = number(candidate.get("pass_rate"));
            row.put("pass_rate_delta", left == null || right == null ? null : right - left);
            result.put(name, row);
        }
        return result;
    }

    /**
     * The union of both runs' cases, preferring the candidate's copy of the case definition.
     *
     * <p>A case that appears in only one run must still be visible to the transition logic; using the
     * baseline list alone would silently drop a case the candidate added or the baseline removed.
     */
    private static List<EvalCase> unionCases(
            List<Map<String, Object>> baselineResults, List<Map<String, Object>> candidateResults) {
        Map<String, Map<String, Object>> rows = new TreeMap<>();
        for (Map<String, Object> result : baselineResults) {
            Map<String, Object> evalCase = asMap(result.get("case"));
            String caseId = String.valueOf(evalCase.getOrDefault("case_id", ""));
            if (!caseId.isEmpty()) {
                rows.put(caseId, evalCase);
            }
        }
        for (Map<String, Object> result : candidateResults) {
            Map<String, Object> evalCase = asMap(result.get("case"));
            String caseId = String.valueOf(evalCase.getOrDefault("case_id", ""));
            if (!caseId.isEmpty()) {
                rows.put(caseId, evalCase);
            }
        }
        List<EvalCase> cases = new ArrayList<>(rows.size());
        for (Map.Entry<String, Map<String, Object>> entry : rows.entrySet()) {
            Map<String, Object> row = entry.getValue();
            String suite = row.get("suite") == null ? "custom" : String.valueOf(row.get("suite"));
            cases.add(EvalCase.fromDict(row, suite));
        }
        return cases;
    }

    private static Map<String, Map<String, Object>> resultsByCase(List<Map<String, Object>> results) {
        Map<String, Map<String, Object>> byCase = new LinkedHashMap<>();
        for (Map<String, Object> result : results) {
            String caseId = String.valueOf(asMap(result.get("case")).getOrDefault("case_id", ""));
            if (!caseId.isEmpty()) {
                byCase.put(caseId, result);
            }
        }
        return byCase;
    }

    private static double rate(int passes, int total) {
        return total == 0 ? 0.0 : (double) passes / total;
    }

    private static List<Map<String, Object>> resultsOf(Map<String, Object> summary) {
        List<Map<String, Object>> results = new ArrayList<>();
        for (Object raw : asList(summary.get("results"))) {
            results.add(asMap(raw));
        }
        return results;
    }

    /**
     * Recomputes the counters from the case rows rather than trusting a hand-edited summary.
     *
     * <p>{@code results.json} always carries both; a caller who assembled a summary or edited one
     * should still get the same verdict as the rows imply.
     */
    private static Map<String, Object> normalizeSummary(Map<String, Object> summary) {
        List<Map<String, Object>> results = resultsOf(summary);
        if (results.isEmpty()) {
            return summary;
        }
        int hardFailures = 0;
        int softWarnings = 0;
        for (Map<String, Object> result : results) {
            if (!Boolean.TRUE.equals(result.get("hard_pass"))) {
                hardFailures++;
            }
            Object softWarningsValue = result.get("soft_warning_count");
            if (softWarningsValue instanceof Number number) {
                softWarnings += number.intValue();
            }
        }
        Map<String, Object> normalized = new LinkedHashMap<>(summary);
        normalized.put("case_count", results.size());
        normalized.put("hard_failures", hardFailures);
        normalized.put("soft_warnings", softWarnings);
        Object rawStatus = summary.get("status");
        boolean recomputable = rawStatus == null
                || "passed".equals(rawStatus)
                || "failed".equals(rawStatus);
        normalized.put(
                "status",
                recomputable ? (hardFailures == 0 ? "passed" : "failed") : rawStatus);
        return normalized;
    }

    private static boolean incomplete(Map<String, Object> summary) {
        String status = String.valueOf(summary.get("status"));
        if ("budget_exhausted".equals(status) || "running".equals(status) || "cancelled".equals(status)) {
            return true;
        }
        Object skipped = summary.get("skipped_case_count");
        if (skipped instanceof Number number && number.intValue() > 0) {
            return true;
        }
        Object requested = summary.get("requested_case_count");
        Object completed = summary.get("case_count");
        return requested instanceof Number expected
                && completed instanceof Number actual
                && actual.intValue() < expected.intValue();
    }

    private static Double number(Object value) {
        return value instanceof Number number && Double.isFinite(number.doubleValue())
                ? number.doubleValue()
                : null;
    }

    private static final class Slice {
        private int cases;
        private int baselinePasses;
        private int candidatePasses;
        private int regressions;
        private int criticalRegressions;
    }
}
