package io.assay.support;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** SHA-256 fingerprints for persisted identifiers, indexes and reports. */
public final class Hashes {
    private Hashes() {
    }

    public static MessageDigest newSha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-256 is unavailable", error);
        }
    }

    public static String sha256(String text) {
        return HexFormat.of().formatHex(newSha256().digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    /** Dataset and evolution manifests historically use uppercase hex. */
    public static String sha256Upper(String text) {
        return HexFormat.of().withUpperCase().formatHex(newSha256().digest(text.getBytes(StandardCharsets.UTF_8)));
    }
}
