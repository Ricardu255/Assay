package io.assay.evolve;

import io.assay.model.MetricObjective;
import io.assay.model.Values;
import io.assay.report.MetricSummary;
import io.assay.report.RuleStats;
import io.assay.report.RunMetrics;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** Per-run metric aggregation and scenario/rule deltas shared by evolution and release comparison. */
public final class MetricStats {

    private MetricStats() {
    }

    /** Per-metric summary of one run, including every configured objective. */
    public static Map<String, Object> summarizeMetrics(
            Map<String, Object> summary, List<MetricObjective> objectives) {
        List<Object> results = Values.asList(summary.get("results"));
        int caseCount = results.size();
        List<Double> latencies = new ArrayList<>();
        List<Double> steps = new ArrayList<>();
        for (Object rawResult : results) {
            Map<String, Object> trace = Values.asMap(Values.asMap(rawResult).get("trace"));
            Double latency = traceMetric(trace, "latency_ms");
            Double stepCount = traceMetric(trace, "steps");
            if (latency != null && Double.isFinite(latency)) {
                latencies.add(latency);
            }
            if (stepCount != null && Double.isFinite(stepCount)) {
                steps.add(stepCount);
            }
        }

        Map<String, Object> coverage = new LinkedHashMap<>();
        coverage.put("latency_ms", EvolutionSupport.coverage(latencies.size(), caseCount));
        coverage.put("steps", EvolutionSupport.coverage(steps.size(), caseCount));
        Map<String, Object> efficiency = new LinkedHashMap<>();
        for (String metric : List.of("llm_calls", "input_tokens", "output_tokens", "total_tokens", "cost_usd")) {
            List<Double> values = new ArrayList<>();
            for (Object rawResult : results) {
                Object trace = Values.asMap(rawResult).get("trace");
                Double value = traceMetric(
                        trace instanceof Map ? Values.asMap(trace) : Map.of(), metric);
                if (value != null && Double.isFinite(value)) {
                    values.add(value);
                }
            }
            efficiency.put("mean_" + metric, aggregate(values, "mean"));
            coverage.put(metric, EvolutionSupport.coverage(values.size(), caseCount));
        }

        Map<String, Object> objectiveValues = new LinkedHashMap<>();
        Map<String, Object> objectiveCoverage = new LinkedHashMap<>();
        for (MetricObjective objective : objectives) {
            List<Double> samples = objectiveSamples(summary, objective);
            objectiveValues.put(
                    objective.name(),
                    samples.size() == caseCount ? aggregate(samples, objective.aggregation()) : null);
            objectiveCoverage.put(objective.name(), EvolutionSupport.coverage(samples.size(), caseCount));
        }

        Map<String, Object> ruleStats = RuleStats.fromResults(results, caseCount);

        Map<String, Object> metrics = new LinkedHashMap<>();
        int hardFailures = Math.max(0, Math.min(caseCount, EvolutionSupport.intValue(summary.get("hard_failures"))));
        int hardPasses = caseCount - hardFailures;
        double[] passInterval = RunMetrics.wilson(hardPasses, caseCount);
        metrics.put("case_count", caseCount);
        metrics.put("hard_failures", summary.get("hard_failures"));
        metrics.put(
                "hard_pass_rate",
                caseCount == 0 ? 0.0 : (double) hardPasses / caseCount);
        metrics.put(
                "hard_pass_rate_confidence_95",
                caseCount == 0 ? null : List.of(passInterval[0], passInterval[1]));
        metrics.put("soft_warning_count", summary.get("soft_warnings"));
        metrics.put("mean_latency_ms", aggregate(latencies, "mean"));
        metrics.put("p95_latency_ms", aggregate(latencies, "p95"));
        metrics.put("mean_steps", aggregate(steps, "mean"));
        metrics.put("efficiency", efficiency);
        metrics.put("objectives", objectiveValues);
        metrics.put("rule_stats", ruleStats);
        metrics.put("metric_stats", MetricSummary.fromResults(results));
        metrics.put("metric_coverage", coverage);
        metrics.put("objective_coverage", objectiveCoverage);
        return metrics;
    }

    /** Per-scenario counts, so a gate can look at one slice instead of the average. */
    public static Map<String, Map<String, Object>> summarizeScenarios(Map<String, Object> summary) {
        Map<String, Map<String, Object>> scenarios = new LinkedHashMap<>();
        for (Object rawResult : Values.asList(summary.get("results"))) {
            Map<String, Object> result = Values.asMap(rawResult);
            String scenario = String.valueOf(
                    Values.asMap(result.get("case")).getOrDefault("scenario", "default"));
            Map<String, Object> metrics = scenarios.computeIfAbsent(scenario, key -> {
                Map<String, Object> fresh = new LinkedHashMap<>();
                fresh.put("case_count", 0);
                fresh.put("hard_failures", 0);
                fresh.put("soft_warning_count", 0);
                return fresh;
            });
            metrics.put("case_count", EvolutionSupport.intValue(metrics.get("case_count")) + 1);
            metrics.put(
                    "hard_failures",
                    EvolutionSupport.intValue(metrics.get("hard_failures"))
                            + (Boolean.TRUE.equals(result.get("hard_pass")) ? 0 : 1));
            metrics.put(
                    "soft_warning_count",
                    EvolutionSupport.intValue(metrics.get("soft_warning_count"))
                            + EvolutionSupport.intValue(result.get("soft_warning_count")));
        }
        for (Map<String, Object> metrics : scenarios.values()) {
            int count = EvolutionSupport.intValue(metrics.get("case_count"));
            metrics.put(
                    "hard_pass_rate",
                    count == 0
                            ? 0.0
                            : (double) (count - EvolutionSupport.intValue(metrics.get("hard_failures"))) / count);
        }
        return scenarios;
    }

    public static Map<String, Object> compareScenarios(
            Map<String, Object> baseline, Map<String, Object> candidate) {
        Map<String, Map<String, Object>> baselineScenarios = summarizeScenarios(baseline);
        Map<String, Map<String, Object>> candidateScenarios = summarizeScenarios(candidate);
        Map<String, Object> comparisons = new LinkedHashMap<>();
        Set<String> names = new TreeSet<>(baselineScenarios.keySet());
        names.addAll(candidateScenarios.keySet());
        for (String scenario : names) {
            Map<String, Object> baselineMetrics = baselineScenarios.get(scenario);
            Map<String, Object> candidateMetrics = candidateScenarios.get(scenario);
            Map<String, Object> comparison = new LinkedHashMap<>();
            comparison.put("baseline", baselineMetrics);
            comparison.put("candidate", candidateMetrics);
            if (baselineMetrics != null && candidateMetrics != null) {
                comparison.put(
                        "hard_pass_rate_delta",
                        EvolutionSupport.doubleValue(candidateMetrics.get("hard_pass_rate"))
                                - EvolutionSupport.doubleValue(baselineMetrics.get("hard_pass_rate")));
                comparison.put(
                        "soft_warning_delta",
                        EvolutionSupport.intValue(candidateMetrics.get("soft_warning_count"))
                                - EvolutionSupport.intValue(baselineMetrics.get("soft_warning_count")));
            }
            comparisons.put(scenario, comparison);
        }
        return comparisons;
    }

    static Map<String, Object> compareRuleStats(
            Map<String, Object> baseline, Map<String, Object> candidate) {
        Set<String> names = new TreeSet<>(baseline.keySet());
        names.addAll(candidate.keySet());
        Map<String, Object> result = new LinkedHashMap<>();
        for (String name : names) {
            Map<String, Object> left = Values.asMap(baseline.get(name));
            Map<String, Object> right = Values.asMap(candidate.get(name));
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("baseline", left.isEmpty() ? null : left);
            row.put("candidate", right.isEmpty() ? null : right);
            Object leftRate = left.get("pass_rate");
            Object rightRate = right.get("pass_rate");
            row.put(
                    "pass_rate_delta",
                    leftRate instanceof Number leftValue && rightRate instanceof Number rightValue
                            ? rightValue.doubleValue() - leftValue.doubleValue()
                            : null);
            result.put(name, row);
        }
        return result;
    }

    /** Reads one numeric metric out of a normalized trace; the extractor is shared with run reports. */
    static Double traceMetric(Map<String, Object> trace, String metric) {
        return RunMetrics.traceMetric(trace, metric);
    }

    private static List<Double> objectiveSamples(Map<String, Object> summary, MetricObjective objective) {
        List<Object> results = Values.asList(summary.get("results"));
        List<Double> values = new ArrayList<>();
        for (Object rawResult : results) {
            Map<String, Object> result = Values.asMap(rawResult);
            Object traceValue = result.get("trace");
            Map<String, Object> trace = traceValue instanceof Map ? Values.asMap(traceValue) : Map.of();
            Map<String, Object> builtins = new LinkedHashMap<>();
            builtins.put("hard_pass", Boolean.TRUE.equals(result.get("hard_pass")) ? 1.0 : 0.0);
            builtins.put("soft_warning_count", (double) EvolutionSupport.intValue(result.get("soft_warning_count")));
            for (String metric : List.of(
                    "latency_ms",
                    "duration_ms",
                    "steps",
                    "model_calls",
                    "llm_calls",
                    "input_tokens",
                    "output_tokens",
                    "total_tokens",
                    "tokens",
                    "cost_usd")) {
                Double value = traceMetric(trace, metric);
                if (value != null) {
                    builtins.put(metric, value);
                }
            }
            Object value = builtins.get(objective.metric());
            if (value == null) {
                value = metricScore(result, objective.metric());
            }
            if (value == null) {
                value = io.assay.rules.ValueOps.readPath(result, objective.metric());
                if (value == io.assay.rules.ValueOps.MISSING) {
                    value = null;
                }
            }
            if (value instanceof Number number && Double.isFinite(number.doubleValue())) {
                values.add(number.doubleValue());
            }
        }
        return values;
    }

    /**
     * Reads a scored metric from one result. {@code metric:<name>} is the explicit form; a bare name
     * also works when it does not collide with a built-in objective.
     */
    private static Double metricScore(Map<String, Object> result, String objectiveMetric) {
        String wanted = objectiveMetric.startsWith("metric:")
                ? objectiveMetric.substring("metric:".length())
                : objectiveMetric;
        for (Object raw : Values.asList(result.get("metrics"))) {
            Map<String, Object> metric = Values.asMap(raw);
            if (!wanted.equals(String.valueOf(metric.get("name")))) {
                continue;
            }
            String status = String.valueOf(metric.getOrDefault("status", ""));
            if (!"pass".equalsIgnoreCase(status) && !"fail".equalsIgnoreCase(status)) {
                return null;
            }
            Object score = metric.get("score");
            return score instanceof Number number && Double.isFinite(number.doubleValue())
                    ? number.doubleValue()
                    : null;
        }
        return null;
    }

    /** Per-metric pass-rate and mean-score deltas, mirroring the rule delta shape. */
    public static Map<String, Object> compareMetricStats(
            Map<String, Object> baseline, Map<String, Object> candidate) {
        Set<String> names = new TreeSet<>(baseline.keySet());
        names.addAll(candidate.keySet());
        Map<String, Object> result = new LinkedHashMap<>();
        for (String name : names) {
            Map<String, Object> left = Values.asMap(baseline.get(name));
            Map<String, Object> right = Values.asMap(candidate.get(name));
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("baseline", left.isEmpty() ? null : left);
            row.put("candidate", right.isEmpty() ? null : right);
            row.put("pass_rate_delta", delta(left.get("pass_rate"), right.get("pass_rate")));
            row.put("mean_score_delta", delta(left.get("mean_score"), right.get("mean_score")));
            result.put(name, row);
        }
        return result;
    }

    private static Double delta(Object baseline, Object candidate) {
        if (baseline instanceof Number left && candidate instanceof Number right) {
            return right.doubleValue() - left.doubleValue();
        }
        return null;
    }

    static Double aggregate(List<Double> values, String aggregation) {
        return RunMetrics.aggregate(values, aggregation);
    }

    /**
     * Linear-interpolated percentile, so a small sample still produces a defined value instead of an
     * index error. The sample count is reported separately through metric coverage.
     */
    static Double percentile(List<Double> values, double fraction) {
        return RunMetrics.percentile(values, fraction);
    }
}
