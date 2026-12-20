package io.assay.report;

import io.assay.model.Values;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Compares human review decisions with the automatic verdict.
 *
 * <p>This is the evidence that answers "does the evaluator agree with a person?". A metric that looks
 * precise but flags good cases (false positives) wastes review time; one that misses bad cases (false
 * negatives) lets regressions through. Both are counted separately instead of being hidden in a
 * single accuracy number.
 */
public final class CalibrationReport {

    private static final Set<String> HUMAN_BAD = Set.of(
            "confirmed_badcase", "confirmed_bad", "badcase", "incorrect", "fail", "failed", "rejected");
    private static final Set<String> HUMAN_GOOD = Set.of(
            "accepted", "correct", "pass", "passed", "good", "confirmed_good", "confirmed_goodcase",
            "false_positive");

    private CalibrationReport() {
    }

    /** Computes the confusion matrix; {@code metric} is null for the hard-pass verdict. */
    public static Map<String, Object> compute(List<Map<String, Object>> results, String metric) {
        int truePositive = 0;
        int falsePositive = 0;
        int falseNegative = 0;
        int trueNegative = 0;
        int unrecognized = 0;
        int notApplicable = 0;
        List<ScoreSample> scoreSamples = new ArrayList<>();
        Double configuredThreshold = null;
        boolean metricMode = metric != null && !metric.isBlank();
        List<Map<String, Object>> rows = results == null ? List.of() : results;
        for (Map<String, Object> result : rows) {
            Map<String, Object> row = Values.asMap(result);
            Verdict human = humanVerdict(row.get("human_decision"));
            if (human == Verdict.UNKNOWN) {
                unrecognized++;
                continue;
            }
            MetricSample metricSample = metricMode ? metricSample(row, metric) : null;
            Verdict auto;
            if (!metricMode) {
                auto = Boolean.TRUE.equals(row.get("hard_pass")) ? Verdict.GOOD : Verdict.BAD;
            } else if (metricSample != null) {
                auto = metricSample.verdict();
            } else {
                auto = Verdict.UNKNOWN;
            }
            if (auto == Verdict.UNKNOWN) {
                notApplicable++;
                continue;
            }
            if (metricSample != null) {
                if (metricSample.score() != null) {
                    scoreSamples.add(new ScoreSample(metricSample.score(), human == Verdict.BAD));
                }
                if (configuredThreshold == null && metricSample.threshold() != null) {
                    configuredThreshold = metricSample.threshold();
                }
            }
            if (human == Verdict.BAD && auto == Verdict.BAD) {
                truePositive++;
            } else if (human == Verdict.BAD) {
                falseNegative++;
            } else if (auto == Verdict.BAD) {
                falsePositive++;
            } else {
                trueNegative++;
            }
        }
        int recognized = truePositive + falsePositive + falseNegative + trueNegative;
        Map<String, Object> matrix = new LinkedHashMap<>();
        matrix.put("true_positive", truePositive);
        matrix.put("false_positive", falsePositive);
        matrix.put("false_negative", falseNegative);
        matrix.put("true_negative", trueNegative);

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("verdict", metric == null || metric.isBlank() ? "hard_pass" : "metric:" + metric);
        report.put("samples", rows.size());
        report.put("recognized", recognized);
        report.put("unrecognized_decision", unrecognized);
        report.put("not_applicable", notApplicable);
        report.put("matrix", matrix);
        report.put("precision", ratio(truePositive, truePositive + falsePositive));
        report.put("recall", ratio(truePositive, truePositive + falseNegative));
        report.put("specificity", ratio(trueNegative, trueNegative + falsePositive));
        report.put("agreement", ratio(truePositive + trueNegative, recognized));
        Double precision = (Double) report.get("precision");
        Double recall = (Double) report.get("recall");
        Double specificity = (Double) report.get("specificity");
        report.put(
                "f1",
                precision == null || recall == null || precision + recall == 0
                        ? null
                        : 2 * precision * recall / (precision + recall));
        report.put(
                "balanced_accuracy",
                recall == null || specificity == null ? null : (recall + specificity) / 2);
        report.put("kappa", kappa(truePositive, falsePositive, falseNegative, trueNegative));
        if (metricMode) {
            addScoreSweep(report, scoreSamples, configuredThreshold);
        }
        return report;
    }

    /**
     * Adds ROC-AUC and an in-sample threshold sweep for a scored metric.
     *
     * <p>A metric passes when {@code score >= threshold}; lower scores indicate bad cases. Candidate
     * thresholds are the observed distinct scores, evaluated with precision / recall / F1 / accuracy.
     * Ties on F1 prefer the higher threshold (fewer false alarms). The optimal threshold is fitted on
     * the reviewed sample and should be validated on a separate split before production use.
     */
    private static void addScoreSweep(
            Map<String, Object> report, List<ScoreSample> samples, Double configuredThreshold) {
        report.put("score_samples", samples.size());
        report.put("roc_auc", rocAuc(samples));
        report.put("configured_threshold", configuredThreshold);
        report.put("f1_at_configured_threshold", configuredThreshold == null
                ? null
                : sweep(samples, configuredThreshold).f1());
        Sweep best = bestThreshold(samples);
        report.put("optimal_threshold", best == null ? null : best.threshold());
        report.put("optimal_precision", best == null ? null : best.precision());
        report.put("optimal_recall", best == null ? null : best.recall());
        report.put("optimal_f1", best == null ? null : best.f1());
        report.put("optimal_accuracy", best == null ? null : best.accuracy());
    }

    /** Area under the ROC curve for bad=positive, lower score=more suspicious. */
    private static Double rocAuc(List<ScoreSample> samples) {
        int badCount = 0;
        int goodCount = 0;
        for (ScoreSample sample : samples) {
            if (sample.humanBad()) {
                badCount++;
            } else {
                goodCount++;
            }
        }
        if (badCount == 0 || goodCount == 0) {
            return null;
        }
        double wins = 0;
        for (ScoreSample bad : samples) {
            if (!bad.humanBad()) {
                continue;
            }
            for (ScoreSample good : samples) {
                if (good.humanBad()) {
                    continue;
                }
                if (bad.score() < good.score()) {
                    wins += 1;
                } else if (bad.score() == good.score()) {
                    wins += 0.5;
                }
            }
        }
        return wins / ((double) badCount * goodCount);
    }

    private static Sweep bestThreshold(List<ScoreSample> samples) {
        if (samples.isEmpty()) {
            return null;
        }
        List<Double> candidates = new ArrayList<>();
        for (ScoreSample sample : samples) {
            if (!candidates.contains(sample.score())) {
                candidates.add(sample.score());
            }
        }
        candidates.sort(Double::compareTo);
        Sweep best = null;
        for (double threshold : candidates) {
            Sweep current = sweep(samples, threshold);
            if (best == null
                    || current.f1() > best.f1() + 1e-12
                    || (Math.abs(current.f1() - best.f1()) <= 1e-12 && threshold > best.threshold())) {
                best = current;
            }
        }
        return best;
    }

    private static Sweep sweep(List<ScoreSample> samples, double threshold) {
        int truePositive = 0;
        int falsePositive = 0;
        int falseNegative = 0;
        int trueNegative = 0;
        for (ScoreSample sample : samples) {
            boolean predictedBad = sample.score() < threshold;
            if (sample.humanBad() && predictedBad) {
                truePositive++;
            } else if (!sample.humanBad() && predictedBad) {
                falsePositive++;
            } else if (sample.humanBad()) {
                falseNegative++;
            } else {
                trueNegative++;
            }
        }
        double precision = ratioOrZero(truePositive, truePositive + falsePositive);
        double recall = ratioOrZero(truePositive, truePositive + falseNegative);
        double f1 = precision + recall == 0 ? 0.0 : 2 * precision * recall / (precision + recall);
        double accuracy = samples.isEmpty()
                ? 0.0
                : (double) (truePositive + trueNegative) / samples.size();
        return new Sweep(threshold, precision, recall, f1, accuracy);
    }

    private static double ratioOrZero(int numerator, int denominator) {
        return denominator == 0 ? 0.0 : (double) numerator / denominator;
    }

    private record ScoreSample(double score, boolean humanBad) {
    }

    private record MetricSample(Verdict verdict, Double score, Double threshold) {
    }

    private record Sweep(double threshold, double precision, double recall, double f1, double accuracy) {
    }

    /** Cohen's kappa corrects raw agreement for the agreement expected by chance. */
    private static Double kappa(int truePositive, int falsePositive, int falseNegative, int trueNegative) {
        int total = truePositive + falsePositive + falseNegative + trueNegative;
        if (total == 0) {
            return null;
        }
        double observed = (double) (truePositive + trueNegative) / total;
        double expected = ((double) (truePositive + falsePositive) * (truePositive + falseNegative)
                + (double) (falseNegative + trueNegative) * (falsePositive + trueNegative))
                / ((double) total * total);
        if (Math.abs(1 - expected) < 1e-12) {
            return null;
        }
        return (observed - expected) / (1 - expected);
    }

    /** Renders the calibration as Markdown for the review record. */
    public static String markdown(Map<String, Object> report) {
        Map<String, Object> matrix = Values.asMap(report.get("matrix"));
        StringBuilder text = new StringBuilder();
        text.append("# Evaluator Calibration\n\n");
        text.append("- Automatic verdict: `").append(report.get("verdict")).append("`\n");
        text.append("- Reviewed samples: ").append(report.get("samples"))
                .append(" (recognized ").append(report.get("recognized"))
                .append(", unrecognized ").append(report.get("unrecognized_decision"))
                .append(", not applicable ").append(report.get("not_applicable")).append(")\n\n");
        text.append("| | Human: bad | Human: good |\n");
        text.append("|---|---:|---:|\n");
        text.append("| Auto: bad | ").append(matrix.get("true_positive"))
                .append(" | ").append(matrix.get("false_positive")).append(" |\n");
        text.append("| Auto: good | ").append(matrix.get("false_negative"))
                .append(" | ").append(matrix.get("true_negative")).append(" |\n\n");
        text.append("| Precision | Recall | F1 | Agreement |\n");
        text.append("|---:|---:|---:|---:|\n");
        text.append("| ").append(percent(report.get("precision")))
                .append(" | ").append(percent(report.get("recall")))
                .append(" | ").append(percent(report.get("f1")))
                .append(" | ").append(percent(report.get("agreement"))).append(" |\n\n");
        text.append("| Specificity | Balanced accuracy | Cohen's kappa |\n");
        text.append("|---:|---:|---:|\n");
        text.append("| ").append(percent(report.get("specificity")))
                .append(" | ").append(percent(report.get("balanced_accuracy")))
                .append(" | ").append(decimal(report.get("kappa"))).append(" |\n\n");
        if (report.containsKey("score_samples")) {
            text.append("## Score threshold sweep\n\n");
            text.append("- Scored samples: ").append(report.get("score_samples")).append("\n");
            text.append("- ROC-AUC: ").append(decimal(report.get("roc_auc"))).append("\n");
            text.append("- Configured threshold: ").append(decimal(report.get("configured_threshold")))
                    .append(", F1: ").append(percent(report.get("f1_at_configured_threshold")))
                    .append("\n");
            text.append("- Optimal threshold: ").append(decimal(report.get("optimal_threshold")))
                    .append(", F1: ").append(percent(report.get("optimal_f1")))
                    .append(", precision: ").append(percent(report.get("optimal_precision")))
                    .append(", recall: ").append(percent(report.get("optimal_recall")))
                    .append(", accuracy: ").append(percent(report.get("optimal_accuracy")))
                    .append("\n\n");
            text.append("> The optimal threshold is fitted in-sample on reviewed cases; ")
                    .append("validate it on an unseen split before changing production thresholds.\n\n");
        }
        text.append("> Precision counts flagged cases a person also called bad; recall counts bad cases ")
                .append("the evaluator caught. Small samples produce wide uncertainty — treat these as a ")
                .append("calibration signal, not a statistical guarantee.\n");
        return text.toString();
    }

    private enum Verdict {
        BAD,
        GOOD,
        UNKNOWN
    }

    private static Verdict humanVerdict(Object decision) {
        String value = decision == null ? "" : String.valueOf(decision).trim().toLowerCase(Locale.ROOT);
        if (HUMAN_BAD.contains(value)) {
            return Verdict.BAD;
        }
        if (HUMAN_GOOD.contains(value)) {
            return Verdict.GOOD;
        }
        return Verdict.UNKNOWN;
    }

    private static MetricSample metricSample(Map<String, Object> result, String metric) {
        for (Object raw : Values.asList(result.get("metrics"))) {
            Map<String, Object> row = Values.asMap(raw);
            if (!metric.equals(String.valueOf(row.get("name")))) {
                continue;
            }
            String status = String.valueOf(row.get("status")).toLowerCase(Locale.ROOT);
            Verdict verdict;
            if ("fail".equals(status)) {
                verdict = Verdict.BAD;
            } else if ("pass".equals(status)) {
                verdict = Verdict.GOOD;
            } else {
                return null;
            }
            Double score = finite(row.get("score"));
            Double threshold = finite(row.get("threshold"));
            return new MetricSample(verdict, score, threshold);
        }
        return null;
    }

    private static Double finite(Object value) {
        return value instanceof Number number && Double.isFinite(number.doubleValue())
                ? number.doubleValue()
                : null;
    }

    private static Double ratio(int numerator, int denominator) {
        return denominator == 0 ? null : (double) numerator / denominator;
    }

    private static String percent(Object value) {
        return value instanceof Number number ? Fmt.percent1(number.doubleValue()) : "—";
    }

    private static String decimal(Object value) {
        return value instanceof Number number
                ? String.format(Locale.ROOT, "%.3f", number.doubleValue())
                : "—";
    }
}
