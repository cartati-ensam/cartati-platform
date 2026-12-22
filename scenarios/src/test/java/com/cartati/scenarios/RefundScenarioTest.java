package com.cartati.scenarios;

import static org.assertj.core.api.Assertions.assertThat;

import com.cartati.scenarios.ScenarioClient.AccountSnapshot;
import com.cartati.scenarios.ScenarioClient.FundedCustomer;
import com.cartati.scenarios.ScenarioClient.MerchantTerminal;
import com.cartati.scenarios.ScenarioClient.PaymentPayload;
import com.cartati.scenarios.ScenarioClient.UserSession;
import io.restassured.response.Response;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * CFL-112: End-to-end integration scenario "Remboursement total et partiel".
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RefundScenarioTest {

    private ScenarioClient client;
    private UserSession merchantUser;
    private MerchantTerminal merchantTerminal;

    @BeforeAll
    void init() {
        client = new ScenarioClient();
        merchantUser = client.createUserAndLogin("MERCHANT", "Karim", "Boutique");
        merchantTerminal = client.createMerchantAndTerminal(merchantUser.userId());
    }

    @Test
    void partialRefundsIdempotencyExceedingAndFullRefund() throws Exception {
        long amountMinor = 10_000L;
        FundedCustomer customer = client.setupFundedPorteur(50_000L);
        UUID txId = payAndCapture(customer, amountMinor);

        AccountSnapshot afterCapture = client.getAccount(customer.porteur().jwt(), customer.accountId());

        // 1. Partial refund 30.00 MAD (3000) -> accepted, balance credited +3000, payment stays CAPTUREE
        UUID refund1 = UUID.randomUUID();
        Response r1 = client.refundPayment(merchantUser.jwt(), txId, refund1, 3000L, "Retour partiel 1");
        assertThat(r1.statusCode()).isEqualTo(200);
        assertThat(r1.jsonPath().getString("refundId")).isEqualTo(refund1.toString());
        assertThat(r1.jsonPath().getLong("amountMinor")).isEqualTo(3000L);
        assertThat(r1.jsonPath().getLong("refundedMinor")).isEqualTo(3000L);

        AccountSnapshot afterR1 = client.getAccount(customer.porteur().jwt(), customer.accountId());
        assertThat(afterR1.balanceMinor() - afterCapture.balanceMinor()).isEqualTo(3000L);

        Response txAfterR1 = client.getPayment(client.adminJwt(), txId);
        assertThat(txAfterR1.jsonPath().getString("status")).isEqualTo("CAPTUREE");

        // 2. Same refundId sent again -> same response, credited only once
        Response r1Dup = client.refundPayment(merchantUser.jwt(), txId, refund1, 3000L, "Retour partiel 1");
        assertThat(r1Dup.statusCode()).isEqualTo(200);
        assertThat(r1Dup.jsonPath().getString("refundId")).isEqualTo(refund1.toString());
        assertThat(r1Dup.jsonPath().getLong("refundedMinor")).isEqualTo(3000L);

        AccountSnapshot afterR1Dup = client.getAccount(customer.porteur().jwt(), customer.accountId());
        assertThat(afterR1Dup.balanceMinor()).isEqualTo(afterR1.balanceMinor());

        // 3. Exceeding refund 80.00 MAD (30 + 80 > 100) -> 409, balance unchanged
        UUID refundExceed = UUID.randomUUID();
        Response rExceed = client.refundPayment(merchantUser.jwt(), txId, refundExceed, 8000L, "Depassement");
        assertThat(rExceed.statusCode()).isEqualTo(409);

        AccountSnapshot afterExceed = client.getAccount(customer.porteur().jwt(), customer.accountId());
        assertThat(afterExceed.balanceMinor()).isEqualTo(afterR1.balanceMinor());

        // 4. Remaining refund 70.00 MAD (30 + 70 = 100) -> accepted, status REMBOURSEE, +7000
        UUID refund2 = UUID.randomUUID();
        Response r2 = client.refundPayment(merchantUser.jwt(), txId, refund2, 7000L, "Solde restant");
        assertThat(r2.statusCode()).isEqualTo(200);
        assertThat(r2.jsonPath().getString("status")).isEqualTo("REMBOURSEE");
        assertThat(r2.jsonPath().getLong("refundedMinor")).isEqualTo(10_000L);

        AccountSnapshot afterR2 = client.getAccount(customer.porteur().jwt(), customer.accountId());
        assertThat(afterR2.balanceMinor() - afterCapture.balanceMinor()).isEqualTo(10_000L);

        // 5. Same refundId after full refund (REMBOURSEE) -> 200 idempotent, no second credit
        Response r2Dup = client.refundPayment(merchantUser.jwt(), txId, refund2, 7000L, "Solde restant");
        assertThat(r2Dup.statusCode()).isEqualTo(200);
        assertThat(r2Dup.jsonPath().getString("status")).isEqualTo("REMBOURSEE");
        assertThat(client.getAccount(customer.porteur().jwt(), customer.accountId()).balanceMinor())
                .isEqualTo(afterR2.balanceMinor());
    }

    @Test
    void directFullRefundOnCapturedPayment() throws Exception {
        long amountMinor = 10_000L;
        FundedCustomer customer = client.setupFundedPorteur(50_000L);
        UUID txId = payAndCapture(customer, amountMinor);

        AccountSnapshot afterCapture = client.getAccount(customer.porteur().jwt(), customer.accountId());

        UUID refundId = UUID.randomUUID();
        Response res = client.refundPayment(merchantUser.jwt(), txId, refundId, amountMinor, "Remboursement total");
        assertThat(res.statusCode()).isEqualTo(200);
        assertThat(res.jsonPath().getString("status")).isEqualTo("REMBOURSEE");
        assertThat(res.jsonPath().getLong("refundedMinor")).isEqualTo(amountMinor);

        AccountSnapshot afterRefund = client.getAccount(customer.porteur().jwt(), customer.accountId());
        assertThat(afterRefund.balanceMinor() - afterCapture.balanceMinor()).isEqualTo(amountMinor);
    }

    @Test
    void refundRefusedBeforeCaptureAndCancelReleasesHold() throws Exception {
        long amountMinor = 10_000L;
        FundedCustomer customer = client.setupFundedPorteur(50_000L);
        AccountSnapshot before = client.getAccount(customer.porteur().jwt(), customer.accountId());

        PaymentPayload payload = PaymentPayload.of(merchantTerminal, customer.card(), amountMinor);
        Response payRes = client.payWithOtpIfRequired(client.adminJwt(), customer.porteur().jwt(), payload);
        assertThat(payRes.statusCode()).isEqualTo(201);
        assertThat(payRes.jsonPath().getString("status")).isEqualTo("AUTORISEE");

        UUID txId = payload.transactionId();
        waitForMerchantTransactionStatus(txId, "AUTORISEE", Duration.ofSeconds(10));

        // Refund before capture -> 409 INVALID_STATUS_TRANSITION
        Response refundRes = client.refundPayment(
                merchantUser.jwt(), txId, UUID.randomUUID(), amountMinor, "Avant capture");
        assertThat(refundRes.statusCode()).isEqualTo(409);

        AccountSnapshot afterRefusedRefund = client.getAccount(customer.porteur().jwt(), customer.accountId());
        assertThat(afterRefusedRefund.balanceMinor()).isEqualTo(before.balanceMinor());

        // Cancel before capture -> 200 ANNULEE and hold released. Only the merchant that owns the payment
        // may cancel it (CFL-108 ownership check): an ADMIN gets 403.
        Response cancelRes = client.cancelPayment(merchantUser.jwt(), txId);
        assertThat(cancelRes.statusCode()).isEqualTo(200);
        assertThat(cancelRes.jsonPath().getString("status")).isEqualTo("ANNULEE");

        AccountSnapshot afterCancel = waitForAvailableBalance(
                customer.porteur().jwt(), customer.accountId(), before.availableMinor(), Duration.ofSeconds(10));
        assertThat(afterCancel.availableMinor()).isEqualTo(before.availableMinor());
    }

    private UUID payAndCapture(FundedCustomer customer, long amountMinor) throws InterruptedException {
        PaymentPayload payload = PaymentPayload.of(merchantTerminal, customer.card(), amountMinor);
        Response payRes = client.payWithOtpIfRequired(client.adminJwt(), customer.porteur().jwt(), payload);
        assertThat(payRes.statusCode()).isEqualTo(201);
        assertThat(payRes.jsonPath().getString("status")).isEqualTo("AUTORISEE");

        UUID txId = payload.transactionId();
        Response capRes = client.capturePayment(client.adminJwt(), txId);
        assertThat(capRes.statusCode()).isEqualTo(200);
        assertThat(capRes.jsonPath().getString("status")).isEqualTo("CAPTUREE");

        waitForMerchantTransactionStatus(txId, "CAPTUREE", Duration.ofSeconds(10));
        return txId;
    }

    private void waitForMerchantTransactionStatus(UUID txId, String expectedStatus, Duration maxWait)
            throws InterruptedException {
        Instant deadline = Instant.now().plus(maxWait);
        while (Instant.now().isBefore(deadline)) {
            Response res = client.getMerchantTransaction(merchantUser.jwt(), merchantTerminal.merchantId(), txId);
            if (res.statusCode() == 200 && expectedStatus.equals(res.jsonPath().getString("status"))) {
                return;
            }
            Thread.sleep(300);
        }
        throw new AssertionError("Merchant transaction " + txId + " did not reach status " + expectedStatus);
    }

    private AccountSnapshot waitForAvailableBalance(
            String jwt, UUID accountId, long expectedAvailableMinor, Duration maxWait) throws InterruptedException {
        Instant deadline = Instant.now().plus(maxWait);
        AccountSnapshot snapshot;
        do {
            snapshot = client.getAccount(jwt, accountId);
            if (snapshot.availableMinor() == expectedAvailableMinor) {
                return snapshot;
            }
            Thread.sleep(400);
        } while (Instant.now().isBefore(deadline));
        return snapshot;
    }
}
