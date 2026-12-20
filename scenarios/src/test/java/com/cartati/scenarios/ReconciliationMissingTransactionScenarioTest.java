package com.cartati.scenarios;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import com.cartati.scenarios.ScenarioClient.AccountSnapshot;
import com.cartati.scenarios.ScenarioClient.FundedCustomer;
import com.cartati.scenarios.ScenarioClient.MerchantTerminal;
import com.cartati.scenarios.ScenarioClient.PaymentPayload;
import io.restassured.response.Response;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * CFL-119: end-to-end scenario « Réconciliation avec une transaction manquante d'un côté ».
 *
 * <pre>
 *   payment A  authorized, then captured   -> in the clearing file AND at the issuer: matched, debited once
 *   payment B  authorized, never captured  -> at the issuer only: MISSING_AT_CLEARING in the report, still reserved
 *   end of day: the switch generates the clearing file (CFL-114/115, P4 Safia) and publishes clearing.file.ready;
 *   issuer-service settles the captures (CFL-159, P5 Btissam) and writes the report (CFL-116/117, P7 Mouad)
 * </pre>
 *
 * ONE RUN PER DAY: the switch makes one clearing file per day and never regenerates it. If today's file already
 * exists on this environment (UTC day), the scenario is skipped, not failed: run it on a fresh environment or
 * the next day. The other side (MISSING_AT_ISSUER: a capture the issuer does not know) cannot be produced
 * through the public APIs; it is covered by the reconciliation module's own tests.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ReconciliationMissingTransactionScenarioTest {

    private static final long DEPOSIT = 100_000L;    // 1 000,00 MAD
    private static final long CAPTURED = 20_000L;    //   200,00 MAD, payment A
    private static final long NOT_CAPTURED = 5_000L; //    50,00 MAD, payment B

    private ScenarioClient client;
    private LocalDate today;

    @BeforeAll
    void init() {
        client = new ScenarioClient();
        today = LocalDate.now(ZoneOffset.UTC);
        assumeFalse(client.clearingFileExists(today),
                "The clearing file of " + today + " was already generated on this environment (one file per day): "
                        + "run this scenario on a fresh environment or tomorrow");
    }

    @Test
    void paymentNeverCapturedIsReportedMissingAtClearingAndTheCapturedOneIsDebitedOnce() {
        FundedCustomer customer = client.setupFundedPorteur(DEPOSIT);
        MerchantTerminal mt = client.createMerchantAndTerminal();
        String admin = client.adminJwt();

        // A: authorized then captured
        PaymentPayload a = PaymentPayload.of(mt, customer.card(), CAPTURED);
        assertThat(client.payWithOtpIfRequired(admin, customer.porteur().jwt(), a).jsonPath().getString("status"))
                .as("payment A").isEqualTo("AUTORISEE");
        Response capture = client.capturePayment(admin, a.transactionId());
        assertThat(capture.statusCode()).as("capture of A, HTTP").isEqualTo(200);
        assertThat(capture.jsonPath().getString("status")).as("capture of A").isEqualTo("CAPTUREE");

        // B: authorized, never captured
        PaymentPayload b = PaymentPayload.of(mt, customer.card(), NOT_CAPTURED);
        assertThat(client.payWithOtpIfRequired(admin, customer.porteur().jwt(), b).jsonPath().getString("status"))
                .as("payment B").isEqualTo("AUTORISEE");

        AccountSnapshot before = client.getAccount(customer.porteur().jwt(), customer.accountId());
        assertThat(before.balanceMinor()).as("balance before clearing: nothing debited yet").isEqualTo(DEPOSIT);
        assertThat(before.holdMinor()).as("hold before clearing: A + B").isEqualTo(CAPTURED + NOT_CAPTURED);

        // end of day, on demand
        Response generated = client.generateClearingFile(today);
        assertThat(generated.statusCode()).as("clearing file generated, HTTP").isIn(200, 201);
        assertThat(generated.jsonPath().getLong("count")).as("lines in the clearing file").isPositive();

        Response report = client.pollReconciliationReport(admin, today, Duration.ofSeconds(60));
        assertThat(report.statusCode()).as("report of " + today + ", HTTP").isEqualTo(200);
        assertThat(report.jsonPath().getString("status")).as("report status").isEqualTo("COMPLETED");
        assertThat(report.jsonPath().getInt("matchedCount")).as("matched operations").isPositive();

        List<Map<String, Object>> discrepancies = report.jsonPath().getList("discrepancies");
        assertThat(discrepancies).as("A is matched: no discrepancy for it")
                .noneMatch(d -> a.transactionId().toString().equals(d.get("transactionId")));
        Map<String, Object> missing = discrepancies.stream()
                .filter(d -> b.transactionId().toString().equals(d.get("transactionId")))
                .findFirst().orElse(null);
        assertThat(missing).as("B is in the report").isNotNull();
        assertThat(missing.get("kind")).as("B: kind").isEqualTo("MISSING_AT_CLEARING");
        assertThat(missing.get("type")).as("B: type").isEqualTo("CAPTURE");
        assertThat(((Number) missing.get("issuerAmountMinor")).longValue()).as("B: amount at the issuer")
                .isEqualTo(NOT_CAPTURED);
        assertThat(missing).as("B: no amount on the clearing side").doesNotContainKey("clearingAmountMinor");
        assertThat(missing.get("status")).as("B: status").isEqualTo("OPEN");

        AccountSnapshot after = client.getAccount(customer.porteur().jwt(), customer.accountId());
        assertThat(after.balanceMinor()).as("balance: A debited exactly once").isEqualTo(DEPOSIT - CAPTURED);
        assertThat(after.holdMinor()).as("hold: B is still reserved").isEqualTo(NOT_CAPTURED);
        assertThat(after.availableMinor()).as("available").isEqualTo(DEPOSIT - CAPTURED - NOT_CAPTURED);

        // asking for the file again: the same file, nothing debited twice
        Response again = client.generateClearingFile(today);
        assertThat(again.statusCode()).as("second generation: same file").isEqualTo(200);
        assertThat(again.jsonPath().getLong("count")).isEqualTo(generated.jsonPath().getLong("count"));
        AccountSnapshot afterAgain = client.getAccount(customer.porteur().jwt(), customer.accountId());
        assertThat(afterAgain.balanceMinor()).as("balance unchanged after the second request")
                .isEqualTo(after.balanceMinor());
        assertThat(Objects.requireNonNull(report.jsonPath().getString("date"))).isEqualTo(today.toString());
    }
}
