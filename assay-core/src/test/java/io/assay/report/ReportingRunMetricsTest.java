package io.assay.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.assay.json.Json;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

class ReportingRunMetricsTest {

    @Test
    void writesQuantifiedRunMetricsToJsonAndMarkdown(@TempDir Path outputDir) throws Exception {
        Map<String, Object> trace = new LinkedHashMap<>();
        trace.put("fields", Map.of("input_tokens", 100, "output_tokens", 20, "cost_usd", 0.001));
        trace.put("events", List.of(
                Map.of("module", "model", "action", "call_start", "status", "ok", "duration_ms", 120),
                Map.of("module", "tool", "action", "call_start", "status", "error",
                        "error", "timeout", "duration_ms", 30)));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("case", Map.of("case_id", "C1", "scenario", "smoke"));
        result.put("trace", trace);
        result.put("hard_pass", true);
        result.put("soft_warning_count", 0);
        result.put("checks", List.of());

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("run_id", "run-metrics");
        summary.put("suite", "smoke");
        summary.put("source", "test");
        summary.put("status", "passed");
        summary.put("case_count", 1);
        summary.put("hard_failures", 0);
        summary.put("soft_warnings", 0);
        summary.put("results", List.of(result));

        Reporting.writeRunArtifacts(summary, outputDir);

        Map<String, Object> results =
                Json.parseObject(Files.readString(outputDir.resolve("results.json")));
        Map<?, ?> runMetrics = (Map<?, ?>) results.get("run_metrics");
        Map<?, ?> behavior = (Map<?, ?>) runMetrics.get("behavior");
        assertEquals(1, ((Number) ((Map<?, ?>) behavior.get("latency_ms")).get("samples")).intValue());
        assertEquals(150.0, ((Number) ((Map<?, ?>) behavior.get("latency_ms")).get("mean")).doubleValue(), 1e-9);
        assertEquals(1, ((Number) behavior.get("tool_errors")).intValue());

        String report = Files.readString(outputDir.resolve("report.md"));
        assertTrue(report.contains("## Run metrics"), report);
        assertTrue(report.contains("Hard pass rate: 1/1 (100.0%"), report);
        assertTrue(report.contains("Macro pass rate: 100.0%"), report);
        assertTrue(report.contains("Consistency: 0 repeated-run case(s)"), report);
        assertTrue(report.contains("Per success: tokens 120.0"), report);
        assertTrue(report.contains("| Latency (ms) | 1/1 |"), report);
        assertTrue(report.contains("| Cost (USD) | 1/1 |"), report);

        Map<String, Object> scenarioStats =
                Json.parseObject(Files.readString(outputDir.resolve("scenario_stats.json")));
        Map<?, ?> scenario = (Map<?, ?>) ((Map<?, ?>) scenarioStats.get("scenarios")).get("smoke");
        assertEquals(150.0, ((Number) scenario.get("mean_latency_ms")).doubleValue(), 1e-9);
        assertEquals(120.0, ((Number) scenario.get("mean_total_tokens")).doubleValue(), 1e-9);
        assertEquals(0.001, ((Number) scenario.get("mean_cost_usd")).doubleValue(), 1e-9);
    }
}
