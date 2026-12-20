package com.cartati.scenarios;

import static org.assertj.core.api.Assertions.assertThat;

import com.cartati.scenarios.ScenarioClient.AccountSnapshot;
import com.cartati.scenarios.ScenarioClient.FundedCustomer;
import com.cartati.scenarios.ScenarioClient.MerchantTerminal;
import com.cartati.scenarios.ScenarioClient.PaymentPayload;
import com.cartati.scenarios.ScenarioClient.UserSession;
import io.restassured.response.Response;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * CFL-95: End-to-end integration scenario "Même demande envoyée deux fois".
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DuplicateRequestScenarioTest {

    private ScenarioClient client;
    private UserSession enseignant;

    @BeforeAll
    void init() {
        client = new ScenarioClient();
        enseignant = client.createUserAndLogin("ENSEIGNANT", "Prof", "Scenario");
        client.resetFaultMode(enseignant.jwt());
    }

    @AfterEach
    void resetFaults() {
        client.resetFaultMode(enseignant.jwt());
    }

    @Test
    void duplicateRequestTwiceInARowProducesSingleDebitAndIdenticalResponse() {
        long amountMinor = 3500L;
        FundedCustomer customer = client.setupFundedPorteur(50_000L);
        MerchantTerminal mt = client.createMerchantAndTerminal();

        AccountSnapshot before = client.getAccount(customer.porteur().jwt(), customer.accountId());

        PaymentPayload payload = PaymentPayload.of(mt, customer.card(), amountMinor);
        Response first = client.payWithOtpIfRequired(client.adminJwt(), customer.porteur().jwt(), payload);
        assertThat(first.statusCode()).isEqualTo(201);
        assertThat(first.jsonPath().getString("status")).isEqualTo("AUTORISEE");

        Response second = client.sendPaymentRaw(client.adminJwt(), payload);
        assertThat(second.statusCode()).isEqualTo(201);
        assertThat(second.jsonPath().getString("transactionId"))
                .isEqualTo(first.jsonPath().getString("transactionId"));
        assertThat(second.jsonPath().getString("status"))
                .isEqualTo(first.jsonPath().getString("status"));
        assertThat(second.jsonPath().getString("authorizationCode"))
                .isEqualTo(first.jsonPath().getString("authorizationCode"));

        AccountSnapshot after = client.getAccount(customer.porteur().jwt(), customer.accountId());
        assertThat(before.availableMinor() - after.availableMinor()).isEqualTo(amountMinor);
    }

    @Test
    void concurrentDuplicateRequestsProduceSingleDebit() throws Exception {
        long amountMinor = 4200L;
        FundedCustomer customer = client.setupFundedPorteur(50_000L);
        MerchantTerminal mt = client.createMerchantAndTerminal();

        AccountSnapshot before = client.getAccount(customer.porteur().jwt(), customer.accountId());
        PaymentPayload payload = PaymentPayload.of(mt, customer.card(), amountMinor);

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<Response> task = () -> {
                ready.countDown();
                go.await();
                return client.sendPaymentRaw(client.adminJwt(), payload);
            };
            Future<Response> f1 = pool.submit(task);
            Future<Response> f2 = pool.submit(task);
            ready.await();
            go.countDown();

            Response r1 = f1.get();
            Response r2 = f2.get();
            assertThat(List.of(r1.statusCode(), r2.statusCode())).containsOnly(201);
            assertThat(r1.jsonPath().getString("transactionId")).isEqualTo(payload.transactionId().toString());
            assertThat(r2.jsonPath().getString("transactionId")).isEqualTo(payload.transactionId().toString());
        } finally {
            pool.shutdownNow();
        }

        Response settled = client.pollPaymentUntilFinal(
                client.adminJwt(), payload.transactionId(), Duration.ofSeconds(10));
        if ("OTP_REQUIRED".equals(settled.jsonPath().getString("status"))) {
            String otp = client.fetchPendingOtp(customer.porteur().jwt());
            settled = client.sendPaymentRaw(client.adminJwt(), payload.withOtp(otp));
        }
        assertThat(settled.jsonPath().getString("status")).isEqualTo("AUTORISEE");

        AccountSnapshot after = client.getAccount(customer.porteur().jwt(), customer.accountId());
        assertThat(before.availableMinor() - after.availableMinor()).isEqualTo(amountMinor);
    }

    @Test
    void sameTransactionIdWithDifferentAmountReturns409IdempotencyConflict() {
        long firstAmountMinor = 2500L;
        FundedCustomer customer = client.setupFundedPorteur(50_000L);
        MerchantTerminal mt = client.createMerchantAndTerminal();

        PaymentPayload payload = PaymentPayload.of(mt, customer.card(), firstAmountMinor);
        Response first = client.payWithOtpIfRequired(client.adminJwt(), customer.porteur().jwt(), payload);
        assertThat(first.statusCode()).isEqualTo(201);
        assertThat(first.jsonPath().getString("status")).isEqualTo("AUTORISEE");

        AccountSnapshot afterFirst = client.getAccount(customer.porteur().jwt(), customer.accountId());

        Response conflict = client.sendPaymentRaw(client.adminJwt(), payload.withAmount(4900L));
        assertThat(conflict.statusCode()).isEqualTo(409);
        assertThat(conflict.jsonPath().getString("code")).isEqualTo("IDEMPOTENCY_CONFLICT");

        AccountSnapshot afterConflict = client.getAccount(customer.porteur().jwt(), customer.accountId());
        assertThat(afterConflict.availableMinor()).isEqualTo(afterFirst.availableMinor());
    }

    @Test
    void messageDupliqueFaultModeStillProducesSingleDebit() {
        long amountMinor = 3100L;
        FundedCustomer customer = client.setupFundedPorteur(50_000L);
        MerchantTerminal mt = client.createMerchantAndTerminal();

        AccountSnapshot before = client.getAccount(customer.porteur().jwt(), customer.accountId());

        client.setFaultMode(enseignant.jwt(), "MESSAGE_DUPLIQUE", true, null);

        PaymentPayload payload = PaymentPayload.of(mt, customer.card(), amountMinor);
        Response res = client.payWithOtpIfRequired(client.adminJwt(), customer.porteur().jwt(), payload);
        assertThat(res.statusCode()).isEqualTo(201);
        assertThat(res.jsonPath().getString("status")).isEqualTo("AUTORISEE");

        AccountSnapshot after = client.getAccount(customer.porteur().jwt(), customer.accountId());
        assertThat(before.availableMinor() - after.availableMinor()).isEqualTo(amountMinor);
    }
}
