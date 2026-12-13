package com.cartati.common.status;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static com.cartati.common.status.TransactionStatus.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TransactionStatusTest {

    @ParameterizedTest(name = "{0} -> {1} allowed")
    @CsvSource({
            "EN_ATTENTE, OTP_REQUIRED", "EN_ATTENTE, AUTORISEE", "EN_ATTENTE, REFUSEE", "EN_ATTENTE, ANNULEE",
            "OTP_REQUIRED, AUTORISEE", "OTP_REQUIRED, REFUSEE", "OTP_REQUIRED, ANNULEE",
            "AUTORISEE, CAPTUREE", "AUTORISEE, ANNULEE",
            "CAPTUREE, REMBOURSEE"
    })
    void allowed_transitions(TransactionStatus from, TransactionStatus to) {
        assertTrue(from.canTransitionTo(to));
        assertEquals(to, from.transitionTo(to));
    }

    @ParameterizedTest(name = "{0} -> {1} refused")
    @CsvSource({
            "REFUSEE, AUTORISEE", "ANNULEE, AUTORISEE", "REMBOURSEE, CAPTUREE",
            "CAPTUREE, ANNULEE", "EN_ATTENTE, CAPTUREE", "EN_ATTENTE, REMBOURSEE",
            "AUTORISEE, EN_ATTENTE", "AUTORISEE, REFUSEE", "OTP_REQUIRED, CAPTUREE",
            "AUTORISEE, AUTORISEE"
    })
    void forbidden_transitions(TransactionStatus from, TransactionStatus to) {
        assertFalse(from.canTransitionTo(to));
        IllegalTransitionException e = assertThrows(IllegalTransitionException.class, () -> from.transitionTo(to));
        assertEquals(from, e.from());
        assertEquals(to, e.to());
    }

    @Test
    void final_statuses_have_no_next() {
        assertTrue(REFUSEE.isFinal());
        assertTrue(ANNULEE.isFinal());
        assertTrue(REMBOURSEE.isFinal());
        assertFalse(EN_ATTENTE.isFinal());
        assertFalse(CAPTUREE.isFinal());
    }

    @Test
    void pending_is_never_an_acceptance() {
        assertTrue(EN_ATTENTE.isPending());
        assertTrue(OTP_REQUIRED.isPending());
        assertFalse(AUTORISEE.isPending());
    }

    @Test
    void a_payment_starts_en_attente() {
        assertEquals(EN_ATTENTE, TransactionStatus.INITIAL);
    }

    @Test
    void null_target_is_refused() {
        assertFalse(EN_ATTENTE.canTransitionTo(null));
    }
}
