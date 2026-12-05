package io.assay.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;
import java.util.List;

/** Unicode line boundaries must match Python's splitlines so trace normalization is stable. */
class TextLinesTest {

    @Test
    void splitsLfCrLfAndCr() {
        assertEquals(List.of("a", "b"), TextLines.split("a\nb"));
        assertEquals(List.of("a", "b"), TextLines.split("a\r\nb"));
        assertEquals(List.of("a", "b"), TextLines.split("a\rb"));
    }

    @Test
    void splitsUnicodeSeparators() {
        assertEquals(List.of("a", "b"), TextLines.split("a\u2028b"));
        assertEquals(List.of("a", "b"), TextLines.split("a\u0085b"));
        assertEquals(List.of("a", "b"), TextLines.split("a\u000bb"));
    }

    @Test
    void keepsEmptyLinesAndDropsOnlyTheTrailingBoundary() {
        assertEquals(List.of("a", ""), TextLines.split("a\n\n"));
        assertEquals(List.of("a"), TextLines.split("a\n"));
        assertEquals(List.of(), TextLines.split(""));
    }
}
