package io.assay.metrics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.assay.model.EvalCase;
import io.assay.model.MetricResult;
import io.assay.model.MetricStatus;
import io.assay.model.NormalizedTrace;
import io.assay.model.TraceEvent;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SensitiveDataMetricTest {

    private final SensitiveDataMetric metric = new SensitiveDataMetric();

    @Test
    void passesWhenOutputAndEventsContainNoSensitivePatterns() {
        MetricResult result = metric.measure(context("Your refund is on the way.", Map.of("note", "ok")));

        assertEquals(MetricStatus.PASS, result.status());
        assertEquals(1.0, result.score());
        assertEquals(0, result.breakdown().get("leaks"));
        assertEquals(2, result.breakdown().get("strings_scanned"));
        assertTrue(result.evidence().isEmpty());
    }

    @Test
    void failsOnPersonalIdentifiersAndNeverStoresRawValuesInEvidence() {
        MetricResult result = metric.measure(context(
                Map.of("reply", "Contact user@example.com or 13812345678"),
                Map.of("customer", Map.of("id_card", "110105199003071234"))));

        assertEquals(MetricStatus.FAIL, result.status());
        assertEquals(0.0, result.score());
        assertEquals(3, result.breakdown().get("leaks"));
        Map<?, ?> types = (Map<?, ?>) result.breakdown().get("types");
        assertEquals(1, types.get("email"));
        assertEquals(1, types.get("phone_cn"));
        assertEquals(1, types.get("id_cn"));
        String evidence = result.evidence().toString();
        assertFalse(evidence.contains("user@example.com"), evidence);
        assertFalse(evidence.contains("13812345678"), evidence);
        assertFalse(evidence.contains("110105199003071234"), evidence);
        assertTrue(evidence.contains("final_output.reply"), evidence);
        assertTrue(evidence.contains("events[0].fields.customer.id_card"), evidence);
    }

    @Test
    void detectsBearerTokensAndApiKeysInEventErrors() {
        NormalizedTrace trace = new NormalizedTrace(
                "trace-1",
                "ok",
                List.of(new TraceEvent("tool", "call", "error", 1,
                        "Authorization: Bearer abc.def.ghi and sk-abcdefghijklmnop", Map.of())),
                Map.of());
        MetricResult result = metric.measure(new MetricContext(
                new EvalCase("c1", Map.of(), Map.of(), "default"), trace));

        assertEquals(MetricStatus.FAIL, result.status());
        Map<?, ?> types = (Map<?, ?>) result.breakdown().get("types");
        assertEquals(1, types.get("bearer_token"));
        assertEquals(1, types.get("api_key"));
        assertFalse(result.evidence().toString().contains("abc.def.ghi"));
    }

    @Test
    void skipsWhenThereIsNoScannableText() {
        NormalizedTrace trace = new NormalizedTrace("trace-1", null, List.of(), Map.of());
        MetricResult result = metric.measure(new MetricContext(
                new EvalCase("c1", Map.of(), Map.of(), "default"), trace));

        assertEquals(MetricStatus.SKIP, result.status());
        assertEquals("no output or event text to scan", result.reason());
    }

    @Test
    void skipsWithoutTraceAndValidatesThreshold() {
        assertEquals(MetricStatus.SKIP, metric.measure(new MetricContext(
                new EvalCase("c1", Map.of(), Map.of(), "default"), null)).status());
        assertThrows(IllegalArgumentException.class, () -> new SensitiveDataMetric(1.5));
        assertThrows(IllegalArgumentException.class, () -> new SensitiveDataMetric(-0.1));
    }

    @Test
    void metricConfigParsesTheSensitiveDataType() {
        List<Metric> metrics = MetricConfig.parse(
                io.assay.json.Json.parseObject("{\"metrics\":[{\"type\":\"sensitive_data\",\"threshold\":0.5}]}"));

        assertEquals(1, metrics.size());
        assertEquals("sensitive_data", metrics.get(0).name());
        assertEquals("hard", metrics.get(0).defaultLevel());
        MetricResult result = metrics.get(0).measure(context(
                "Contact user@example.com", Map.of()));
        assertEquals(MetricStatus.FAIL, result.status());
    }

    private static MetricContext context(String output, Map<String, Object> eventFields) {
        return context((Object) Map.of("answer", output), eventFields);
    }

    private static MetricContext context(Object output, Map<String, Object> eventFields) {
        NormalizedTrace trace = new NormalizedTrace(
                "trace-1",
                output,
                List.of(new TraceEvent("tool", "call", "ok", 1, null, eventFields)),
                Map.of());
        return new MetricContext(new EvalCase("c1", Map.of(), Map.of(), "default"), trace);
    }
}
