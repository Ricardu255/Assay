package io.assay.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import io.assay.model.CheckResult;
import io.assay.model.EvalCase;
import io.assay.model.NormalizedTrace;
import io.assay.model.TraceEvent;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;

/** Behavior checks must tolerate nullable adapter inputs, and paths must never overflow parsing. */
class RulesAndValueOpsTest {

    @Test
    void repeatedEventCheckSurvivesNullableModuleAndAction() {
        List<TraceEvent> events = List.of(
                new TraceEvent(null, null),
                new TraceEvent(null, null),
                new TraceEvent(null, null),
                new TraceEvent(null, null));
        NormalizedTrace trace = new NormalizedTrace("t1", "ok", events, Map.of());
        EvalCase evalCase = new EvalCase("C1", Map.of(), Map.of(), "default");

        List<CheckResult> checks = Rules.behaviorChecks(evalCase, trace);

        assertTrue(checks.stream().anyMatch(check -> "repeated_event".equals(check.name())), checks.toString());
    }

    @Test
    void readPathIndexesListsAndTreatsUnusableIndexRunsAsMissing() {
        Object value = Map.of("events", List.of("a", "b", "c"));

        assertEquals("b", ValueOps.readPath(value, "events.1"));
        assertSame(ValueOps.MISSING, ValueOps.readPath(value, "events.99"));
        // A digit run beyond index range can never be an index; it must not throw.
        assertSame(ValueOps.MISSING, ValueOps.readPath(value, "events.99999999999999999999"));
        assertSame(ValueOps.MISSING, ValueOps.readPath(value, "events.non_numeric"));
        assertSame(ValueOps.MISSING, ValueOps.readPath(value, "absent.0"));
    }
}
