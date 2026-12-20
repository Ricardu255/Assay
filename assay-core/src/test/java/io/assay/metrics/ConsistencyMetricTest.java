package io.assay.metrics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.assay.json.Json;
import io.assay.model.EvalCase;
import io.assay.model.MetricResult;
import io.assay.model.MetricStatus;
import io.assay.model.NormalizedTrace;
import io.assay.model.TraceEvent;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ConsistencyMetricTest {

    private final ConsistencyMetric metric = new ConsistencyMetric();

    @Test
    void passesWhenAllTracesShareOutputAndSteps() {
        MetricContext context = context(trace("ok", "route"), trace("ok", "route"), trace("ok", "route"));

        MetricResult result = metric.measure(context);

        assertEquals(MetricStatus.PASS, result.status());
        assertEquals(1.0, result.score());
        assertEquals(3, result.breakdown().get("traces"));
        assertEquals(1.0, result.breakdown().get("output_agreement"));
        assertEquals(1.0, result.breakdown().get("step_agreement"));
        assertTrue(result.evidence().isEmpty());
    }

    @Test
    void scoresPartialAgreementWhenOutputOrStepsDiverge() {
        MetricContext context = context(trace("ok", "route"), trace("different", "route"));

        MetricResult result = metric.measure(context);

        assertEquals(MetricStatus.FAIL, result.status());
        assertEquals(0.75, result.score(), 1e-9);
        assertEquals(0.5, result.breakdown().get("output_agreement"));
        assertEquals(1.0, result.breakdown().get("step_agreement"));
        assertEquals("final_output", result.evidence().get(0).get("field"));
        assertEquals(1, result.evidence().get(0).get("trace_index"));
    }

    @Test
    void penalizesStepDivergenceIndependentlyFromOutput() {
        MetricContext context = context(trace("ok", "route"), trace("ok", "fallback"));

        MetricResult result = metric.measure(context);

        assertEquals(MetricStatus.FAIL, result.status());
        assertEquals(0.75, result.score(), 1e-9);
        assertEquals("steps", result.evidence().get(0).get("field"));
    }

    @Test
    void skipsWithFewerThanTwoTraces() {
        MetricContext context = context(trace("ok", "route"));

        MetricResult result = metric.measure(context);

        assertEquals(MetricStatus.SKIP, result.status());
        assertTrue(result.reason().contains("at least 2 traces"));
    }

    @Test
    void appliesARelaxedThresholdAndParsesConfig() {
        List<Metric> parsed = MetricConfig.parse(
                Json.parseObject("{\"metrics\":[{\"type\":\"consistency\",\"threshold\":0.5}]}"));
        MetricResult result = parsed.get(0).measure(context(trace("ok", "route"), trace("different", "fallback")));

        assertEquals("consistency", parsed.get(0).name());
        assertEquals("soft", parsed.get(0).defaultLevel());
        assertEquals(MetricStatus.PASS, result.status());
        assertEquals(0.5, result.score(), 1e-9);
        assertThrows(IllegalArgumentException.class, () -> new ConsistencyMetric(1.5));
        assertThrows(IllegalArgumentException.class, () -> new ConsistencyMetric(-0.1));
    }

    private static MetricContext context(NormalizedTrace... traces) {
        return new MetricContext(
                new EvalCase("c1", Map.of(), Map.of(), "default"),
                traces[0],
                List.of(traces));
    }

    private static NormalizedTrace trace(Object output, String action) {
        return new NormalizedTrace(
                "trace-" + output + "-" + action,
                output,
                List.of(
                        new TraceEvent("model", "plan", "ok", 1, null, Map.of()),
                        new TraceEvent("tool", action, "ok", 2, null, Map.of())),
                Map.of());
    }
}
