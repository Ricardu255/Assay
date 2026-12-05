package io.assay.examples;

import static io.assay.model.Values.asMap;

/** Shared coercions for the reference adapters. */
final class Shared {

    private Shared() {
    }

    /** Reads a value out of a JSON-shaped payload, tolerating anything that is not a mapping. */
    static Object field(Object source, String key) {
        return asMap(source).get(key);
    }

    static String text(Object source, String key) {
        Object value = field(source, key);
        return value == null ? "" : String.valueOf(value);
    }

}
