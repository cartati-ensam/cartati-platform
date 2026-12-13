package com.cartati.common.logging;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.MDC;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * CFL-31 acceptance: "no PAN / CVV / OTP appears in the logs", "transactionId in the MDC
 * of every log line". Real Logback, configured by the XML that services include.
 */
class LogsNeverContainSensitiveDataTest {

    private static final String PAN = "4970101234561234";
    private static final String MASKED = "497010******1234";
    private static final String CVV = "737";
    private static final String OTP = "482915";
    private static final String TX = "3f2b8c1e-7a4d-4e8b-9c2a-1d5e6f7a8b9c";

    private final LogCapture logs = new LogCapture();
    private final Logger log = logs.logger("com.cartati.issuer.AuthorizationService");

    /** What a careless developer would log: a request record with every secret in it. */
    record AuthorizationRequest(UUID transactionId, long amountMinor, String pan, String cvv, String otp) {
    }

    @AfterEach
    void tearDown() {
        MDC.clear();
        logs.stop();
    }

    @Test
    void pan_in_the_message_or_in_an_argument_is_masked() {
        String out = logs.capture(() -> {
            log.info("Authorization for card " + PAN);
            log.info("Authorization for card {}", PAN);
            log.info("Spaced card {}", "4970 1012 3456 1234");
            log.info("Dashed card {}", "4970-1012-3456-1234");
            log.info("19 digits {}", "4970101234567891234");
        });

        assertNoSecret(out);
        assertThat(out).contains("Authorization for card " + MASKED, "Spaced card " + MASKED,
                "Dashed card " + MASKED, "19 digits 497010*********1234");
    }

    @Test
    void cvv_and_otp_of_a_logged_record_or_json_body_are_hidden() {
        var request = new AuthorizationRequest(UUID.fromString(TX), 1250, PAN, CVV, OTP);
        String out = logs.capture(() -> {
            log.debug("Received {}", request);
            log.debug("Body {\"transactionId\":\"" + TX + "\",\"pan\":\"" + PAN
                    + "\",\"cvv\":\"" + CVV + "\",\"otp\":\"" + OTP + "\"}");
            log.debug("Query ?otpCode={}&cvv2={}", OTP, CVV);
            log.debug("Form security_code: {} pin={}", CVV, "1234");
        });

        assertNoSecret(out);
        assertThat(out)
                .contains("pan=" + MASKED, "cvv=***", "otp=***")
                .contains("\"pan\":\"" + MASKED + "\"", "\"cvv\":\"***\"", "\"otp\":\"***\"")
                .contains("otpCode=***", "cvv2=***", "security_code: ***", "pin=***")
                .contains("transactionId=" + TX);          // the UUID is kept
    }

    @Test
    void secrets_in_an_exception_message_and_stack_trace_are_masked() {
        String out = logs.capture(() -> log.error("Card check failed",
                new IllegalStateException("card " + PAN + " refused, cvv=" + CVV,
                        new RuntimeException("otp: " + OTP))));

        assertNoSecret(out);
        assertThat(out).contains("IllegalStateException: card " + MASKED + " refused, cvv=***")
                .contains("otp: ***");
    }

    @Test
    void every_line_shows_the_transaction_id_of_the_mdc() {
        String out = logs.capture(() -> {
            try (var tx = TransactionMdc.open(TX)) {
                log.info("authorization requested");
                log.warn("issuer slow");
            }
            log.info("after the payment");
        });

        String[] lines = out.split("\\R");
        assertThat(lines).hasSize(3);
        assertThat(lines[0]).contains("[tx=" + TX + "]").endsWith("authorization requested");
        assertThat(lines[1]).contains("[tx=" + TX + "]").endsWith("issuer slow");
        assertThat(lines[2]).contains("[tx=]").endsWith("after the payment");
    }

    @Test
    void dates_are_written_in_utc() {
        String out = logs.capture(() -> log.info("hello"));

        assertThat(out).matches("(?s)^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}Z .*");
    }

    private static void assertNoSecret(String out) {
        assertThat(out).isNotBlank()
                .doesNotContain(PAN)
                .doesNotContain("4970 1012 3456 1234")
                .doesNotContain("4970-1012-3456-1234")
                .doesNotContain("4970101234567891234")
                .doesNotContain("cvv=" + CVV)
                .doesNotContain(OTP);
    }
}
