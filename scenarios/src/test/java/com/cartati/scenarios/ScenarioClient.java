package com.cartati.scenarios;

import static io.restassured.RestAssured.given;

import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Shared HTTP client for CARTATI end-to-end integration scenarios (CFL-94, CFL-95, CFL-112, CFL-119, CFL-136,
 * payment accept/refuse decisions). All calls go through the API Gateway (default http://localhost:8080),
 * except the end-of-day clearing (CFL-119) and fraud-rule setup: /api/clearing/** and /api/fraud/** are not
 * routed by the gateway, so they go directly to switch-service (default http://localhost:8084) and
 * fraud-service (default http://localhost:8089), published on 127.0.0.1 only. Clearing uses
 * CLEARING_ACCESS_TOKEN from deploy/.env. Never logs PAN, CVV, OTP or passwords.
 */
public class ScenarioClient {

    private static final Set<String> FINAL_STATUSES = Set.of(
            "AUTORISEE", "REFUSEE", "ANNULEE", "CAPTUREE", "REMBOURSEE");

    private final String baseUrl;
    private final String adminPhone;
    private final String adminPassword;
    private final String switchUrl;
    private final String fraudUrl;
    private final String clearingToken;
    private String adminJwt;

    public ScenarioClient() {
        Map<String, String> dotEnv = loadDotEnv();
        this.baseUrl = resolve("scenario.baseUrl", "SCENARIO_BASE_URL", dotEnv, "http://localhost:8080");
        this.adminPhone = resolve("scenario.adminPhone", "ADMIN_PHONE", dotEnv, "0600000000");
        this.adminPassword = resolve("scenario.adminPassword", "ADMIN_PASSWORD", dotEnv, "change-me");
        this.switchUrl = resolve("scenario.switchUrl", "SCENARIO_SWITCH_URL", dotEnv, "http://localhost:8084");
        this.fraudUrl = resolve("scenario.fraudUrl", "SCENARIO_FRAUD_URL", dotEnv, "http://localhost:8089");
        this.clearingToken = resolve("scenario.clearingToken", "CLEARING_ACCESS_TOKEN", dotEnv, "");
        RestAssured.baseURI = this.baseUrl;
        warmUpPaymentChainOnce();
    }

    private static final int WARM_UP_ATTEMPTS = 5;
    private static boolean warmedUp;

    /**
     * The switch gives fraud-service 300 ms and refuses when it gets no answer (fail-closed), so the first
     * payment after a deploy or a restart (cold JVMs) can come back BANQUE_INDISPONIBLE. One throwaway
     * payment per test run, before any scenario, warms the whole chain: the scenarios themselves never
     * retry, so a BANQUE_INDISPONIBLE inside a scenario is a real failure. Best effort: if the chain stays
     * unavailable (e.g. a fault mode left on), the scenarios report it themselves.
     */
    private void warmUpPaymentChainOnce() {
        synchronized (ScenarioClient.class) {
            if (warmedUp) {
                return;
            }
            warmedUp = true;
        }
        FundedCustomer customer = setupFundedPorteur(10_000L);
        waitForCardSnapshot(customer.porteur().jwt(), customer.card().cardId(), Duration.ofSeconds(15));
        UserSession merchant = createUserAndLogin("MERCHANT", "Warm", "Up");
        MerchantTerminal terminal = createMerchantAndTerminal(merchant.userId());
        for (int attempt = 1; attempt <= WARM_UP_ATTEMPTS; attempt++) {
            Response res = payWithOtpIfRequired(
                    adminJwt(), customer.porteur().jwt(), PaymentPayload.of(terminal, customer.card(), 100L));
            if (!"BANQUE_INDISPONIBLE".equals(res.jsonPath().getString("refusalCode"))) {
                return;
            }
            sleepMillis(1_000);
        }
    }

    public String baseUrl() {
        return baseUrl;
    }

    public synchronized String adminJwt() {
        if (adminJwt == null) {
            Response first = given()
                    .contentType(ContentType.JSON)
                    .body(Map.of("phoneNumber", adminPhone, "password", adminPassword))
                    .when()
                    .post("/api/auth/login");

            String activePassword = adminPassword;
            if (first.statusCode() == 401) {
                activePassword = adminPassword + "A1!";
                first = given()
                        .contentType(ContentType.JSON)
                        .body(Map.of("phoneNumber", adminPhone, "password", activePassword))
                        .when()
                        .post("/api/auth/login");
            }
            first.then().statusCode(200);

            String token = first.jsonPath().getString("accessToken");
            if (first.jsonPath().getBoolean("passwordChangeRequired")) {
                String updated = adminPassword + "A1!";
                authed(token)
                        .body(Map.of("currentPassword", activePassword, "newPassword", updated))
                        .when()
                        .post("/api/auth/change-password")
                        .then()
                        .statusCode(204);
                token = login(adminPhone, updated).accessToken();
            }
            adminJwt = token;
        }
        return adminJwt;
    }

    public LoginResult login(String phoneNumber, String password) {
        Response res = given()
                .contentType(ContentType.JSON)
                .body(Map.of("phoneNumber", phoneNumber, "password", password))
                .when()
                .post("/api/auth/login")
                .then()
                .statusCode(200)
                .extract()
                .response();

        return new LoginResult(
                res.jsonPath().getString("accessToken"),
                UUID.fromString(res.jsonPath().getString("userId")),
                res.jsonPath().getString("role"),
                res.jsonPath().getBoolean("passwordChangeRequired"));
    }

    public UserSession createUserAndLogin(String role, String firstName, String lastName) {
        String phone = randomMoroccanPhone();
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Map<String, Object> body = Map.of(
                "phoneNumber", phone,
                "firstName", firstName,
                "lastName", lastName,
                "email", role.toLowerCase() + "." + suffix + "@cartati.test",
                "nationalId", "CN" + suffix.toUpperCase(),
                "role", role);

        Response created = authed(adminJwt())
                .body(body)
                .when()
                .post("/api/users")
                .then()
                .statusCode(201)
                .extract()
                .response();

        UUID userId = UUID.fromString(created.jsonPath().getString("user.id"));
        String tempPassword = created.jsonPath().getString("temporaryPassword");

        LoginResult firstLogin = login(phone, tempPassword);
        String jwt = firstLogin.accessToken();
        if (firstLogin.passwordChangeRequired()) {
            String newPassword = "Cartati!" + suffix + "99";
            authed(jwt)
                    .body(Map.of("currentPassword", tempPassword, "newPassword", newPassword))
                    .when()
                    .post("/api/auth/change-password")
                    .then()
                    .statusCode(204);
            jwt = login(phone, newPassword).accessToken();
        }
        return new UserSession(userId, phone, jwt);
    }

    public UUID createCardholder(UUID userId, String firstName, String lastName, String phoneNumber) {
        Response res = authed(adminJwt())
                .body(Map.of(
                        "userId", userId.toString(),
                        "firstName", firstName,
                        "lastName", lastName,
                        "phoneNumber", phoneNumber))
                .when()
                .post("/api/cardholders")
                .then()
                .statusCode(201)
                .extract()
                .response();
        return UUID.fromString(res.jsonPath().getString("id"));
    }

    public UUID openCheckingAccount(UUID ownerUserId) {
        Response res = authed(adminJwt())
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .body(Map.of(
                        "ownerUserId", ownerUserId.toString(),
                        "type", "CHECKING",
                        "currency", "MAD"))
                .when()
                .post("/api/issuer/accounts")
                .then()
                .statusCode(201)
                .extract()
                .response();
        return UUID.fromString(res.jsonPath().getString("id"));
    }

    public void deposit(UUID accountId, long amountMinor, String label) {
        authed(adminJwt())
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .body(Map.of(
                        "amountMinor", amountMinor,
                        "currency", "MAD",
                        "label", label))
                .when()
                .post("/api/issuer/accounts/{accountId}/deposits", accountId)
                .then()
                .statusCode(200);
    }

    public UUID issueClassicCard(UUID holderId, UUID accountId) {
        Response res = authed(adminJwt())
                .body(Map.of(
                        "holderId", holderId.toString(),
                        "accountId", accountId.toString(),
                        "productType", "CLASSIC"))
                .when()
                .post("/api/cards")
                .then()
                .statusCode(201)
                .extract()
                .response();
        return UUID.fromString(res.jsonPath().getString("card.id"));
    }

    public CardCredentials createVirtualCard(
            String porteurJwt, UUID parentCardId, boolean singleUse, long maxAmountMinor) {
        Response res = authed(porteurJwt)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .body(Map.of(
                        "parentCardId", parentCardId.toString(),
                        "singleUse", singleUse,
                        "validityHours", 2,
                        "maxAmountMinor", maxAmountMinor))
                .when()
                .post("/api/cards/virtual")
                .then()
                .statusCode(201)
                .extract()
                .response();

        int month = res.jsonPath().getInt("card.expiryMonth");
        int year = res.jsonPath().getInt("card.expiryYear") % 100;
        String expiry = String.format("%02d/%02d", month, year);
        return new CardCredentials(
                UUID.fromString(res.jsonPath().getString("card.id")),
                res.jsonPath().getString("pan"),
                expiry,
                res.jsonPath().getString("cvv"));
    }

    public FundedCustomer setupFundedPorteur(long initialBalanceMinor) {
        return setupFundedPorteur(initialBalanceMinor, initialBalanceMinor);
    }

    /**
     * The card maximum can be larger than the account balance: that is how the scenario gets a clean
     * SOLDE_INSUFFISANT instead of a PLAFOND_DEPASSE from the virtual-card maximum.
     */
    public FundedCustomer setupFundedPorteur(long initialBalanceMinor, long cardMaxMinor) {
        UserSession porteur = createUserAndLogin("CLIENT", "Amira", "Test");
        UUID holderId = createCardholder(porteur.userId(), "Amira", "Test", porteur.phoneNumber());
        UUID accountId = openCheckingAccount(porteur.userId());
        deposit(accountId, initialBalanceMinor, "Depot scenario");
        UUID parentCardId = issueClassicCard(holderId, accountId);
        CardCredentials card = createVirtualCard(porteur.jwt(), parentCardId, false, cardMaxMinor);
        // Allow RabbitMQ card.status.changed to sync the new virtual card into issuer_db.
        sleepMillis(350);
        return new FundedCustomer(porteur, holderId, accountId, parentCardId, card);
    }

    public MerchantTerminal createMerchantAndTerminal() {
        return createMerchantAndTerminal(null);
    }

    public MerchantTerminal createMerchantAndTerminal(UUID ownerUserId) {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Map<String, Object> merchantBody = new LinkedHashMap<>();
        merchantBody.put("name", "Shop-" + suffix);
        merchantBody.put("legalId", "RC-" + suffix);
        if (ownerUserId != null) {
            merchantBody.put("ownerUserId", ownerUserId.toString());
        }
        Response merchantRes = authed(adminJwt())
                .body(merchantBody)
                .when()
                .post("/api/merchants")
                .then()
                .statusCode(201)
                .extract()
                .response();
        UUID merchantId = UUID.fromString(merchantRes.jsonPath().getString("id"));

        Response termRes = authed(adminJwt())
                .body(Map.of(
                        "label", "TPE-" + suffix,
                        "type", "CARD"))
                .when()
                .post("/api/merchants/{merchantId}/terminals", merchantId)
                .then()
                .statusCode(201)
                .extract()
                .response();
        UUID terminalId = UUID.fromString(termRes.jsonPath().getString("id"));
        return new MerchantTerminal(merchantId, terminalId);
    }

    public Response sendPaymentRaw(String jwt, PaymentPayload payload) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("idempotencyKey", payload.idempotencyKey());
        body.put("transactionId", payload.transactionId().toString());
        body.put("merchantId", payload.merchantId().toString());
        body.put("terminalId", payload.terminalId().toString());
        body.put("amountMinor", payload.amountMinor());
        body.put("currency", "MAD");
        body.put("pan", payload.card().pan());
        body.put("expiry", payload.card().expiry());
        body.put("cvv", payload.card().cvv());
        body.put("channel", "ECOMMERCE");
        if (payload.otp() != null) {
            body.put("otp", payload.otp());
        }
        return authed(jwt)
                .body(body)
                .when()
                .post("/api/acquirer/payments");
    }

    public Response payWithOtpIfRequired(String callerJwt, String porteurJwt, PaymentPayload payload) {
        Response res = sendPaymentRaw(callerJwt, payload);
        if (res.statusCode() == 201 && "OTP_REQUIRED".equals(res.jsonPath().getString("status"))) {
            String otp = fetchPendingOtp(porteurJwt);
            res = sendPaymentRaw(callerJwt, payload.withOtp(otp));
        }
        return res;
    }

    public String fetchPendingOtp(String porteurJwt) {
        for (int attempt = 0; attempt < 6; attempt++) {
            Response res = authed(porteurJwt)
                    .when()
                    .get("/api/issuer/otp/pending");
            if (res.statusCode() == 200) {
                return res.jsonPath().getString("code");
            }
            if (res.statusCode() != 204) {
                res.then().statusCode(200);
            }
            sleepMillis(300);
        }
        throw new IllegalStateException("No pending OTP found after retries");
    }

    /** card.status.changed is async: wait until issuer-service knows the new card before paying with it. */
    public void waitForCardSnapshot(String porteurJwt, UUID cardId, Duration maxWait) {
        Instant deadline = Instant.now().plus(maxWait);
        do {
            Response res = authed(porteurJwt)
                    .when()
                    .get("/api/issuer/cards/{cardId}/usage", cardId);
            if (res.statusCode() == 200) {
                return;
            }
            if (res.statusCode() != 404) {
                res.then().statusCode(200);
            }
            sleepMillis(250);
        } while (Instant.now().isBefore(deadline));
        throw new IllegalStateException("Card snapshot " + cardId + " not visible in issuer-service");
    }

    public Response getPayment(String jwt, UUID transactionId) {
        return authed(jwt)
                .when()
                .get("/api/acquirer/payments/{transactionId}", transactionId);
    }

    public Response pollPaymentUntilFinal(String jwt, UUID transactionId, Duration maxWait) {
        Instant deadline = Instant.now().plus(maxWait);
        Response latest;
        do {
            latest = getPayment(jwt, transactionId);
            if (latest.statusCode() == 200) {
                String status = latest.jsonPath().getString("status");
                if (FINAL_STATUSES.contains(status)) {
                    return latest;
                }
            }
            sleepMillis(500);
        } while (Instant.now().isBefore(deadline));
        return latest;
    }

    public AccountSnapshot getAccount(String jwt, UUID accountId) {
        Response res = authed(jwt)
                .when()
                .get("/api/issuer/accounts/{accountId}", accountId)
                .then()
                .statusCode(200)
                .extract()
                .response();
        return new AccountSnapshot(
                UUID.fromString(res.jsonPath().getString("id")),
                res.jsonPath().getLong("balanceMinor"),
                res.jsonPath().getLong("holdMinor"),
                res.jsonPath().getLong("availableMinor"));
    }

    public void setFaultMode(String enseignantJwt, String faultType, boolean enabled, Integer delayMs) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("enabled", enabled);
        if (delayMs != null) {
            body.put("delayMs", delayMs);
        }
        authed(enseignantJwt)
                .body(body)
                .when()
                .put("/api/admin/fault-mode/{faultType}", faultType)
                .then()
                .statusCode(200);
    }

    public void resetFaultMode(String enseignantJwt) {
        authed(enseignantJwt)
                .when()
                .delete("/api/admin/fault-mode")
                .then()
                .statusCode(200);
    }

    public Response getSwitchJournal(String enseignantJwt, UUID transactionId) {
        return authed(enseignantJwt)
                .queryParam("transactionId", transactionId.toString())
                .when()
                .get("/api/admin/fault-mode/journal");
    }

    /** POST /api/acquirer/payments/{id}/capture: AUTORISEE -> CAPTUREE, the switch then puts it in the clearing file. */
    public Response capturePayment(String jwt, UUID transactionId) {
        return authed(jwt)
                .when()
                .post("/api/acquirer/payments/{transactionId}/capture", transactionId);
    }

    public Response cancelPayment(String jwt, UUID transactionId) {
        return authed(jwt)
                .when()
                .post("/api/acquirer/payments/{transactionId}/cancel", transactionId);
    }

    public Response refundPayment(
            String merchantJwt, UUID transactionId, UUID refundId, long amountMinor, String reason) {
        return authed(merchantJwt)
                .body(Map.of(
                        "refundId", refundId.toString(),
                        "transactionId", transactionId.toString(),
                        "amountMinor", amountMinor,
                        "currency", "MAD",
                        "reason", reason))
                .when()
                .post("/api/merchants/transactions/{transactionId}/refund", transactionId);
    }

    public Response getMerchantTransaction(String merchantJwt, UUID merchantId, UUID transactionId) {
        return authed(merchantJwt)
                .when()
                .get("/api/merchants/{merchantId}/transactions/{transactionId}", merchantId, transactionId);
    }

    public Response listMerchantTransactions(String merchantJwt, UUID merchantId) {
        return authed(merchantJwt)
                .when()
                .get("/api/merchants/{merchantId}/transactions", merchantId);
    }

    /** Temporary block: the issuer asks card-service live, so the next payment is refused at once. */
    public void blockCard(String porteurJwt, UUID cardId, String reason) {
        authed(porteurJwt)
                .body(reason == null ? Map.of() : Map.of("reason", reason))
                .when()
                .post("/api/cards/{cardId}/block", cardId)
                .then()
                .statusCode(200);
    }

    /** card-service publishes card.status.changed; wait for issuer-service to apply the new limits. */
    public void changeCardLimits(String porteurJwt, UUID cardId, long dailyLimitMinor, long monthlyLimitMinor) {
        authed(porteurJwt)
                .body(Map.of(
                        "dailyLimitMinor", dailyLimitMinor,
                        "monthlyLimitMinor", monthlyLimitMinor))
                .when()
                .put("/api/cards/{cardId}/limits", cardId)
                .then()
                .statusCode(200);
        sleepMillis(1500);
    }

    /** fraud-service is internal: the gateway deliberately does not route /api/fraud. */
    public FraudRule getFraudRule(String code) {
        Response res = fraudDirect()
                .when()
                .get("/api/fraud/rules")
                .then()
                .statusCode(200)
                .extract()
                .response();

        List<Map<String, Object>> rules = res.jsonPath().getList("$");
        return rules.stream()
                .filter(rule -> code.equals(rule.get("code")))
                .findFirst()
                .map(rule -> new FraudRule(
                        code,
                        String.valueOf(rule.get("ruleType")),
                        rule.get("params") instanceof Map<?, ?> params ? castParams(params) : Map.of(),
                        rule.get("action") == null ? null : String.valueOf(rule.get("action")),
                        Boolean.TRUE.equals(rule.get("enabled"))))
                .orElseThrow(() -> new IllegalStateException("Fraud rule " + code + " not found"));
    }

    public void updateFraudRule(FraudRule rule) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", rule.code());
        body.put("ruleType", rule.ruleType());
        body.put("params", rule.params());
        body.put("action", rule.action());
        body.put("enabled", rule.enabled());
        fraudDirect()
                .body(body)
                .when()
                .put("/api/fraud/rules")
                .then()
                .statusCode(200);
    }

    /** A valid Luhn PAN under our virtual-card BIN, never issued by card-service. */
    public static String unissuedPan() {
        StringBuilder digits = new StringBuilder("497012");
        for (int i = 0; i < 9; i++) {
            digits.append(ThreadLocalRandom.current().nextInt(10));
        }
        int sum = 0;
        boolean doubleDigit = true;
        for (int i = digits.length() - 1; i >= 0; i--) {
            int digit = digits.charAt(i) - '0';
            if (doubleDigit) {
                digit *= 2;
                if (digit > 9) {
                    digit -= 9;
                }
            }
            sum += digit;
            doubleDigit = !doubleDigit;
        }
        return digits.append((10 - sum % 10) % 10).toString();
    }

    /** Same masking as cartati-common PanMasking, for assertions that never expose a full PAN. */
    public static String maskedPan(String pan) {
        if (pan == null || pan.length() < 10) {
            return "";
        }
        return pan.substring(0, 6) + "*".repeat(pan.length() - 10) + pan.substring(pan.length() - 4);
    }

    private static Map<String, Object> castParams(Map<?, ?> params) {
        Map<String, Object> copy = new LinkedHashMap<>();
        params.forEach((key, value) -> copy.put(String.valueOf(key), value));
        return copy;
    }

    /** True if the clearing file of {@code day} was already generated: there is one file per day, never regenerated. */
    public boolean clearingFileExists(LocalDate day) {
        return switchDirect().when().get("/api/clearing/files/{date}", day.toString()).statusCode() == 200;
    }

    /**
     * End-of-day batch on demand (the switch also runs it at 00:05 UTC for the day before): generates the clearing
     * file of {@code day} and publishes clearing.file.ready; issuer-service then settles and reconciles by itself.
     * 201 created, 200 already generated (same file).
     */
    public Response generateClearingFile(LocalDate day) {
        return switchDirect().queryParam("date", day.toString()).when().post("/api/clearing/generate");
    }

    /** GET /api/reconciliation/reports/{date} (ADMIN): 404 until the batch of that day ran. */
    public Response getReconciliationReport(String adminJwt, LocalDate day) {
        return authed(adminJwt).when().get("/api/reconciliation/reports/{date}", day.toString());
    }

    /** Polls the report of {@code day} until it is COMPLETED or FAILED, at most {@code maxWait}. */
    public Response pollReconciliationReport(String adminJwt, LocalDate day, Duration maxWait) {
        Instant deadline = Instant.now().plus(maxWait);
        Response latest;
        do {
            latest = getReconciliationReport(adminJwt, day);
            if (latest.statusCode() == 200) {
                String status = latest.jsonPath().getString("status");
                if ("COMPLETED".equals(status) || "FAILED".equals(status)) {
                    return latest;
                }
            }
            sleepMillis(500);
        } while (Instant.now().isBefore(deadline));
        return latest;
    }

    private RequestSpecification fraudDirect() {
        return given()
                .baseUri(fraudUrl)
                .contentType(ContentType.JSON);
    }

    /** switch-service without the gateway, with the clearing token (never logged). */
    private RequestSpecification switchDirect() {
        if (clearingToken.isBlank()) {
            throw new IllegalStateException("CLEARING_ACCESS_TOKEN is missing: set it in deploy/.env");
        }
        return given()
                .baseUri(switchUrl)
                .header("Authorization", "Bearer " + clearingToken);
    }

    private RequestSpecification authed(String jwt) {
        return given()
                .contentType(ContentType.JSON)
                .header("Authorization", "Bearer " + jwt);
    }

    private static String randomMoroccanPhone() {
        int tail = ThreadLocalRandom.current().nextInt(10_000_000, 99_999_999);
        return "06" + tail;
    }

    private static void sleepMillis(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String resolve(String sysProp, String envVar, Map<String, String> dotEnv, String fallback) {
        String value = System.getProperty(sysProp);
        if (value != null && !value.isBlank()) {
            return value;
        }
        value = System.getenv(envVar);
        if (value != null && !value.isBlank()) {
            return value;
        }
        value = dotEnv.get(envVar);
        if (value != null && !value.isBlank()) {
            return value;
        }
        return fallback;
    }

    private static Map<String, String> loadDotEnv() {
        Map<String, String> map = new LinkedHashMap<>();
        for (Path candidate : new Path[] {Path.of("deploy/.env"), Path.of("../deploy/.env")}) {
            if (Files.isRegularFile(candidate)) {
                try {
                    for (String line : Files.readAllLines(candidate)) {
                        String trimmed = line.trim();
                        if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                            continue;
                        }
                        int eq = trimmed.indexOf('=');
                        if (eq > 0) {
                            String key = trimmed.substring(0, eq).trim();
                            String val = trimmed.substring(eq + 1).trim();
                            map.put(key, val);
                        }
                    }
                    break;
                } catch (IOException ignored) {
                    // Ignore unreadable .env and rely on system properties / env vars.
                }
            }
        }
        return map;
    }

    public record LoginResult(String accessToken, UUID userId, String role, boolean passwordChangeRequired) {
    }

    public record UserSession(UUID userId, String phoneNumber, String jwt) {
    }

    public record CardCredentials(UUID cardId, String pan, String expiry, String cvv) {
        public CardCredentials(String pan, String expiry, String cvv) {
            this(null, pan, expiry, cvv);
        }

        @Override
        public String toString() {
            return "CardCredentials[expiry=" + expiry + "]";
        }
    }

    public record FraudRule(
            String code, String ruleType, Map<String, Object> params, String action, boolean enabled) {
    }

    public record FundedCustomer(
            UserSession porteur, UUID holderId, UUID accountId, UUID parentCardId, CardCredentials card) {
    }

    public record MerchantTerminal(UUID merchantId, UUID terminalId) {
    }

    public record AccountSnapshot(UUID id, long balanceMinor, long holdMinor, long availableMinor) {
    }

    public record PaymentPayload(
            String idempotencyKey,
            UUID transactionId,
            UUID merchantId,
            UUID terminalId,
            long amountMinor,
            CardCredentials card,
            String otp) {

        public static PaymentPayload of(MerchantTerminal mt, CardCredentials card, long amountMinor) {
            UUID txId = UUID.randomUUID();
            return new PaymentPayload(
                    "idem-" + txId,
                    txId,
                    mt.merchantId(),
                    mt.terminalId(),
                    amountMinor,
                    card,
                    null);
        }

        public PaymentPayload withOtp(String newOtp) {
            return new PaymentPayload(idempotencyKey, transactionId, merchantId, terminalId, amountMinor, card, newOtp);
        }

        public PaymentPayload withAmount(long newAmountMinor) {
            return new PaymentPayload(idempotencyKey, transactionId, merchantId, terminalId, newAmountMinor, card, otp);
        }
    }
}
