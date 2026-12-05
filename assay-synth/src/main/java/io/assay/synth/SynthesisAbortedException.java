package io.assay.synth;

import io.assay.support.Errors;

/** A synthesis that hit a persistent LLM failure; carries everything generated before the abort. */
public final class SynthesisAbortedException extends RuntimeException {

    private final SynthesisReport partial;

    public SynthesisAbortedException(RuntimeException cause, SynthesisReport partial) {
        super("synthesis aborted after repeated LLM failures: " + Errors.messageOf(cause), cause);
        this.partial = partial;
    }

    /** The report with every case that was accepted before the abort. */
    public SynthesisReport partial() {
        return partial;
    }
}
