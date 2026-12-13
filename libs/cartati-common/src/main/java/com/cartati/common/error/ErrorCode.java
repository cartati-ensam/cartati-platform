package com.cartati.common.error;

/**
 * The error codes common to every service, put in the {@code code} field of a {@link Problem}.
 * Same values as {@code ErrorCode} in contracts/common/common.yaml.
 *
 * <p>A service may add its own codes for its business errors (e.g. {@code ACCOUNT_BLOCKED} in
 * user-service), with {@link Problem#of(String, int, String, String)}. It must not give
 * another meaning to one of these.
 *
 * <p>Not to be confused with {@link com.cartati.common.status.RefusalCode}: a refused payment
 * is a normal answer (HTTP 200, status REFUSEE); a Problem is a request that could not be processed.
 */
public enum ErrorCode {

    /** A field is missing or invalid (bean validation, amountMinor &lt; 1, bad currency…). */
    VALIDATION_ERROR(400, "Requête invalide"),
    /** Unreadable body: not JSON, wrong type, unknown enum value. */
    MALFORMED_REQUEST(400, "Corps de requête illisible"),
    /** No valid JWT (or no X-User-Id behind the gateway). */
    UNAUTHENTICATED(401, "Authentification requise"),
    /** Authenticated, but not allowed to do this. */
    FORBIDDEN(403, "Opération non autorisée"),
    /** The resource does not exist (e.g. GET of an unknown transactionId). */
    NOT_FOUND(404, "Ressource introuvable"),
    /** Same transactionId (or refundId) already received with DIFFERENT data. */
    IDEMPOTENCY_CONFLICT(409, "Identifiant déjà utilisé avec d'autres données"),
    /** The status transition is not allowed (e.g. capture of a REFUSEE payment). */
    INVALID_STATUS_TRANSITION(409, "Opération impossible dans l'état actuel"),
    /** A service called did not answer, or answered with an error. */
    SERVICE_UNAVAILABLE(503, "Service momentanément indisponible"),
    /** A service called did not answer in time (nested timeouts, docs/conventions.md). */
    UPSTREAM_TIMEOUT(504, "Délai de réponse dépassé"),
    /** Unexpected error. The detail never shows the exception message to the caller. */
    INTERNAL_ERROR(500, "Erreur interne");

    private final int httpStatus;
    private final String title;

    ErrorCode(int httpStatus, String title) {
        this.httpStatus = httpStatus;
        this.title = title;
    }

    public int httpStatus() {
        return httpStatus;
    }

    /** Short French summary, the Problem's {@code title}. */
    public String title() {
        return title;
    }
}
