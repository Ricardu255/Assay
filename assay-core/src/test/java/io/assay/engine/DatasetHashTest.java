package io.assay.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import org.junit.jupiter.api.Test;
import java.util.LinkedHashMap;
import java.util.Map;

class DatasetHashTest {

    @Test
    void isIndependentOfCaseOrderAndChangesWithContent() {
        Map<String, String> first = new LinkedHashMap<>();
        first.put("C1", "h1");
        first.put("C2", "h2");
        Map<String, String> reordered = new LinkedHashMap<>();
        reordered.put("C2", "h2");
        reordered.put("C1", "h1");

        String hash = RunIdentity.datasetHash(first);

        assertEquals("143C562E48B3D54FDB1E1E0C7E0DE5579ABF1081726B32FD4784D64A975F4AD0", hash);
        assertEquals(hash, RunIdentity.datasetHash(reordered));
        assertNotEquals(hash, RunIdentity.datasetHash(Map.of("C1", "h2", "C2", "h2")));
    }
}
