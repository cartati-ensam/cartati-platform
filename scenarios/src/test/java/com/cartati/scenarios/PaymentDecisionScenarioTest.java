package com.cartati.scenarios;

import static org.assertj.core.api.Assertions.assertThat;

import com.cartati.scenarios.ScenarioClient.AccountSnapshot;
import com.cartati.scenarios.ScenarioClient.CardCredentials;
import com.cartati.scenarios.ScenarioClient.FraudRule;
import com.cartati.scenarios.ScenarioClient.FundedCustomer;
import com.cartati.scenarios.ScenarioClient.MerchantTerminal;
import com.cartati.scenarios.ScenarioClient.PaymentPayload;
import com.cartati.scenarios.ScenarioClient.UserSession;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.restassured.response.Response;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * End-to-end scenarios "Paiement accepté" and one "Paiement refusé" per {@code RefusalCode}.
 * Run against the shared environment with {@code ./mvnw -B -Pscenarios -pl scenarios -am test}.
 * Every test creates its own cardholder, card and merchant; no PAN, CVV or OTP is ever printed.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PaymentDecisionScenarioTest {

    private static final Duration MERCHANT_WAIT = Duration.ofSeconds(12);
    private static final int MAX_CARD_CHECK_RETRIES = 3;
    private static final ObjectMapper JSON = new ObjectMapper();

    private ScenarioClient client;
    private UserSession enseignant;
    private FraudRule originalFrequencyRule;

    @BeforeAll
    void init() {
        client = new ScenarioClient();
        enseignant = client.createUserAndLogin("ENSEIGNANT", "Prof", "Decision");
        client.resetFaultMode(enseignant.jwt());
    }

    @BeforeEach
    void cleanFaultModeBeforeEach() {
        client.resetFaultMode(enseignant.jwt());
    }

    @AfterEach
    void resetEnvironment() {
        if (originalFrequencyRule != null) {
            client.updateFraudRule(originalFrequencyRule);
            originalFrequencyRule = null;
        }
        client.resetFaultMode(enseignant.jwt());
    }

    @Test
    void paiementAccepteAvecOtpReserveLeMontantEtApparaitChezLeMarchand() throws Exception {
        Fixture f = newFixture(50_000L, 50_000L);
        long amountMinor = 4_200L;
        AccountSnapshot before = client.getAccount(f.customer().porteur().jwt(), f.customer().accountId());

        PaymentPayload payload = PaymentPayload.of(f.terminal(), f.customer().card(), amountMinor);
        Response res = pay(f, payload);
        if (isSlowCardCheckRefusal(res)) {
            Thread.sleep(1_000);
            payload = payload.withFreshTransaction();
            res = pay(f, payload);
        }

        assertThat(res.statusCode()).isEqualTo(201);
        assertThat(res.jsonPath().getString("status")).isEqualTo("AUTORISEE");

        AccountSnapshot after = client.getAccount(f.customer().porteur().jwt(), f.customer().accountId());
        assertThat(before.availableMinor() - after.availableMinor()).isEqualTo(amountMinor);
        assertThat(after.holdMinor() - before.holdMinor()).isEqualTo(amountMinor);

        assertMerchantProjection(f, payload.transactionId(), "AUTORISEE", payload.card().pan());
    }

    @Test
    void refusSoldeInsuffisantQuandLeMontantDepasseLeSoldeMaisPasLePlafondDeLaCarte() throws Exception {
        Fixture f = newFixture(5_000L, 100_000L);
        payAndAssertRefusal(f, 6_000L, "SOLDE_INSUFFISANT");
    }

    @Test
    void refusPlafondDepasseApresBaissementDuPlafondJournalier() throws Exception {
        Fixture f = newFixture(50_000L, 50_000L);
        client.changeCardLimits(
                f.customer().porteur().jwt(), f.customer().card().cardId(), 10_000L, 50_000L);
        payAndAssertRefusal(f, 20_000L, "PLAFOND_DEPASSE");
    }

    @Test
    void refusCarteBloqueeApresBlocageCoteCardService() throws Exception {
        Fixture f = newFixture(50_000L, 50_000L);
        client.blockCard(f.customer().porteur().jwt(), f.customer().card().cardId(), "Blocage scenario");
        payAndAssertRefusal(f, 2_000L, "CARTE_BLOQUEE");
    }

    @Test
    void refusCarteExpireeAvecUneDateDExpirationDifferente() throws Exception {
        Fixture f = newFixture(50_000L, 50_000L);
        CardCredentials card = f.customer().card();
        CardCredentials wrongExpiry = new CardCredentials(card.cardId(), card.pan(), "01/20", card.cvv());
        payAndAssertRefusal(f, PaymentPayload.of(f.terminal(), wrongExpiry, 2_000L), "CARTE_EXPIREE");
    }

    @Test
    void refusCvvInvalideAvecUnMauvaisCodeDeSecurite() throws Exception {
        Fixture f = newFixture(50_000L, 50_000L);
        CardCredentials card = f.customer().card();
        CardCredentials wrongCvv = new CardCredentials(card.cardId(), card.pan(), card.expiry(), "000");
        payAndAssertRefusal(f, PaymentPayload.of(f.terminal(), wrongCvv, 2_000L), "CVV_INVALIDE");
    }

    @Test
    void refusCarteInconnueAvecUnPanValideLuhnJamaisEmit() throws Exception {
        Fixture f = newFixture(50_000L, 50_000L);
        CardCredentials card = f.customer().card();
        CardCredentials unknown = new CardCredentials(
                null, ScenarioClient.unissuedPan(), card.expiry(), card.cvv());
        payAndAssertRefusal(f, PaymentPayload.of(f.terminal(), unknown, 2_000L), "CARTE_INCONNUE");
    }

    @Test
    void refusOtpInvalideApresRenvoiDUnMauvaisCode() throws Exception {
        Fixture f = newFixture(50_000L, 50_000L);
        AccountSnapshot before = client.getAccount(f.customer().porteur().jwt(), f.customer().accountId());

        PaymentPayload payload = PaymentPayload.of(f.terminal(), f.customer().card(), 2_000L);
        Response challenge = client.sendPaymentRaw(client.adminJwt(), payload);
        assertThat(challenge.statusCode()).isEqualTo(201);
        assertThat(challenge.jsonPath().getString("status")).isEqualTo("OTP_REQUIRED");

        // issuer-service allows 3 wrong attempts before refusing (application.yml: otp.max-attempts=3).
        Response refused = null;
        for (int attempt = 1; attempt <= 3; attempt++) {
            refused = client.sendPaymentRaw(client.adminJwt(), payload.withOtp("000000"));
        }
        assertRefusalResponse(refused, "OTP_INVALIDE");
        assertNoMoneyMoved(
                before, client.getAccount(f.customer().porteur().jwt(), f.customer().accountId()));
        assertMerchantProjection(f, payload.transactionId(), "REFUSEE", payload.card().pan());
    }

    @Test
    void refusBanqueIndisponibleAvecLeModePanneDuSwitch() throws Exception {
        Fixture f = newFixture(50_000L, 50_000L);
        client.setFaultMode(enseignant.jwt(), "BANQUE_INDISPONIBLE", true, null);
        payAndAssertRefusal(f, 2_000L, "BANQUE_INDISPONIBLE");
    }

    @Test
    void refusSuspicionFraudeApresDeuxPaiementsAvecLaMememeCarte() throws Exception {
        Fixture f = newFixture(50_000L, 50_000L);

        originalFrequencyRule = client.getFraudRule("FREQUENCY_DEFAULT");
        Map<String, Object> params = new LinkedHashMap<>(originalFrequencyRule.params());
        params.put("maxCount", 1);
        params.put("windowMinutes", 10);
        client.updateFraudRule(new FraudRule(
                originalFrequencyRule.code(),
                originalFrequencyRule.ruleType(),
                params,
                "DENY",
                true));

        PaymentPayload accepted = PaymentPayload.of(f.terminal(), f.customer().card(), 2_000L);
        Response first = client.payWithOtpIfRequired(client.adminJwt(), f.customer().porteur().jwt(), accepted);
        assertThat(first.statusCode()).isEqualTo(201);
        assertThat(first.jsonPath().getString("status")).isEqualTo("AUTORISEE");

        AccountSnapshot beforeSecond = client.getAccount(f.customer().porteur().jwt(), f.customer().accountId());
        PaymentPayload second = PaymentPayload.of(f.terminal(), f.customer().card(), 2_000L);
        Response refused = client.payWithOtpIfRequired(client.adminJwt(), f.customer().porteur().jwt(), second);
        assertRefusalResponse(refused, "SUSPICION_FRAUDE");
        assertNoMoneyMoved(
                beforeSecond, client.getAccount(f.customer().porteur().jwt(), f.customer().accountId()));
        assertMerchantProjection(f, second.transactionId(), "REFUSEE", second.card().pan());
    }

    private Fixture newFixture(long initialBalanceMinor, long cardMaxMinor) {
        FundedCustomer customer = client.setupFundedPorteur(initialBalanceMinor, cardMaxMinor);
        client.waitForCardSnapshot(
                customer.porteur().jwt(), customer.card().cardId(), Duration.ofSeconds(15));
        UserSession merchant = client.createUserAndLogin("MERCHANT", "Karim", "Decision");
        MerchantTerminal terminal = client.createMerchantAndTerminal(merchant.userId());
        return new Fixture(customer, merchant, terminal);
    }

    private void payAndAssertRefusal(Fixture f, long amountMinor, String expectedCode) throws Exception {
        payAndAssertRefusal(f, PaymentPayload.of(f.terminal(), f.customer().card(), amountMinor), expectedCode);
    }

    private void payAndAssertRefusal(Fixture f, PaymentPayload payload, String expectedCode) throws Exception {
        AccountSnapshot before = client.getAccount(f.customer().porteur().jwt(), f.customer().accountId());

        PaymentPayload effective = payload;
        Response res = pay(f, effective);
        for (int attempt = 0;
                attempt < MAX_CARD_CHECK_RETRIES
                        && !"BANQUE_INDISPONIBLE".equals(expectedCode)
                        && isSlowCardCheckRefusal(res);
                attempt++) {
            // A transient issuer -> card-service latency can exceed the 2 s authorization budget.
            // Each attempt is already decided, so retry with a fresh transaction id.
            Thread.sleep(1_000);
            effective = payload.withFreshTransaction();
            res = pay(f, effective);
        }

        assertRefusalResponse(res, expectedCode);
        assertNoMoneyMoved(
                before, client.getAccount(f.customer().porteur().jwt(), f.customer().accountId()));
        assertMerchantProjection(f, effective.transactionId(), "REFUSEE", effective.card().pan());
    }

    private Response pay(Fixture f, PaymentPayload payload) {
        return client.payWithOtpIfRequired(
                client.adminJwt(), f.customer().porteur().jwt(), payload);
    }

    private static boolean isSlowCardCheckRefusal(Response res) {
        return res.statusCode() == 201
                && "BANQUE_INDISPONIBLE".equals(res.jsonPath().getString("refusalCode"));
    }

    private static void assertRefusalResponse(Response res, String expectedCode) {
        assertThat(res.statusCode()).isEqualTo(201);
        assertThat(res.jsonPath().getString("status")).isEqualTo("REFUSEE");
        assertThat(res.jsonPath().getString("refusalCode")).isEqualTo(expectedCode);
    }

    private static void assertNoMoneyMoved(AccountSnapshot before, AccountSnapshot after) {
        assertThat(after.availableMinor()).as("available balance").isEqualTo(before.availableMinor());
        assertThat(after.holdMinor()).as("held balance").isEqualTo(before.holdMinor());
    }

    private void assertMerchantProjection(Fixture f, UUID transactionId, String expectedStatus, String pan)
            throws Exception {
        String cvv = f.customer().card().cvv();
        Instant deadline = Instant.now().plus(MERCHANT_WAIT);
        while (Instant.now().isBefore(deadline)) {
            Response res = client.listMerchantTransactions(f.merchant().jwt(), f.terminal().merchantId());
            if (res.statusCode() == 200) {
                assertNoCardSecret(JSON.readTree(res.asString()), pan, cvv);

                List<Map<String, Object>> rows = res.jsonPath().getList("content");
                for (Map<String, Object> row : rows) {
                    if (Objects.equals(transactionId.toString(), row.get("transactionId"))
                            && expectedStatus.equals(row.get("status"))) {
                        assertThat(row.get("maskedPan"))
                                .as("transaction uses the masked PAN only")
                                .isEqualTo(ScenarioClient.maskedPan(pan));
                        return;
                    }
                }
            }
            Thread.sleep(300);
        }
        throw new AssertionError("Merchant transaction " + transactionId + " did not reach " + expectedStatus);
    }

    private static void assertNoCardSecret(JsonNode node, String pan, String cvv) {
        if (node.isTextual()) {
            assertThat(node.textValue()).as("merchant list must not expose the PAN").isNotEqualTo(pan);
            assertThat(node.textValue()).as("merchant list must not expose the CVV").isNotEqualTo(cvv);
            return;
        }
        if (node.isObject()) {
            node.fields().forEachRemaining(entry -> {
                assertThat(entry.getKey())
                        .as("merchant list must not contain a PAN/CVV field")
                        .isNotEqualTo("pan")
                        .isNotEqualTo("cvv");
                assertNoCardSecret(entry.getValue(), pan, cvv);
            });
            return;
        }
        if (node.isArray()) {
            node.forEach(child -> assertNoCardSecret(child, pan, cvv));
        }
    }

    private record Fixture(FundedCustomer customer, UserSession merchant, MerchantTerminal terminal) {
    }
}
