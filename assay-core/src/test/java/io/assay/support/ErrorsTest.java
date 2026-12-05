package io.assay.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;

/** Error messages stay actionable even for exceptions that carry no message. */
class ErrorsTest {

    @Test
    void usesTheMessageWhenPresent() {
        assertEquals("boom", Errors.messageOf(new IllegalStateException("boom")));
    }

    @Test
    void fallsBackToTheSimpleTypeWhenTheMessageIsMissingOrBlank() {
        assertEquals("IllegalStateException", Errors.messageOf(new IllegalStateException()));
        assertEquals("IllegalStateException", Errors.messageOf(new IllegalStateException("  ")));
    }
}
