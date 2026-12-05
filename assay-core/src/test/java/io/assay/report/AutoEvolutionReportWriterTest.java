package io.assay.report;

import static org.junit.jupiter.api.Assertions.assertTrue;
import io.assay.support.AtomicFiles;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The failure summary must land in the bullet list, not splice itself into the document body. */
class AutoEvolutionReportWriterTest {

    @Test
    void failureLinesStayInsideTheSummaryList(@TempDir Path root) {
        Map<String, Object> usage = new LinkedHashMap<>();
        usage.put("elapsed_seconds", 12);
        usage.put("evolver_calls", 3);
        usage.put("evolver_retries", 1);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("loop_id", "loop-1");
        result.put("status", "failed");
        result.put("target_type", "skill");
        result.put("target_id", "router");
        result.put("initial_version", "v1");
        result.put("current_version", "v1");
        result.put("current_artifact", "sandbox/skill.md");
        result.put("usage", usage);
        result.put("failed_phase", "diagnose");
        result.put("error", "adapter exploded");
        result.put("rounds", List.of());

        AutoEvolutionReportWriter.writeAutoEvolutionArtifacts(result, root);
        String report = AtomicFiles.readText(root.resolve("auto_evolution_report.md"));

        int calls = report.indexOf("- Evolver calls:");
        int failedPhase = report.indexOf("- Failed phase:");
        int error = report.indexOf("- Error:");
        int rounds = report.indexOf("## Rounds");
        assertTrue(calls >= 0 && failedPhase > calls && error > failedPhase && rounds > error, report);
        assertTrue(report.indexOf("### Round") == -1 || rounds < report.indexOf("### Round"), report);
    }
}
