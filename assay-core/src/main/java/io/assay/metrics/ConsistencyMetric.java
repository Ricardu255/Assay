package io.assay.metrics;

import io.assay.json.Json;
import io.assay.model.MetricResult;
import io.assay.model.NormalizedTrace;
import io.assay.model.TraceEvent;
import io.assay.model.Values;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Deterministic repeat-run consistency metric.
 *
 * <p>Compares the first trace with every additional trace collected for the case (via
 * {@code metadata.consistency_check} or {@code consistency_runs}). Two independent agreements are
 * averaged: canonical final output equality and the ordered {@code module/action/status} step
 * signature. A case with only one trace is skipped rather than scored as perfectly consistent.
 */
public final class ConsistencyMetric implements Metric {

    /** Stable metric name. */
    public static final String NAME = "consistency";

    private static final int MAX_EXCERPT = 160;

    private final double threshold;

    /** Requires every trace to agree on both output and steps. */
    public ConsistencyMetric() {
        this(1.0);
    }

    public ConsistencyMetric(double threshold) {
        if (!Double.isFinite(threshold) || threshold < 0 || threshold > 1) {
            throw new IllegalArgumentException("consistency threshold must be finite and between 0 and 1");
        }
        this.threshold = threshold;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public String defaultLevel() {
        return "soft";
    }

    @Override
    public String fingerprint() {
        return "consistency-v1;threshold=" + threshold;
    }

    @Override
    public MetricResult measure(MetricContext context) {
        List<NormalizedTrace> traces = context.traces();
        if (traces == null || traces.size() < 2) {
            return MetricResult.skip(NAME, threshold, "needs at least 2 traces for consistency");
        }
        NormalizedTrace first = traces.get(0);
        String firstOutput = outputSignature(first);
        List<String> firstSteps = stepSignature(first);
        int agreeingOutputs = 1;
        int agreeingSteps = 1;
        List<Map<String, Object>> evidence = new ArrayList<>();
        for (int index = 1; index < traces.size(); index++) {
            NormalizedTrace current = traces.get(index);
            String currentOutput = outputSignature(current);
            boolean outputSame = firstOutput.equals(currentOutput);
            List<String> currentSteps = stepSignature(current);
            boolean stepsSame = firstSteps.equals(currentSteps);
            if (outputSame) {
                agreeingOutputs++;
            } else {
                evidence.add(row(index, "final_output", firstOutput, currentOutput));
            }
            if (stepsSame) {
                agreeingSteps++;
            } else {
                evidence.add(row(
                        index, "steps", String.join(" -> ", firstSteps), String.join(" -> ", currentSteps)));
            }
        }
        int total = traces.size();
        double outputAgreement = (double) agreeingOutputs / total;
        double stepAgreement = (double) agreeingSteps / total;
        double score = (outputAgreement + stepAgreement) / 2;

        Map<String, Object> breakdown = new LinkedHashMap<>();
        breakdown.put("traces", total);
        breakdown.put("agreeing_outputs", agreeingOutputs);
        breakdown.put("agreeing_steps", agreeingSteps);
        breakdown.put("output_agreement", outputAgreement);
        breakdown.put("step_agreement", stepAgreement);
        String reason = String.format(
                Locale.ROOT,
                "%d traces: output agreement %.3f, step agreement %.3f",
                total,
                outputAgreement,
                stepAgreement);
        MetricResult result = score >= threshold
                ? MetricResult.pass(NAME, score, threshold, reason)
                : MetricResult.fail(NAME, score, threshold, reason);
        return result.withDetails(breakdown, evidence);
    }

    private static String outputSignature(NormalizedTrace trace) {
        return trace == null ? "null" : Json.canonical(trace.finalOutput());
    }

    private static List<String> stepSignature(NormalizedTrace trace) {
        List<String> signature = new ArrayList<>();
        if (trace == null) {
            return signature;
        }
        for (TraceEvent event : trace.events()) {
            signature.add(Values.trimmedText(event.module()) + "/"
                    + Values.trimmedText(event.action()) + "/"
                    + Values.trimmedText(event.status()));
        }
        return signature;
    }

    private static Map<String, Object> row(int index, String field, String first, String current) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("trace_index", index);
        row.put("field", field);
        row.put("first", excerpt(first));
        row.put("actual", excerpt(current));
        return row;
    }

    private static String excerpt(String text) {
        return text.length() > MAX_EXCERPT ? text.substring(0, MAX_EXCERPT) + "..." : text;
    }
}
