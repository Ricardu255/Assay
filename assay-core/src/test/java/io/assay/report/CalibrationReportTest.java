package io.assay.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;

class CalibrationReportTest {

    @Test
    void buildsAConfusionMatrixFromHumanDecisionsAndHardPass() {
        List<Map<String, Object>> results = List.of(
                Map.of("human_decision", "confirmed_badcase", "hard_pass", false),
                Map.of("human_decision", "accepted", "hard_pass", false),
                Map.of("human_decision", "confirmed_badcase", "hard_pass", true),
                Map.of("human_decision", "accepted", "hard_pass", true));

        Map<String, Object> report = CalibrationReport.compute(results, null);

        assertEquals("hard_pass", report.get("verdict"));
        assertEquals(4, report.get("recognized"));
        Map<String, Object> matrix = map(report.get("matrix"));
        assertEquals(1, matrix.get("true_positive"));
        assertEquals(1, matrix.get("false_positive"));
        assertEquals(1, matrix.get("false_negative"));
        assertEquals(1, matrix.get("true_negative"));
        assertEquals(0.5, (double) report.get("precision"), 1e-9);
        assertEquals(0.5, (double) report.get("recall"), 1e-9);
        assertEquals(0.5, (double) report.get("specificity"), 1e-9);
        assertEquals(0.5, (double) report.get("f1"), 1e-9);
        assertEquals(0.5, (double) report.get("balanced_accuracy"), 1e-9);
        assertEquals(0.5, (double) report.get("agreement"), 1e-9);
        assertEquals(0.0, (double) report.get("kappa"), 1e-9);
        String markdown = CalibrationReport.markdown(report);
        assertTrue(markdown.contains("| Auto: bad | 1 | 1 |"));
        assertTrue(markdown.contains("Cohen's kappa"));
    }

    @Test
    void metricModeUsesTheMetricStatusAndExcludesUnmeasurableCases() {
        List<Map<String, Object>> results = List.of(
                Map.of("human_decision", "confirmed_badcase", "metrics", List.of(
                        Map.of("name", "groundedness", "status", "fail"))),
                Map.of("human_decision", "accepted", "metrics", List.of(
                        Map.of("name", "groundedness", "status", "pass"))),
                Map.of("human_decision", "accepted", "metrics", List.of(
                        Map.of("name", "groundedness", "status", "skip"))),
                Map.of("human_decision", "accepted", "metrics", List.of(
                        Map.of("name", "other", "status", "fail"))));

        Map<String, Object> report = CalibrationReport.compute(results, "groundedness");

        assertEquals("metric:groundedness", report.get("verdict"));
        assertEquals(2, report.get("recognized"));
        assertEquals(2, report.get("not_applicable"));
        Map<String, Object> matrix = map(report.get("matrix"));
        assertEquals(1, matrix.get("true_positive"));
        assertEquals(1, matrix.get("true_negative"));
    }

    @Test
    void metricModeComputesRocAucAndOptimalThresholdSweep() {
        List<Map<String, Object>> results = List.of(
                scored("confirmed_badcase", "fail", 0.10, 0.9),
                scored("confirmed_badcase", "fail", 0.35, 0.9),
                scored("confirmed_badcase", "fail", 0.45, 0.9),
                scored("accepted", "fail", 0.30, 0.9),
                scored("accepted", "fail", 0.40, 0.9),
                scored("accepted", "fail", 0.80, 0.9),
                scored("accepted", "pass", 0.90, 0.9));

        Map<String, Object> report = CalibrationReport.compute(results, "quality");

        assertEquals(7, report.get("score_samples"));
        assertEquals(0.75, (double) report.get("roc_auc"), 1e-9);
        assertEquals(0.9, (double) report.get("configured_threshold"), 1e-9);
        assertEquals(2.0 / 3.0, (double) report.get("f1_at_configured_threshold"), 1e-9);
        assertEquals(0.8, (double) report.get("optimal_threshold"), 1e-9);
        assertEquals(0.75, (double) report.get("optimal_f1"), 1e-9);
        assertEquals(0.6, (double) report.get("optimal_precision"), 1e-9);
        assertEquals(1.0, (double) report.get("optimal_recall"), 1e-9);
        assertEquals(5.0 / 7.0, (double) report.get("optimal_accuracy"), 1e-9);
        String markdown = CalibrationReport.markdown(report);
        assertTrue(markdown.contains("## Score threshold sweep"));
        assertTrue(markdown.contains("ROC-AUC: 0.750"));
        assertTrue(markdown.contains("Optimal threshold: 0.800"));
    }

    @Test
    void hardPassModeDoesNotEmitAThresholdSweep() {
        Map<String, Object> report = CalibrationReport.compute(
                List.of(Map.of("human_decision", "accepted", "hard_pass", true)), null);

        assertNull(report.get("roc_auc"));
        assertTrue(!CalibrationReport.markdown(report).contains("Score threshold sweep"));
    }

    private static Map<String, Object> scored(
            String humanDecision, String status, double score, double threshold) {
        return Map.of(
                "human_decision", humanDecision,
                "metrics", List.of(Map.of(
                        "name", "quality",
                        "status", status,
                        "score", score,
                        "threshold", threshold)));
    }

    @Test
    void aFalsePositiveReviewCountsAsAHumanGoodVerdict() {
        Map<String, Object> report = CalibrationReport.compute(
                List.of(Map.of("human_decision", "false_positive", "hard_pass", false)), null);

        Map<String, Object> matrix = map(report.get("matrix"));
        assertEquals(1, matrix.get("false_positive"));
        assertEquals(0, matrix.get("true_negative"));
    }

    @Test
    void unrecognizedDecisionsAndEmptyInputDoNotProduceFakeRates() {
        Map<String, Object> report = CalibrationReport.compute(
                List.of(Map.of("human_decision", "maybe", "hard_pass", false)), null);
        assertEquals(1, report.get("unrecognized_decision"));
        assertEquals(0, report.get("recognized"));
        assertNull(report.get("precision"));
        assertNull(report.get("agreement"));

        Map<String, Object> empty = CalibrationReport.compute(List.of(), null);
        assertEquals(0, empty.get("samples"));
        assertNull(empty.get("precision"));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return (Map<String, Object>) value;
    }
}
