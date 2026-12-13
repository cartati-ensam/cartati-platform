package com.cartati.common.logging;

import org.slf4j.MDC;

import java.util.UUID;

/**
 * Puts the payment's {@code transactionId} in the log context (SLF4J MDC), so that it appears
 * in every log line written while the payment is processed (cahier §5, docs/conventions.md).
 *
 * <p>HTTP requests: {@link TransactionIdMdcFilter} does it at the entry and cleans up at the end.
 * When the id is only in the request BODY, set it in the controller; the filter still cleans up:
 * <pre>{@code
 * TransactionMdc.set(request.transactionId());
 * }</pre>
 * RabbitMQ listeners, scheduled jobs: there is no filter, use a scope (removed even on exception):
 * <pre>{@code
 * try (var tx = TransactionMdc.open(event.transactionId())) {
 *     handle(event);
 * }
 * }</pre>
 * The MDC is per thread: an {@code @Async} task or another executor must set it again.
 *
 * <p>Only a valid UUID is accepted (the TransactionId of contracts/common/common.yaml). Anything
 * else (null, blank, a header forged with a line break…) is ignored, so it cannot forge log lines.
 */
public final class TransactionMdc {

    /** MDC key, used in the log pattern as {@code %X{transactionId}}. */
    public static final String KEY = "transactionId";

    private TransactionMdc() {
    }

    /** Sets the transactionId of the current thread. Ignored if it is not a UUID. */
    public static void set(String transactionId) {
        String normalized = normalize(transactionId);
        if (normalized != null) {
            MDC.put(KEY, normalized);
        }
    }

    public static void set(UUID transactionId) {
        if (transactionId != null) {
            MDC.put(KEY, transactionId.toString());
        }
    }

    /** The transactionId of the current thread, or null. */
    public static String current() {
        return MDC.get(KEY);
    }

    public static void clear() {
        MDC.remove(KEY);
    }

    /**
     * Sets the transactionId until {@link Scope#close()}, which restores the previous value
     * (or removes it). If the id is not a UUID, nothing changes, and close() does nothing.
     */
    public static Scope open(String transactionId) {
        String normalized = normalize(transactionId);
        if (normalized == null) {
            return Scope.NOOP;
        }
        String previous = MDC.get(KEY);
        MDC.put(KEY, normalized);
        return () -> restore(previous);
    }

    public static Scope open(UUID transactionId) {
        return open(transactionId == null ? null : transactionId.toString());
    }

    /** The canonical lower-case UUID, or null if the text is not a UUID. */
    static String normalize(String transactionId) {
        if (transactionId == null || transactionId.length() != 36) {
            return null;
        }
        try {
            return UUID.fromString(transactionId).toString();
        } catch (IllegalArgumentException notAUuid) {
            return null;
        }
    }

    private static void restore(String previous) {
        if (previous == null) {
            MDC.remove(KEY);
        } else {
            MDC.put(KEY, previous);
        }
    }

    /** A try-with-resources scope that does not throw. */
    @FunctionalInterface
    public interface Scope extends AutoCloseable {

        Scope NOOP = () -> { };

        @Override
        void close();
    }
}
