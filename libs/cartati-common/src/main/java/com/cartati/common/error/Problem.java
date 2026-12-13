package com.cartati.common.error;

import com.cartati.common.logging.SensitiveDataMasker;

import java.net.URI;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * The standard error body of every CARTATI service: RFC 7807 "problem details", schema
 * {@code Problem} in contracts/common/common.yaml, sent with Content-Type {@value #MEDIA_TYPE}.
 *
 * <pre>{@code
 * { "type": "https://cartati/errors/validation-error",
 *   "title": "Requête invalide", "status": 400,
 *   "detail": "amountMinor must be >= 1",
 *   "code": "VALIDATION_ERROR",
 *   "transactionId": "3f2b8c1e-7a4d-4e8b-9c2a-1d5e6f7a8b9c" }
 * }</pre>
 *
 * Programs test {@code code}; {@code title} and {@code detail} are for humans. The detail goes
 * through {@link SensitiveDataMasker}: a PAN, CVV or OTP put in it by mistake is masked.
 *
 * <p>In a Spring service, turn it into Spring's {@code ProblemDetail} in the
 * {@code @RestControllerAdvice} (example in the README).
 *
 * @param type          URI of the kind of error: {@value #TYPE_PREFIX} + code in kebab-case
 * @param title         short human summary
 * @param status        the HTTP status (4xx or 5xx)
 * @param detail        human explanation of THIS occurrence, may be null
 * @param code          stable machine-readable code ({@link ErrorCode} or a service's own code)
 * @param transactionId the payment concerned, may be null
 */
public record Problem(URI type, String title, int status, String detail, String code, UUID transactionId) {

    public static final String MEDIA_TYPE = "application/problem+json";
    public static final String TYPE_PREFIX = "https://cartati/errors/";

    public Problem {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(code, "code");
        if (status < 400 || status > 599) {
            throw new IllegalArgumentException("A problem has a 4xx or 5xx status, not " + status);
        }
        detail = SensitiveDataMasker.mask(detail);
    }

    /** A common error, with its default title and status, without detail. */
    public static Problem of(ErrorCode code) {
        return of(code, null);
    }

    /** A common error, with its default title and status. */
    public static Problem of(ErrorCode code, String detail) {
        Objects.requireNonNull(code, "code");
        return of(code.name(), code.httpStatus(), code.title(), detail);
    }

    /** A service's own error, e.g. {@code of("ACCOUNT_BLOCKED", 403, "Compte bloqué", null)}. */
    public static Problem of(String code, int status, String title, String detail) {
        return new Problem(typeOf(code), title, status, detail, code, null);
    }

    /** The same problem about the given payment. */
    public Problem withTransactionId(UUID transactionId) {
        return new Problem(type, title, status, detail, code, transactionId);
    }

    /** The same problem about the given payment; ignored if the text is not a UUID. */
    public Problem withTransactionId(String transactionId) {
        if (transactionId == null) {
            return this;
        }
        try {
            return withTransactionId(UUID.fromString(transactionId));
        } catch (IllegalArgumentException notAUuid) {
            return this;
        }
    }

    /** {@code VALIDATION_ERROR} → {@code https://cartati/errors/validation-error}. */
    public static URI typeOf(String code) {
        Objects.requireNonNull(code, "code");
        if (!code.matches("[A-Z][A-Z0-9_]*")) {
            throw new IllegalArgumentException("A code is UPPER_SNAKE_CASE: " + code);
        }
        return URI.create(TYPE_PREFIX + code.toLowerCase(Locale.ROOT).replace('_', '-'));
    }
}
