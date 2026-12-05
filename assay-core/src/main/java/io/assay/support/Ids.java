package io.assay.support;

import java.util.UUID;

/** Short identifiers used for runs, experiments, and worker leases. */
public final class Ids {

    private Ids() {
    }

    /** Returns twelve hex characters from a random UUID, without dashes. */
    public static String shortId() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }
}
