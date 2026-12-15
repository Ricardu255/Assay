package io.assay.support;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Short identifiers used for runs, experiments, and worker leases. */
public final class Ids {

    private Ids() {
    }

    /** Returns twelve hex characters from a random UUID, without dashes. */
    public static String shortId() {
        return shortId(UUID.randomUUID());
    }

    /** Returns the same short id for repeated submissions with the same key. */
    public static String stableId(String key) {
        return shortId(UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)));
    }

    private static String shortId(UUID uuid) {
        return uuid.toString().replace("-", "").substring(0, 12);
    }
}
