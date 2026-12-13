package com.cartati.common.error;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProblemTest {

    private static final UUID TX = UUID.fromString("3f2b8c1e-7a4d-4e8b-9c2a-1d5e6f7a8b9c");

    @Test
    void common_error_has_its_status_title_and_type() {
        Problem p = Problem.of(ErrorCode.VALIDATION_ERROR, "amountMinor must be >= 1");

        assertThat(p.type()).isEqualTo(URI.create("https://cartati/errors/validation-error"));
        assertThat(p.title()).isEqualTo("Requête invalide");
        assertThat(p.status()).isEqualTo(400);
        assertThat(p.detail()).isEqualTo("amountMinor must be >= 1");
        assertThat(p.code()).isEqualTo("VALIDATION_ERROR");
        assertThat(p.transactionId()).isNull();
    }

    @Test
    void transaction_id_can_be_attached() {
        Problem p = Problem.of(ErrorCode.IDEMPOTENCY_CONFLICT).withTransactionId(TX);

        assertThat(p.status()).isEqualTo(409);
        assertThat(p.transactionId()).isEqualTo(TX);
        assertThat(Problem.of(ErrorCode.NOT_FOUND).withTransactionId(TX.toString()).transactionId()).isEqualTo(TX);
        assertThat(Problem.of(ErrorCode.NOT_FOUND).withTransactionId("junk").transactionId()).isNull();
    }

    @Test
    void a_service_can_have_its_own_code() {
        Problem p = Problem.of("ACCOUNT_BLOCKED", 403, "Compte bloqué", null);

        assertThat(p.type()).isEqualTo(URI.create("https://cartati/errors/account-blocked"));
        assertThat(p.code()).isEqualTo("ACCOUNT_BLOCKED");
    }

    @Test
    void pan_cvv_otp_put_in_the_detail_by_mistake_are_masked() {
        Problem p = Problem.of(ErrorCode.VALIDATION_ERROR, "card 4970101234561234 with cvv=737 otp=482915");

        assertThat(p.detail()).isEqualTo("card 497010******1234 with cvv=*** otp=***");
    }

    @Test
    void only_error_statuses_and_upper_snake_case_codes() {
        assertThatThrownBy(() -> Problem.of("OK", 200, "OK", null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Problem.of("not-a-code", 400, "x", null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void every_error_code_is_a_4xx_or_5xx_with_a_title() {
        for (ErrorCode code : ErrorCode.values()) {
            Problem p = Problem.of(code);
            assertThat(p.status()).as(code.name()).isBetween(400, 599);
            assertThat(p.title()).as(code.name()).isNotBlank();
        }
    }
}
