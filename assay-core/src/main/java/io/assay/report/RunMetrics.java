package io.assay.report;

import static io.assay.model.Values.asList;
import static io.assay.model.Values.asMap;
import io.assay.model.Values;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Quantifies one run across outcome, behavior, and efficiency.
 *
 * <p>Every number is paired with its coverage ({@code samples}, {@code missing}, {@code case_count})
 * so an absent trace is never reported as zero latency or zero cost. The same extraction helpers are
 * shared with evolution and comparison reports, which keeps run and version numbers consistent.
 */
public final class RunMetrics {

    /** Two-sided 95% normal quantile used by the Wilson score interval. */
    private static final double Z_95 = 1.959963984540054;

    private RunMetrics() {
    }

    /** Summarizes all results of one run into outcome, behavior, and efficiency sections. */
    public static Map<String, Object> summarize(List<Object> results) {
        List<Object> rows = results == null ? List.of() : results;
        int caseCount = rows.size();
        int hardPasses = 0;
        int softWarnings = 0;
        int casesWithSoftWarnings = 0;
        int executionErrors = 0;
        int toolErrorEvents = 0;
        int casesWithToolErrors = 0;
        int deniedToolEvents = 0;
        int retryEvents = 0;
        int casesWithRetries = 0;
        int eventErrors = 0;
        int casesWithEventErrors = 0;
        List<Double> latencies = new ArrayList<>();
        List<Double> steps = new ArrayList<>();
        List<Double> modelCalls = new ArrayList<>();
        List<Double> toolCalls = new ArrayList<>();
        List<Double> inputTokens = new ArrayList<>();
        List<Double> outputTokens = new ArrayList<>();
        List<Double> totalTokens = new ArrayList<>();
        List<Double> costs = new ArrayList<>();

        for (Object rawResult : rows) {
            Map<String, Object> result = asMap(rawResult);
            if (Boolean.TRUE.equals(result.get("hard_pass"))) {
                hardPasses++;
            }
            int warnings = Values.toInt(result.get("soft_warning_count"), 0);
            softWarnings += warnings;
            if (warnings > 0) {
                casesWithSoftWarnings++;
            }
            Object error = result.get("error");
            if (error != null && !String.valueOf(error).isBlank()) {
                executionErrors++;
            }

            Map<String, Object> trace = result.get("trace") instanceof Map<?, ?>
                    ? asMap(result.get("trace"))
                    : Map.of();
            addIfPresent(latencies, traceMetric(trace, "latency_ms"));
            addIfPresent(steps, traceMetric(trace, "steps"));
            addIfPresent(modelCalls, traceMetric(trace, "model_calls"));
            addIfPresent(toolCalls, traceMetric(trace, "tool_calls"));
            Double input = traceMetric(trace, "input_tokens");
            Double output = traceMetric(trace, "output_tokens");
            addIfPresent(inputTokens, input);
            addIfPresent(outputTokens, output);
            Double total = traceMetric(trace, "total_tokens");
            if (total == null && input != null && output != null) {
                total = input + output;
            }
            addIfPresent(totalTokens, total);
            addIfPresent(costs, traceMetric(trace, "cost_usd"));

            if (trace.get("events") instanceof List<?>) {
                boolean caseEventError = false;
                boolean caseToolError = false;
                boolean caseRetry = false;
                for (Object rawEvent : asList(trace.get("events"))) {
                    Map<String, Object> event = asMap(rawEvent);
                    String module = Values.trimmedText(event.get("module")).toLowerCase(Locale.ROOT);
                    String action = Values.trimmedText(event.get("action")).toLowerCase(Locale.ROOT);
                    if (isFailedEvent(event)) {
                        eventErrors++;
                        caseEventError = true;
                        if ("tool".equals(module)) {
                            toolErrorEvents++;
                            caseToolError = true;
                        }
                    }
                    if (action.contains("retry")) {
                        retryEvents++;
                        caseRetry = true;
                    }
                    if ("all_tools_denied".equals(action)) {
                        deniedToolEvents++;
                    }
                }
                if (caseEventError) {
                    casesWithEventErrors++;
                }
                if (caseToolError) {
                    casesWithToolErrors++;
                }
                if (caseRetry) {
                    casesWithRetries++;
                }
            }
        }

        double[] interval = wilson(hardPasses, caseCount);
        Map<String, Object> outcome = new LinkedHashMap<>();
        outcome.put("case_count", caseCount);
        outcome.put("hard_passes", hardPasses);
        outcome.put("hard_failures", caseCount - hardPasses);
        outcome.put("hard_pass_rate", ratio(hardPasses, caseCount));
        outcome.put("hard_pass_rate_confidence_95",
                caseCount == 0 ? null : List.of(interval[0], interval[1]));
        Map<String, Object> scenario = scenarioSummary(rows);
        outcome.put("scenario_count", scenario.get("scenario_count"));
        outcome.put("macro_hard_pass_rate", scenario.get("macro_hard_pass_rate"));
        outcome.put("soft_warnings", softWarnings);
        outcome.put("cases_with_soft_warnings", casesWithSoftWarnings);
        outcome.put("execution_errors", executionErrors);
        outcome.put("execution_error_rate", ratio(executionErrors, caseCount));

        Double observedToolCalls = sumFinite(toolCalls);
        Double toolErrorRate = observedToolCalls != null && observedToolCalls > 0
                ? Math.min(1.0, toolErrorEvents / observedToolCalls)
                : null;
        Map<String, Object> behavior = new LinkedHashMap<>();
        behavior.put("latency_ms", distribution(latencies, caseCount));
        behavior.put("steps", distribution(steps, caseCount));
        behavior.put("model_calls", distribution(modelCalls, caseCount));
        behavior.put("tool_calls", distribution(toolCalls, caseCount));
        behavior.put("tool_errors", toolErrorEvents);
        behavior.put("cases_with_tool_errors", casesWithToolErrors);
        behavior.put("tool_error_rate", toolErrorRate);
        behavior.put("denied_tool_events", deniedToolEvents);
        behavior.put("event_errors", eventErrors);
        behavior.put("cases_with_event_errors", casesWithEventErrors);
        behavior.put("retry_events", retryEvents);
        behavior.put("cases_with_retries", casesWithRetries);

        Map<String, Object> efficiency = new LinkedHashMap<>();
        efficiency.put("input_tokens", distribution(inputTokens, caseCount));
        efficiency.put("output_tokens", distribution(outputTokens, caseCount));
        efficiency.put("total_tokens", distribution(totalTokens, caseCount));
        efficiency.put("cost_usd", distribution(costs, caseCount));
        efficiency.put("per_success", successEfficiency(rows, hardPasses));

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("outcome", outcome);
        summary.put("behavior", behavior);
        summary.put("efficiency", efficiency);
        summary.put("reliability", reliability(rows));
        return summary;
    }

    /** Case-weighted (micro) is in outcome; this adds the equal-scenario macro pass rate. */
    private static Map<String, Object> scenarioSummary(List<Object> rows) {
        Map<String, int[]> counts = new LinkedHashMap<>();
        for (Object rawResult : rows) {
            Map<String, Object> result = asMap(rawResult);
            Map<String, Object> evalCase = asMap(result.get("case"));
            String scenario = Values.trimmedText(evalCase.get("scenario"));
            if (scenario.isEmpty()) {
                scenario = "default";
            }
            int[] pair = counts.computeIfAbsent(scenario, ignored -> new int[2]);
            pair[0]++;
            if (Boolean.TRUE.equals(result.get("hard_pass"))) {
                pair[1]++;
            }
        }
        double sum = 0;
        for (int[] pair : counts.values()) {
            sum += (double) pair[1] / pair[0];
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("scenario_count", counts.size());
        summary.put("macro_hard_pass_rate", counts.isEmpty() ? null : sum / counts.size());
        return summary;
    }

    /** Cost and Token totals divided by hard passes, plus P95 latency over successful cases. */
    private static Map<String, Object> successEfficiency(List<Object> rows, int hardPasses) {
        List<Double> tokens = new ArrayList<>();
        List<Double> costs = new ArrayList<>();
        List<Double> successLatencies = new ArrayList<>();
        for (Object rawResult : rows) {
            Map<String, Object> result = asMap(rawResult);
            Map<String, Object> trace = result.get("trace") instanceof Map<?, ?>
                    ? asMap(result.get("trace"))
                    : Map.of();
            Double total = traceMetric(trace, "total_tokens");
            if (total == null) {
                Double input = traceMetric(trace, "input_tokens");
                Double output = traceMetric(trace, "output_tokens");
                total = input != null && output != null ? input + output : null;
            }
            addIfPresent(tokens, total);
            addIfPresent(costs, traceMetric(trace, "cost_usd"));
            if (Boolean.TRUE.equals(result.get("hard_pass"))) {
                addIfPresent(successLatencies, traceMetric(trace, "latency_ms"));
            }
        }
        Double tokenTotal = sumFinite(tokens);
        Double costTotal = sumFinite(costs);
        Map<String, Object> perSuccess = new LinkedHashMap<>();
        perSuccess.put("hard_passes", hardPasses);
        perSuccess.put(
                "tokens_per_success",
                hardPasses > 0 && tokenTotal != null ? tokenTotal / hardPasses : null);
        perSuccess.put(
                "cost_per_success_usd",
                hardPasses > 0 && costTotal != null ? costTotal / hardPasses : null);
        perSuccess.put("p95_latency_success_ms", aggregate(successLatencies, "p95"));
        perSuccess.put("success_latency_samples", successLatencies.size());
        return perSuccess;
    }

    /** Quantifies repeat-run agreement for cases that requested consistency checks. */
    private static Map<String, Object> reliability(List<Object> rows) {
        int checked = 0;
        int inconsistent = 0;
        for (Object rawResult : rows) {
            Map<String, Object> result = asMap(rawResult);
            Map<String, Object> evalCase = asMap(result.get("case"));
            Map<String, Object> metadata = asMap(evalCase.get("metadata"));
            boolean requested = Boolean.TRUE.equals(metadata.get("consistency_check"))
                    || Values.toInt(metadata.get("consistency_runs"), 1) > 1;
            if (!requested) {
                continue;
            }
            checked++;
            for (Object rawCheck : asList(result.get("checks"))) {
                Map<String, Object> check = asMap(rawCheck);
                if ("consistency".equals(check.get("layer")) && !Boolean.TRUE.equals(check.get("passed"))) {
                    inconsistent++;
                    break;
                }
            }
        }
        Map<String, Object> reliability = new LinkedHashMap<>();
        reliability.put("consistency_checked_cases", checked);
        reliability.put("inconsistent_cases", inconsistent);
        reliability.put(
                "consistency_rate",
                checked == 0 ? null : (double) (checked - inconsistent) / checked);
        return reliability;
    }

    /**
     * Reads one numeric signal from a normalized trace, or null when the trace does not carry it.
     *
     * <p>Standard contract events ({@code model/call_start}, {@code tool/call_start}) and the
     * {@code fields.metrics} counters written by adapters are both recognized, so custom and
     * AgentScope traces produce comparable numbers.
     */
    public static Double traceMetric(Map<String, Object> trace, String metric) {
        if (trace == null) {
            return null;
        }
        Map<String, Object> fields = asMap(trace.get("fields"));
        List<Object> events = trace.get("events") instanceof List<?> ? asList(trace.get("events")) : null;
        if ("latency_ms".equals(metric) || "duration_ms".equals(metric)) {
            return durationMetric(fields, events, metric);
        }
        if ("steps".equals(metric)) {
            return stepsMetric(fields, events);
        }
        if ("model_calls".equals(metric) || "llm_calls".equals(metric) || "llm_call_count".equals(metric)) {
            return countMetric(fields, events, metric, true);
        }
        if ("tool_calls".equals(metric)) {
            return countMetric(fields, events, metric, false);
        }
        String alias = "tokens".equals(metric) ? "total_tokens" : metric;
        if (fields.containsKey(alias)) {
            return numeric(fields.get(alias));
        }
        return fields.containsKey(metric) ? numeric(fields.get(metric)) : null;
    }

    private static Double durationMetric(
            Map<String, Object> fields, List<Object> events, String metric) {
        if (fields.containsKey(metric)) {
            return numeric(fields.get(metric));
        }
        if (events == null) {
            return null;
        }
        double total = 0;
        for (Object rawEvent : events) {
            Object duration = asMap(rawEvent).get("duration_ms");
            if (!(duration instanceof Number number) || !Double.isFinite(number.doubleValue())) {
                return null;
            }
            total += number.doubleValue();
        }
        return Double.isFinite(total) ? total : null;
    }

    private static Double stepsMetric(Map<String, Object> fields, List<Object> events) {
        if (fields.containsKey("steps")) {
            return numeric(fields.get("steps"));
        }
        return events == null ? null : (double) events.size();
    }

    private static Double countMetric(
            Map<String, Object> fields, List<Object> events, String metric, boolean model) {
        Double field = model
                ? firstNumeric(fields, metric, "model_calls", "llm_call_count")
                : numeric(fields.get("tool_calls"));
        if (field != null) {
            return field;
        }
        Double attached = numeric(asMap(fields.get("metrics")).get(model ? "model_calls" : "tool_calls"));
        if (attached != null) {
            return attached;
        }
        if (events == null) {
            return null;
        }
        int count = 0;
        for (Object rawEvent : events) {
            if (isCountedEvent(asMap(rawEvent), model)) {
                count++;
            }
        }
        return (double) count;
    }

    private static boolean isCountedEvent(Map<String, Object> event, boolean model) {
        String module = Values.trimmedText(event.get("module")).toLowerCase(Locale.ROOT);
        String action = Values.trimmedText(event.get("action")).toLowerCase(Locale.ROOT);
        if (!model) {
            return "tool".equals(module) && "call_start".equals(action);
        }
        String spanType = Values.trimmedText(asMap(event.get("fields")).get("span_type"))
                .toLowerCase(Locale.ROOT);
        boolean modelStart = ("model".equals(module) || "llm".equals(module))
                && ("call_start".equals(action) || "start".equals(action));
        return modelStart || "generation".equals(spanType) || "response".equals(spanType);
    }

    /** Wilson score interval, used so a small scenario sample is not read as a precise rate. */
    public static double[] wilson(int successes, int total) {
        if (total == 0) {
            return new double[] {0.0, 0.0};
        }
        double rate = (double) successes / total;
        double denominator = 1 + Z_95 * Z_95 / total;
        double centre = rate + Z_95 * Z_95 / (2.0 * total);
        double margin = Z_95 * Math.sqrt((rate * (1 - rate) + Z_95 * Z_95 / (4.0 * total)) / total);
        return new double[] {
            Math.max(0.0, (centre - margin) / denominator),
            Math.min(1.0, (centre + margin) / denominator)
        };
    }

    /** Aggregates a sample with the named strategy; overflow and empty samples stay missing. */
    public static Double aggregate(List<Double> values, String aggregation) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        double result = switch (aggregation) {
            case "sum" -> values.stream().mapToDouble(Double::doubleValue).sum();
            case "min" -> values.stream().mapToDouble(Double::doubleValue).min().orElse(0);
            case "max" -> values.stream().mapToDouble(Double::doubleValue).max().orElse(0);
            case "p50" -> percentile(values, 0.50);
            case "p95" -> percentile(values, 0.95);
            case "p99" -> percentile(values, 0.99);
            default -> values.stream().mapToDouble(Double::doubleValue).average().orElse(0);
        };
        return Double.isFinite(result) ? result : null;
    }

    /**
     * Linear-interpolated percentile, so a small sample still produces a defined value instead of an
     * index error. The sample count is reported separately through the distribution coverage.
     */
    public static Double percentile(List<Double> values, double fraction) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        List<Double> sorted = new ArrayList<>(values);
        sorted.sort(Double::compareTo);
        if (sorted.size() == 1) {
            return sorted.get(0);
        }
        double rank = fraction * (sorted.size() - 1);
        int lower = (int) Math.floor(rank);
        int upper = (int) Math.ceil(rank);
        if (lower == upper) {
            return sorted.get(lower);
        }
        double value = sorted.get(lower) * (1 - (rank - lower)) + sorted.get(upper) * (rank - lower);
        return Double.isFinite(value) ? value : null;
    }

    private static Map<String, Object> distribution(List<Double> values, int caseCount) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("samples", values.size());
        row.put("missing", Math.max(0, caseCount - values.size()));
        row.put("case_count", caseCount);
        row.put("mean", aggregate(values, "mean"));
        row.put("p50", aggregate(values, "p50"));
        row.put("p95", aggregate(values, "p95"));
        row.put("p99", aggregate(values, "p99"));
        row.put("min", aggregate(values, "min"));
        row.put("max", aggregate(values, "max"));
        row.put("total", sumFinite(values));
        return row;
    }

    private static boolean isFailedEvent(Map<String, Object> event) {
        Object error = event.get("error");
        if (error != null && !String.valueOf(error).isBlank()) {
            return true;
        }
        String status = Values.trimmedText(event.get("status")).toLowerCase(Locale.ROOT);
        return "error".equals(status) || "failed".equals(status) || "failure".equals(status);
    }

    private static Double firstNumeric(Map<String, Object> fields, String... names) {
        for (String name : names) {
            if (fields.containsKey(name)) {
                Double value = numeric(fields.get(name));
                if (value != null) {
                    return value;
                }
            }
        }
        return null;
    }

    private static Double numeric(Object value) {
        return value instanceof Number number && Double.isFinite(number.doubleValue())
                ? number.doubleValue()
                : null;
    }

    private static Double ratio(int numerator, int denominator) {
        return denominator == 0 ? null : (double) numerator / denominator;
    }

    private static void addIfPresent(List<Double> values, Double value) {
        if (value != null && Double.isFinite(value)) {
            values.add(value);
        }
    }

    private static Double sumFinite(List<Double> values) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        double total = 0;
        for (Double value : values) {
            total += value;
        }
        return Double.isFinite(total) ? total : null;
    }
}
