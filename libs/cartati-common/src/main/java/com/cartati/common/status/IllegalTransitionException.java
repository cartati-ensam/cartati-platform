package com.cartati.common.status;

/**
 * A status change not allowed by the CARTATI lifecycle (e.g. REFUSEE → AUTORISEE).
 * A service usually maps it to 409 Conflict (problem+json).
 */
public class IllegalTransitionException extends RuntimeException {

    private final TransactionStatus from;
    private final TransactionStatus to;

    public IllegalTransitionException(TransactionStatus from, TransactionStatus to) {
        super("Transition not allowed: " + from + " -> " + to);
        this.from = from;
        this.to = to;
    }

    public TransactionStatus from() {
        return from;
    }

    public TransactionStatus to() {
        return to;
    }
}
