package io.assay.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

/** Short ids are stable in shape and safe to print in run names. */
class IdsTest {

    @Test
    void producesTwelveLowercaseHexCharacters() {
        assertTrue(Ids.shortId().matches("[0-9a-f]{12}"), Ids.shortId());
    }

    @Test
    void producesDistinctValues() {
        assertNotEquals(Ids.shortId(), Ids.shortId());
    }

    @Test
    void hasAStableLength() {
        assertEquals(12, Ids.shortId().length());
    }
}
