package io.assay.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;

/** JSON-shaped helpers used by rules, metrics, and Python-compatible trace readers. */
class ValuesTest {

    @Test
    void stringRejectsMissingBlankAndNonTextValues() {
        assertEquals("value", Values.string(Map.of("key", "value"), "key", "fallback"));
        assertEquals("fallback", Values.string(Map.of(), "key", "fallback"));
        assertThrows(IllegalArgumentException.class, () -> Values.string(Map.of("key", " "), "key", "fallback"));
        assertThrows(IllegalArgumentException.class, () -> Values.string(Map.of("key", 1), "key", "fallback"));
    }

    @Test
    void truthyFollowsPythonSemantics() {
        assertFalse(Values.truthy(null));
        assertFalse(Values.truthy(""));
        assertFalse(Values.truthy(0));
        assertFalse(Values.truthy(Map.of()));
        assertFalse(Values.truthy(List.of()));
        assertTrue(Values.truthy("0"));
        assertTrue(Values.truthy(1));
        assertTrue(Values.truthy(Map.of("k", "v")));
    }

    @Test
    void firstTruthyFallsBackToTheLastOperand() {
        assertEquals("b", Values.firstTruthy("", "b", "c"));
        assertEquals("c", Values.firstTruthy("", null, "c"));
        assertNull(Values.firstTruthy());
    }

    @Test
    void pythonTextRendersNoneAndBooleansLikePython() {
        assertEquals("None", Values.pythonText(null));
        assertEquals("True", Values.pythonText(true));
        assertEquals("False", Values.pythonText(false));
        assertEquals("42", Values.pythonText(42));
        assertEquals("text", Values.pythonText("text"));
    }
}
