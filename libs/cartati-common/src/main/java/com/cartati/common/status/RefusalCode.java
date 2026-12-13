package com.cartati.common.status;

/**
 * Why a payment was refused (only when status = REFUSEE). Same values as
 * {@code contracts/common/common.yaml} (RefusalCode). Labels and owners:
 * {@code docs/reference/statuts-et-codes-de-refus.md} (CFL-28).
 *
 * Programs compare the CODE; the label is what a screen shows to the customer.
 */
public enum RefusalCode {

    SOLDE_INSUFFISANT("Solde insuffisant", Decider.ISSUER, true),
    CARTE_BLOQUEE("Carte bloquée, contactez votre banque", Decider.ISSUER, false),
    CARTE_EXPIREE("Carte expirée", Decider.ISSUER, false),
    PLAFOND_DEPASSE("Plafond de paiement dépassé", Decider.ISSUER, true),
    OTP_INVALIDE("Code de confirmation invalide ou expiré", Decider.ISSUER, true),
    SUSPICION_FRAUDE("Paiement refusé pour raison de sécurité", Decider.SWITCH, false),
    BANQUE_INDISPONIBLE("Banque momentanément indisponible, réessayez", Decider.SWITCH, true),
    CARTE_INCONNUE("Carte non reconnue", Decider.ISSUER, false),
    CVV_INVALIDE("Code de sécurité (CVV) invalide", Decider.ISSUER, true);

    /** Which service is allowed to produce this code. */
    public enum Decider {
        /** issuer-auth-service (Team C), possibly from card-service's answer. */
        ISSUER,
        /** switch-service (Team B): fraud-service DENY, or issuer timeout. */
        SWITCH
    }

    private final String label;
    private final Decider decidedBy;
    private final boolean retryable;

    RefusalCode(String label, Decider decidedBy, boolean retryable) {
        this.label = label;
        this.decidedBy = decidedBy;
        this.retryable = retryable;
    }

    /** French message for the customer. Never reveals fraud rules. */
    public String label() {
        return label;
    }

    public Decider decidedBy() {
        return decidedBy;
    }

    /** True when trying again later (or with another amount) can succeed. */
    public boolean isRetryable() {
        return retryable;
    }
}
