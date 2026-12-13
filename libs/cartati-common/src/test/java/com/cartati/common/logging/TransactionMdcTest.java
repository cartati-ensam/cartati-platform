package com.cartati.common.logging;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class TransactionMdcTest {

    private static final String TX = "3f2b8c1e-7a4d-4e8b-9c2a-1d5e6f7a8b9c";
    private static final String OTHER = "7d9f1c2a-4b3e-4c5d-9e8f-0a1b2c3d4e5f";

    @AfterEach
    void clear() {
        MDC.clear();
    }

    @Test
    void scope_sets_then_restores_the_previous_value() {
        TransactionMdc.set(OTHER);
        try (var tx = TransactionMdc.open(UUID.fromString(TX))) {
            assertThat(MDC.get("transactionId")).isEqualTo(TX);
        }
        assertThat(TransactionMdc.current()).isEqualTo(OTHER);
    }

    @Test
    void scope_removes_the_key_when_there_was_none_even_on_exception() {
        try (var tx = TransactionMdc.open(TX)) {
            throw new IllegalStateException("boom");
        } catch (IllegalStateException expected) {
            // the scope is already closed here
        }
        assertThat(TransactionMdc.current()).isNull();
    }

    @Test
    void upper_case_uuid_is_normalized() {
        TransactionMdc.set(TX.toUpperCase());
        assertThat(TransactionMdc.current()).isEqualTo(TX);
    }

    @Test
    void anything_else_than_a_uuid_is_ignored() {
        TransactionMdc.set((String) null);
        TransactionMdc.set("");
        TransactionMdc.set("not-a-uuid");
        TransactionMdc.set(TX + "\n2027-01-01 INFO forged log line");
        try (var tx = TransactionMdc.open("4970101234561234")) {
            assertThat(TransactionMdc.current()).isNull();
        }
        assertThat(TransactionMdc.current()).isNull();
    }
}
