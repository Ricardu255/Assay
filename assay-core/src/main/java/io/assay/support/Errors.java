package io.assay.support;

/** Message rendering shared by the engine, metric, and synthesis failure paths. */
public final class Errors {

    private Errors() {
    }

    /**
     * Returns the exception message, falling back to the simple class name for exceptions whose
     * message is null or blank. Callers prefix this with the stage that failed.
     */
    public static String messageOf(RuntimeException error) {
        String message = error.getMessage();
        return message == null || message.isBlank() ? error.getClass().getSimpleName() : message;
    }
}
