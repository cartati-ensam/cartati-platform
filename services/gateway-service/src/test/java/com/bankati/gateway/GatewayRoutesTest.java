package com.bankati.gateway;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import com.nimbusds.jose.jwk.source.ImmutableSecret;

import reactor.core.publisher.Mono;
import reactor.netty.DisposableServer;
import reactor.netty.http.server.HttpServer;

/**
 * Routes et CORS de la vraie Gateway (CFL-60), sans Docker ni Eureka.
 *
 * Chaque service est remplacé par un petit serveur HTTP qui répond son propre nom : le test voit donc
 * quel service a reçu la requête. La liste des services remplace celle d'Eureka.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "bankati.jwt.secret=" + GatewayRoutesTest.SECRET,
        "eureka.client.enabled=false",
        "management.tracing.enabled=false"
})
class GatewayRoutesTest {

    static final String SECRET = "cle-de-test-gateway-0123456789-0123456789-abcdef";
    private static final String USER_ID = "3f2b8c1e-7a4d-4e8b-9c2a-1d5e6f7a8b9c";
    private static final String FRONTEND = "http://localhost:4200";

    private static final Map<String, DisposableServer> SERVICES = new LinkedHashMap<>();

    static {
        for (String name : List.of("user-service", "acquirer-service", "switch-service",
                "fraud-service", "issuer-service", "card-service")) {
            SERVICES.put(name, HttpServer.create().host("localhost").port(0)
                    .handle((request, response) -> response
                            .header("Received-User-Id", String.valueOf(request.requestHeaders().get("X-User-Id")))
                            .header("Received-User-Roles",
                                    String.join("|", request.requestHeaders().getAll("X-User-Roles")))
                            .sendString(Mono.just(name)))
                    .bindNow());
        }
    }

    @DynamicPropertySource
    static void services(DynamicPropertyRegistry registry) {
        SERVICES.forEach((name, server) -> registry.add(
                "spring.cloud.discovery.client.simple.instances." + name + "[0].uri",
                () -> "http://localhost:" + server.port()));
    }

    @AfterAll
    static void stopServices() {
        SERVICES.values().forEach(DisposableServer::disposeNow);
    }

    @LocalServerPort
    private int port;

    @Autowired
    private WebTestClient client;

    // ---- Critère 1 : toutes les routes déclarées ----

    @ParameterizedTest
    @CsvSource({
            "CLIENT,     POST, /api/auth/change-password,                user-service",
            "CLIENT,     GET,  /api/users/me,                            user-service",
            "ADMIN,      GET,  /api/users,                               user-service",
            "CLIENT,     POST, /api/acquirer/payments,                   acquirer-service",
            "CLIENT,     GET,  /api/acquirer/payments/42,                acquirer-service",
            "MERCHANT,   POST, /api/terminal/payments,                   acquirer-service",
            "MERCHANT,   GET,  /api/merchants/42/transactions,           acquirer-service",
            "MERCHANT,   GET,  /api/terminals/7,                         acquirer-service",
            "ENSEIGNANT, POST, /api/admin/fault-mode,                    switch-service",
            "CLIENT,     GET,  /api/issuer/accounts?holderId=1,          issuer-service",
            "AGENT,      POST, /api/issuer/accounts/9/deposits,          issuer-service",
            "CLIENT,     POST, /api/issuer/prepaid/5/topup,              issuer-service",
            "CLIENT,     GET,  /api/issuer/otp/pending,                  issuer-service",
            "CLIENT,     GET,  /api/issuer/cards/5/usage,                issuer-service",
            "ADMIN,      GET,  /api/reconciliation/reports/2027-01-15,   issuer-service",
            "CLIENT,     GET,  /api/cardholders/me,                      card-service",
            "CLIENT,     PUT,  /api/cards/5/limits,                      card-service",
            "CLIENT,     GET,  /api/operations/8?type=AUTHORIZATION,     card-service"
    })
    void each_path_reaches_its_service(String role, String method, String path, String service) {
        call(method, path, role)
                .expectStatus().isOk()
                .expectHeader().valueEquals("Received-User-Id", USER_ID)
                .expectHeader().valueEquals("Received-User-Roles", role)
                .expectBody(String.class).isEqualTo(service);
    }

    /** CFL-155 : un client qui se déclare ADMIN arrive au service avec le rôle de son token. */
    @ParameterizedTest
    @CsvSource({
            "/api/cards/5,          card-service",
            "/api/issuer/accounts,  issuer-service"
    })
    void a_fake_role_never_reaches_the_service(String path, String service) {
        client.get().uri(path)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token("CLIENT"))
                .header("X-User-Roles", "ADMIN")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals("Received-User-Roles", "CLIENT")
                .expectBody(String.class).isEqualTo(service);
    }

    @Test
    void login_is_routed_without_a_token() {
        client.post().uri("/api/auth/login").exchange()
                .expectStatus().isOk()
                .expectBody(String.class).isEqualTo("user-service");
    }

    /** Appels entre services : même un ADMIN ne doit pas pouvoir les faire depuis l'extérieur. */
    @ParameterizedTest
    @CsvSource({
            "POST, /internal/v1/cards/verify",
            "POST, /api/switch/authorizations",
            "POST, /api/switch/authorizations/42/reversal",
            "POST, /api/switch/refunds",
            "POST, /api/issuer/authorizations",
            "GET,  /api/issuer/authorizations/42",
            "POST, /api/issuer/authorizations/42/reversal",
            "POST, /api/issuer/refunds",
            "POST, /api/fraud/evaluate",
            "PUT,  /api/fraud/rules",
            "POST, /api/tokens/detokenize",
            "POST, /api/tokens",                     // CFL-133: card number in clear, card-service only
            "POST, /api/tokens/resolve",
            "POST, /api/tokens/abc/revoke",
            "GET, /api/clearing/files/2027-01-15"
    })
    void internal_endpoints_are_not_exposed(String method, String path) {
        call(method, path, "ADMIN").expectStatus().isNotFound();
    }

    // ---- Critère 2 : CORS limité aux frontends du projet ----

    @ParameterizedTest
    @ValueSource(strings = {FRONTEND, "https://localhost", "capacitor://localhost", "http://localhost"})
    void preflight_of_a_project_frontend_is_accepted_without_token(String origin) {
        preflight(origin, "PUT", "authorization,content-type")
                .expectStatus().isOk()
                .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, origin)
                .expectHeader().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "https://evil.example",
            "http://localhost:4201",                    // autre port
            "http://localhost.evil.example:4200",       // commence comme une origine autorisée
            "null"                                      // page locale ou iframe isolée
    })
    void preflight_of_another_site_is_refused(String origin) {
        preflight(origin, "GET", "authorization")
                .expectStatus().isForbidden()
                .expectHeader().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN);
    }

    @Test
    void the_frontend_may_send_an_idempotency_key() {
        // Carte virtuelle, recharge, ouverture de compte, dépôt : POST avec Idempotency-Key (app porteur)
        preflight(FRONTEND, "POST", "authorization,content-type,idempotency-key")
                .expectStatus().isOk()
                .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, FRONTEND)
                .expectHeader().value(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS,
                        headers -> org.assertj.core.api.Assertions.assertThat(headers.toLowerCase()).contains("idempotency-key"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"x-user-id", "x-user-roles"})
    void the_client_cannot_ask_to_send_an_identity_header(String header) {
        preflight(FRONTEND, "GET", header).expectStatus().isForbidden();
    }

    @Test
    void a_401_is_readable_by_the_frontend() {
        // Sans en-tête CORS sur l'erreur, le navigateur cacherait le 401 et l'écran "session expirée" ne s'afficherait pas
        client.get().uri("/api/users/me").header(HttpHeaders.ORIGIN, FRONTEND).exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, FRONTEND);
    }

    @Test
    void a_request_from_another_site_never_reaches_a_service() {
        client.get().uri("/api/users/me")
                .header(HttpHeaders.ORIGIN, "https://evil.example")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token("CLIENT"))
                .exchange()
                .expectStatus().isForbidden()
                .expectHeader().doesNotExist("Received-User-Id");
    }

    // ---- Outils ----

    private WebTestClient.ResponseSpec call(String method, String path, String role) {
        return client.method(HttpMethod.valueOf(method))
                .uri(URI.create("http://localhost:" + port + path))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token(role))
                .exchange();
    }

    private WebTestClient.ResponseSpec preflight(String origin, String method, String headers) {
        return client.options().uri("/api/cards/5/limits")
                .header(HttpHeaders.ORIGIN, origin)
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, method)
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, headers)
                .exchange();
    }

    private static String token(String role) {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer("user-service").subject(USER_ID)
                .issuedAt(now).expiresAt(now.plusSeconds(600))
                .claim("roles", List.of(role))
                .build();
        return new NimbusJwtEncoder(new ImmutableSecret<>(
                new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256")))
                .encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
    }
}
