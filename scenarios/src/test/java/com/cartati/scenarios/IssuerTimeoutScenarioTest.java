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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * CFL-94: End-to-end integration scenario "Timeout chez l'émetteur suivi d'une annulation automatique".
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class IssuerTimeoutScenarioTest {

    private ScenarioClient client;
    private UserSession enseignant;

    @BeforeAll
    void init() {
        client = new ScenarioClient();
        enseignant = client.createUserAndLogin("ENSEIGNANT", "Prof", "Timeout");
        client.resetFaultMode(enseignant.jwt());
    }

    @AfterEach
    void resetFaults() {
        client.resetFaultMode(enseignant.jwt());
    }

    @Test
    void banqueLenteTriggersSwitchTimeoutReversalAndRestoresBalance() throws Exception {
        long amountMinor = 4500L;
        FundedCustomer customer = client.setupFundedPorteur(50_000L);
        MerchantTerminal mt = client.createMerchantAndTerminal();

        AccountSnapshot before = client.getAccount(customer.porteur().jwt(), customer.accountId());

        client.setFaultMode(enseignant.jwt(), "BANQUE_LENTE", true, 4000);

        PaymentPayload payload = PaymentPayload.of(mt, customer.card(), amountMinor);
        Response initial = client.payWithOtpIfRequired(client.adminJwt(), customer.porteur().jwt(), payload);
        assertThat(initial.statusCode()).isEqualTo(201);

        UUID txId = payload.transactionId();
        System.out.println("CFL-94 BANQUE_LENTE transactionId=" + txId);

        Response finalRes = client.pollPaymentUntilFinal(client.adminJwt(), txId, Duration.ofSeconds(12));
        assertThat(finalRes.statusCode()).isEqualTo(200);
        assertThat(finalRes.jsonPath().getString("status")).isEqualTo("REFUSEE");
        assertThat(finalRes.jsonPath().getString("refusalCode")).isEqualTo("BANQUE_INDISPONIBLE");

        AccountSnapshot after = waitForBalanceRestore(
                customer.porteur().jwt(), customer.accountId(), before.availableMinor(), Duration.ofSeconds(12));
        assertThat(after.availableMinor()).isEqualTo(before.availableMinor());

        Response journal = client.getSwitchJournal(enseignant.jwt(), txId);
        if (journal.statusCode() == 200) {
            assertThat(journal.jsonPath().getList("content")).isNotEmpty();
            assertThat(journal.jsonPath().getString("content[0].transactionId")).isEqualTo(txId.toString());
            assertThat(journal.jsonPath().getBoolean("content[0].reversalSent")).isTrue();
            assertThat(journal.jsonPath().getString("content[0].fault")).isEqualTo("BANQUE_LENTE");
        } else {
            assertThat(journal.statusCode()).isIn(404, 405);
            System.out.println("CFL-94 note: /api/admin/fault-mode/journal returned HTTP "
                    + journal.statusCode() + " (CFL-101 not yet deployed on switch-service)");
        }
    }

    @Test
    void reponsePerdueEndsInFinalStatusWithoutDoubleDebitOrChargingRefusedPayment() throws Exception {
        long amountMinor = 3800L;
        FundedCustomer customer = client.setupFundedPorteur(50_000L);
        MerchantTerminal mt = client.createMerchantAndTerminal();

        AccountSnapshot before = client.getAccount(customer.porteur().jwt(), customer.accountId());

        client.setFaultMode(enseignant.jwt(), "REPONSE_PERDUE", true, null);

        PaymentPayload payload = PaymentPayload.of(mt, customer.card(), amountMinor);
        Response initial = client.payWithOtpIfRequired(client.adminJwt(), customer.porteur().jwt(), payload);
        assertThat(initial.statusCode()).isEqualTo(201);

        UUID txId = payload.transactionId();
        Response finalRes = client.pollPaymentUntilFinal(client.adminJwt(), txId, Duration.ofSeconds(15));
        assertThat(finalRes.statusCode()).isEqualTo(200);
        String finalStatus = finalRes.jsonPath().getString("status");
        assertThat(finalStatus).isIn("AUTORISEE", "REFUSEE", "ANNULEE");

        if ("AUTORISEE".equals(finalStatus)) {
            AccountSnapshot after = client.getAccount(customer.porteur().jwt(), customer.accountId());
            assertThat(before.availableMinor() - after.availableMinor()).isEqualTo(amountMinor);
        } else {
            AccountSnapshot after = waitForBalanceRestore(
                    customer.porteur().jwt(), customer.accountId(), before.availableMinor(), Duration.ofSeconds(12));
            assertThat(after.availableMinor()).isEqualTo(before.availableMinor());
        }
    }

    @Test
    void banqueIndisponibleRefusesImmediatelyWithoutChangingBalance() {
        long amountMinor = 2900L;
        FundedCustomer customer = client.setupFundedPorteur(50_000L);
        MerchantTerminal mt = client.createMerchantAndTerminal();

        AccountSnapshot before = client.getAccount(customer.porteur().jwt(), customer.accountId());

        client.setFaultMode(enseignant.jwt(), "BANQUE_INDISPONIBLE", true, null);

        PaymentPayload payload = PaymentPayload.of(mt, customer.card(), amountMinor);
        Response res = client.payWithOtpIfRequired(client.adminJwt(), customer.porteur().jwt(), payload);
        assertThat(res.statusCode()).isEqualTo(201);
        assertThat(res.jsonPath().getString("status")).isEqualTo("REFUSEE");
        assertThat(res.jsonPath().getString("refusalCode")).isEqualTo("BANQUE_INDISPONIBLE");

        AccountSnapshot after = client.getAccount(customer.porteur().jwt(), customer.accountId());
        assertThat(after.availableMinor()).isEqualTo(before.availableMinor());
    }

    private AccountSnapshot waitForBalanceRestore(
            String jwt, UUID accountId, long expectedAvailableMinor, Duration maxWait) throws InterruptedException {
        Instant deadline = Instant.now().plus(maxWait);
        AccountSnapshot snapshot;
        do {
            snapshot = client.getAccount(jwt, accountId);
            if (snapshot.availableMinor() == expectedAvailableMinor) {
                return snapshot;
            }
            Thread.sleep(500);
        } while (Instant.now().isBefore(deadline));
        return snapshot;
    }
}
