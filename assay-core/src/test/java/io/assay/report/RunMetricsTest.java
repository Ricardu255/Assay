package io.assay.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

class RunMetricsTest {

    @Test
    void summarizesOutcomeWithWilsonConfidenceInterval() {
        List<Object> results = List.of(
                Map.of("hard_pass", true),
                Map.of("hard_pass", true),
                Map.of("hard_pass", false, "soft_warning_count", 2, "error", "adapter failed"),
                Map.of("hard_pass", true, "soft_warning_count", 1));

        Map<String, Object> outcome = map(map(RunMetrics.summarize(results)).get("outcome"));

        assertEquals(4, outcome.get("case_count"));
        assertEquals(3, outcome.get("hard_passes"));
        assertEquals(1, outcome.get("hard_failures"));
        assertEquals(0.75, (double) outcome.get("hard_pass_rate"), 1e-9);
        List<?> interval = (List<?>) outcome.get("hard_pass_rate_confidence_95");
        assertEquals(2, interval.size());
        assertTrue(((Number) interval.get(0)).doubleValue() < 0.75);
        assertTrue(((Number) interval.get(1)).doubleValue() > 0.75);
        assertEquals(3, outcome.get("soft_warnings"));
        assertEquals(2, outcome.get("cases_with_soft_warnings"));
        assertEquals(1, outcome.get("execution_errors"));
        assertEquals(0.25, (double) outcome.get("execution_error_rate"), 1e-9);
    }

    @Test
    void emptyResultsKeepRatesAndIntervalsMissing() {
        Map<String, Object> outcome = map(RunMetrics.summarize(List.of()).get("outcome"));

        assertEquals(0, outcome.get("case_count"));
        assertNull(outcome.get("hard_pass_rate"));
        assertNull(outcome.get("hard_pass_rate_confidence_95"));
        assertNull(outcome.get("execution_error_rate"));
    }

    @Test
    void extractsBehaviorAndEfficiencyWithExplicitCoverage() {
        Map<String, Object> events = new LinkedHashMap<>();
        events.put("events", List.of(
                Map.of("module", "model", "action", "call_start", "status", "ok", "duration_ms", 10),
                Map.of("module", "tool", "action", "call_start", "status", "ok", "duration_ms", 20),
                Map.of("module", "tool", "action", "call_start", "status", "error",
                        "error", "timeout", "duration_ms", 5),
                Map.of("module", "agent", "action", "retry_request", "status", "ok", "duration_ms", 1)));
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("latency_ms", 100);
        fields.put("input_tokens", 60);
        fields.put("output_tokens", 40);
        fields.put("cost_usd", 0.002);
        events.put("fields", fields);

        List<Object> results = List.of(
                Map.of("hard_pass", true, "trace", events),
                Map.of("hard_pass", false, "error", "adapter failed"));

        Map<String, Object> summary = RunMetrics.summarize(results);
        Map<String, Object> behavior = map(summary.get("behavior"));
        Map<String, Object> efficiency = map(summary.get("efficiency"));

        Map<String, Object> latency = map(behavior.get("latency_ms"));
        assertEquals(1, latency.get("samples"));
        assertEquals(1, latency.get("missing"));
        assertEquals(2, latency.get("case_count"));
        assertEquals(100.0, (double) latency.get("mean"), 1e-9);

        assertEquals(1.0, (double) map(behavior.get("model_calls")).get("total"), 1e-9);
        assertEquals(2.0, (double) map(behavior.get("tool_calls")).get("total"), 1e-9);
        assertEquals(4.0, (double) map(behavior.get("steps")).get("total"), 1e-9);
        assertEquals(1, behavior.get("tool_errors"));
        assertEquals(1, behavior.get("cases_with_tool_errors"));
        assertEquals(0.5, (double) behavior.get("tool_error_rate"), 1e-9);
        assertEquals(1, behavior.get("event_errors"));
        assertEquals(1, behavior.get("cases_with_event_errors"));
        assertEquals(1, behavior.get("retry_events"));
        assertEquals(1, behavior.get("cases_with_retries"));

        Map<String, Object> input = map(efficiency.get("input_tokens"));
        assertEquals(1, input.get("samples"));
        assertEquals(60.0, (double) input.get("total"), 1e-9);
        Map<String, Object> total = map(efficiency.get("total_tokens"));
        assertEquals(100.0, (double) total.get("mean"), 1e-9);
        assertEquals(0.002, (double) map(efficiency.get("cost_usd")).get("total"), 1e-9);
    }

    @Test
    void missingTraceNeverBecomesZeroLatencyOrZeroCost() {
        Map<String, Object> summary = RunMetrics.summarize(List.of(Map.of("hard_pass", false)));
        Map<String, Object> behavior = map(summary.get("behavior"));
        Map<String, Object> efficiency = map(summary.get("efficiency"));
        Map<String, Object> latency = map(behavior.get("latency_ms"));

        assertEquals(0, latency.get("samples"));
        assertEquals(1, latency.get("missing"));
        assertNull(latency.get("mean"));
        assertNull(latency.get("total"));
        assertNull(behavior.get("tool_error_rate"));
        assertNull(map(efficiency.get("cost_usd")).get("mean"));
        assertNull(map(efficiency.get("cost_usd")).get("total"));
    }

    @Test
    void measuredZeroStaysDistinctFromMissingData() {
        Map<String, Object> trace = Map.of("fields", Map.of("cost_usd", 0), "events", List.of());
        Map<String, Object> summary = RunMetrics.summarize(List.of(Map.of("hard_pass", true, "trace", trace)));
        Map<String, Object> behavior = map(summary.get("behavior"));
        Map<String, Object> efficiency = map(summary.get("efficiency"));

        assertEquals(0.0, (double) map(behavior.get("latency_ms")).get("mean"), 1e-9);
        assertEquals(1, map(behavior.get("latency_ms")).get("samples"));
        assertEquals(0.0, (double) map(efficiency.get("cost_usd")).get("mean"), 1e-9);
        assertEquals(1, map(efficiency.get("cost_usd")).get("samples"));
    }

    @Test
    void traceMetricRecognizesAttachedMultiAgentCountersAndEventContract() {
        Map<String, Object> attached = Map.of(
                "fields", Map.of("metrics", Map.of("model_calls", 3, "tool_calls", 5)),
                "events", List.of());
        assertEquals(3.0, RunMetrics.traceMetric(attached, "model_calls"), 1e-9);
        assertEquals(5.0, RunMetrics.traceMetric(attached, "tool_calls"), 1e-9);

        Map<String, Object> fromEvents = Map.of(
                "fields", Map.of(),
                "events", List.of(
                        Map.of("module", "model", "action", "call_start", "duration_ms", 12),
                        Map.of("module", "tool", "action", "call_start", "duration_ms", 3),
                        Map.of("module", "Tool", "action", "search", "duration_ms", 4)));
        assertEquals(1.0, RunMetrics.traceMetric(fromEvents, "model_calls"), 1e-9);
        assertEquals(1.0, RunMetrics.traceMetric(fromEvents, "tool_calls"), 1e-9);
        assertEquals(19.0, RunMetrics.traceMetric(fromEvents, "latency_ms"), 1e-9);
        assertEquals(3.0, RunMetrics.traceMetric(fromEvents, "steps"), 1e-9);
    }

    @Test
    void derivesMacroPassRatePerSuccessCostAndConsistencyRate() {
        Map<String, Object> passA = Map.of(
                "hard_pass", true,
                "case", Map.of("scenario", "routing"),
                "trace", Map.of("fields", Map.of(
                        "latency_ms", 100, "input_tokens", 60, "output_tokens", 40, "cost_usd", 0.01)));
        Map<String, Object> failA = Map.of(
                "hard_pass", false,
                "case", Map.of("scenario", "routing"),
                "trace", Map.of("fields", Map.of(
                        "latency_ms", 300, "input_tokens", 60, "output_tokens", 40, "cost_usd", 0.02)));
        Map<String, Object> passB = Map.of(
                "hard_pass", true,
                "case", Map.of("scenario", "billing", "metadata", Map.of("consistency_runs", 3)),
                "checks", List.of(Map.of("layer", "consistency", "passed", false)),
                "trace", Map.of("fields", Map.of(
                        "latency_ms", 200, "input_tokens", 100, "output_tokens", 50, "cost_usd", 0.02)));

        Map<String, Object> summary = RunMetrics.summarize(List.of(passA, failA, passB));
        Map<String, Object> outcome = map(summary.get("outcome"));
        Map<String, Object> efficiency = map(summary.get("efficiency"));
        Map<String, Object> perSuccess = map(efficiency.get("per_success"));
        Map<String, Object> reliability = map(summary.get("reliability"));

        assertEquals(2, outcome.get("scenario_count"));
        assertEquals(0.5 + 1.0, ((Number) outcome.get("macro_hard_pass_rate")).doubleValue() * 2, 1e-9);
        assertEquals(2, perSuccess.get("hard_passes"));
        assertEquals((100.0 + 100.0 + 150.0) / 2, ((Number) perSuccess.get("tokens_per_success")).doubleValue(), 1e-9);
        assertEquals((0.01 + 0.02 + 0.02) / 2, ((Number) perSuccess.get("cost_per_success_usd")).doubleValue(), 1e-9);
        assertEquals(195.0, ((Number) perSuccess.get("p95_latency_success_ms")).doubleValue(), 1e-9);
        assertEquals(2, perSuccess.get("success_latency_samples"));
        assertEquals(1, reliability.get("consistency_checked_cases"));
        assertEquals(1, reliability.get("inconsistent_cases"));
        assertEquals(0.0, ((Number) reliability.get("consistency_rate")).doubleValue(), 1e-9);
    }

    @Test
    void percentileAndAggregateGuardEmptyAndOverflow() {
        assertEquals(9.55, RunMetrics.aggregate(List.of(1.0, 10.0), "p95"), 1e-9);
        assertEquals(5.0, RunMetrics.aggregate(List.of(5.0), "p95"), 1e-9);
        assertNull(RunMetrics.aggregate(List.of(), "p95"));
        assertNull(RunMetrics.aggregate(List.of(1e308, 1e308), "sum"));
        assertNotNull(RunMetrics.percentile(List.of(1.0, 2.0, 3.0), 0.5));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return (Map<String, Object>) value;
    }
}
