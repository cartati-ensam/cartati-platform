package com.cartati.common.status;

import java.util.EnumSet;
import java.util.Set;

/**
 * The life of a payment. Same values as {@code contracts/common/common.yaml}
 * (TransactionStatus); full explanation in
 * {@code docs/reference/statuts-et-codes-de-refus.md} (CFL-28).
 *
 * <pre>
 *   (creation)   → EN_ATTENTE
 *   EN_ATTENTE   → OTP_REQUIRED | AUTORISEE | REFUSEE | ANNULEE
 *   OTP_REQUIRED → AUTORISEE | REFUSEE | ANNULEE
 *   AUTORISEE    → CAPTUREE | ANNULEE
 *   CAPTUREE     → REMBOURSEE   (when refunded amount = captured amount)
 *   REFUSEE, ANNULEE, REMBOURSEE: final
 * </pre>
 *
 * A partial refund does NOT change the status (it stays CAPTUREE).
 */
public enum TransactionStatus {

    EN_ATTENTE,
    OTP_REQUIRED,
    AUTORISEE,
    REFUSEE,
    ANNULEE,
    CAPTUREE,
    REMBOURSEE;

    /** The status of a payment when it is created. */
    public static final TransactionStatus INITIAL = EN_ATTENTE;

    /** The statuses this one may move to. Empty for a final status. */
    public Set<TransactionStatus> allowedNext() {
        return switch (this) {
            case EN_ATTENTE -> EnumSet.of(OTP_REQUIRED, AUTORISEE, REFUSEE, ANNULEE);
            case OTP_REQUIRED -> EnumSet.of(AUTORISEE, REFUSEE, ANNULEE);
            case AUTORISEE -> EnumSet.of(CAPTUREE, ANNULEE);
            case CAPTUREE -> EnumSet.of(REMBOURSEE);
            case REFUSEE, ANNULEE, REMBOURSEE -> EnumSet.noneOf(TransactionStatus.class);
        };
    }

    public boolean canTransitionTo(TransactionStatus next) {
        return next != null && allowedNext().contains(next);
    }

    /**
     * Use this in the domain before changing a status:
     * {@code payment.status = payment.status.transitionTo(AUTORISEE);}
     *
     * @throws IllegalTransitionException if the transition is not allowed
     */
    public TransactionStatus transitionTo(TransactionStatus next) {
        if (!canTransitionTo(next)) {
            throw new IllegalTransitionException(this, next);
        }
        return next;
    }

    /** REFUSEE, ANNULEE, REMBOURSEE: nothing can happen after. */
    public boolean isFinal() {
        return allowedNext().isEmpty();
    }

    /** EN_ATTENTE and OTP_REQUIRED are NEVER an acceptance. */
    public boolean isPending() {
        return this == EN_ATTENTE || this == OTP_REQUIRED;
    }
}
