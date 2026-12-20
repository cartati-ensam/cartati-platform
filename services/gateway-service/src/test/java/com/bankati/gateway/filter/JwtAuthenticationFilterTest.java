package com.bankati.gateway.filter;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.http.server.reactive.MockServerHttpResponse;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.web.server.ServerWebExchange;

import com.bankati.gateway.security.JwtConfig;
import com.bankati.gateway.security.JwtProperties;
import com.bankati.gateway.security.RoleAccessRules;
import com.nimbusds.jose.jwk.source.ImmutableSecret;

import reactor.core.publisher.Mono;

/**
 * Tests de sécurité de la Gateway : le filtre est essayé sans Docker ni Eureka,
 * avec de vrais tokens signés comme le fait user-service.
 */
class JwtAuthenticationFilterTest {

    private static final String SECRET = "cle-de-test-gateway-0123456789-0123456789-0123456789-0123456789-abcdef";
    private static final String OTHER_SECRET = "une-autre-cle-de-test-0123456789-0123456789-0123456789-ab";
    private static final String ISSUER = "user-service";
    private static final String USER_ID = "3f2b8c1e-7a4d-4e8b-9c2a-1d5e6f7a8b9c";
    private static final String FAKE_ADMIN_ID = "00000000-0000-0000-0000-00000000ad01";

    private final JwtAuthenticationFilter filter = new JwtAuthenticationFilter(
            new JwtConfig().jwtDecoder(new JwtProperties(SECRET, ISSUER)), new RoleAccessRules());

    /** Mémorise la requête que la Gateway transmettrait au service : vide si elle l'a bloquée. */
    private final AtomicReference<ServerWebExchange> forwarded = new AtomicReference<>();
    private final GatewayFilterChain chain = exchange -> {
        forwarded.set(exchange);
        return Mono.empty();
    };

    // ---- Critère 1 : une requête sans JWT valide est refusée (401) ----

    @Test
    void request_without_token_is_refused() {
        ServerWebExchange exchange = exchange(HttpMethod.GET, "/api/users/me", null, null);

        filter.filter(exchange, chain).block();

        assertRefused(exchange);
    }

    @Test
    void request_with_garbage_token_is_refused() {
        assertRefused(run("Bearer pas-un-jwt", null));
    }

    @Test
    void request_with_token_signed_by_someone_else_is_refused() {
        assertRefused(run("Bearer " + token(OTHER_SECRET, ISSUER, Duration.ofMinutes(30)), null));
    }

    @Test
    void request_with_expired_token_is_refused() {
        assertRefused(run("Bearer " + token(SECRET, ISSUER, Duration.ofHours(-1)), null));
    }

    @Test
    void request_with_token_from_another_issuer_is_refused() {
        assertRefused(run("Bearer " + token(SECRET, "autre-service", Duration.ofMinutes(30)), null));
    }

    @Test
    void request_with_another_authentication_scheme_is_refused() {
        assertRefused(run("Basic dXNlcjpwYXNz", null));
    }

    @Test
    void refusal_is_a_401_with_a_stable_error_code() {
        ServerWebExchange exchange = run(null, null);

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(exchange.getResponse().getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE)).isEqualTo("Bearer");
        assertThat(((MockServerHttpResponse) exchange.getResponse())
                .getBodyAsString().block()).contains("\"code\":\"UNAUTHENTICATED\"");
    }

    // ---- Critère 2 : un X-User-Id envoyé par le client est ignoré ----

    @Test
    void valid_token_goes_through_with_the_user_id_of_the_token() {
        run("Bearer " + token(SECRET, ISSUER, Duration.ofMinutes(30)), null);

        assertThat(forwarded.get()).isNotNull();
        assertThat(forwarded.get().getRequest().getHeaders().getFirst("X-User-Id")).isEqualTo(USER_ID);
    }

    @Test
    void fake_user_id_sent_with_a_valid_token_is_overwritten() {
        run("Bearer " + token(SECRET, ISSUER, Duration.ofMinutes(30)), FAKE_ADMIN_ID);

        List<String> values = forwarded.get().getRequest().getHeaders().get("X-User-Id");
        assertThat(values).containsExactly(USER_ID);       // une seule valeur : celle du token
    }

    @Test
    void fake_user_id_alone_is_not_enough() {
        assertRefused(run(null, FAKE_ADMIN_ID));
    }

    // ---- La connexion est le seul chemin public ----

    @Test
    void login_goes_through_without_token_and_without_the_fake_user_id() {
        ServerWebExchange exchange = exchange(HttpMethod.POST, "/api/auth/login", null, FAKE_ADMIN_ID);

        filter.filter(exchange, chain).block();

        assertThat(forwarded.get()).isNotNull();
        assertThat(forwarded.get().getRequest().getHeaders().containsKey("X-User-Id")).isFalse();
    }

    @ParameterizedTest
    @CsvSource({
            "GET,  /api/auth/login",            // mauvaise méthode
            "POST, /api/auth/login/",           // barre finale
            "POST, /api/auth/change-password",  // exige un token
            "POST, /api/users",
            "GET,  /api/auth/loginx"
    })
    void every_other_path_requires_a_token(String method, String path) {
        ServerWebExchange exchange = exchange(HttpMethod.valueOf(method), path, null, null);

        filter.filter(exchange, chain).block();

        assertRefused(exchange);
    }

    // ---- CFL-61 : chemins réservés à un rôle ----

    @ParameterizedTest
    @CsvSource({
            "ENSEIGNANT, POST, /api/admin/fault-mode",
            "MERCHANT,   GET,  /api/merchants/42/transactions",
            "ADMIN,      POST, /api/merchants",
            "MERCHANT,   GET,  /api/terminals/7",
            "AGENT,      POST, /api/cardholders",
            "AGENT,      POST, /api/cards",
            "ADMIN,      POST, /api/issuer/accounts/9/deposits",
            "ADMIN,      GET,  /api/reconciliation/reports/2027-01-15",
            "CLIENT,     POST, /api/cards/5/block",         // la règle vise la création, pas le blocage
            "CLIENT,     GET,  /api/issuer/accounts",
            "CLIENT,     GET,  /api/users/me",              // chemin non réservé
            "ENSEIGNANT, GET,  /api/users/me"
    })
    void the_right_role_goes_through(String role, String method, String path) {
        runAs(List.of(role), method, path);

        assertThat(forwarded.get()).isNotNull();
        assertThat(forwarded.get().getRequest().getHeaders().getFirst("X-User-Id")).isEqualTo(USER_ID);
    }

    @ParameterizedTest
    @CsvSource({
            // Mode panne : l'enseignant et personne d'autre
            "ADMIN,      POST, /api/admin/fault-mode",
            "AGENT,      POST, /api/admin/fault-mode",
            "CLIENT,     POST, /api/admin/fault-mode",
            "MERCHANT,   POST, /api/admin/fault-mode",
            "CLIENT,     GET,  /api/admin/fault-mode/rules",
            "CLIENT,     POST, /api/admin/%66ault-mode",    // %66 = f : l'encodage ne contourne pas la règle
            // Espace commerçant
            "CLIENT,     GET,  /api/merchants/42/transactions",
            "AGENT,      GET,  /api/merchants",
            "ENSEIGNANT, GET,  /api/merchants/42",
            "CLIENT,     GET,  /api/terminals/7",
            // Agence
            "CLIENT,     POST, /api/cardholders",
            "CLIENT,     POST, /api/cards",
            "MERCHANT,   POST, /api/cards",
            "CLIENT,     POST, /api/issuer/accounts",
            "CLIENT,     POST, /api/issuer/accounts/9/deposits",
            // Rapport de réconciliation : le back-office et personne d'autre
            "CLIENT,     GET,  /api/reconciliation/reports/2027-01-15",
            "AGENT,      GET,  /api/reconciliation/reports/2027-01-15",
            "MERCHANT,   GET,  /api/reconciliation/reports/2027-01-15",
            "ENSEIGNANT, GET,  /api/reconciliation/reports/2027-01-15",
            // Les rôles sont comparés à l'identique
            "merchant,   GET,  /api/merchants/42"
    })
    void the_wrong_role_is_refused_with_403(String role, String method, String path) {
        assertForbidden(runAs(List.of(role), method, path));
    }

    @Test
    void a_token_without_any_role_is_refused_on_a_reserved_path() {
        assertForbidden(runAs(null, "GET", "/api/merchants/42"));
        assertForbidden(runAs(List.of(), "GET", "/api/merchants/42"));
    }

    @Test
    void a_reserved_path_without_token_is_a_401_not_a_403() {
        ServerWebExchange exchange = exchange(HttpMethod.POST, "/api/admin/fault-mode", null, null);

        filter.filter(exchange, chain).block();

        assertRefused(exchange);
    }

    // ---- CFL-155 : X-User-Roles vient du token, jamais du client ----

    @Test
    void the_roles_of_the_token_are_sent_to_the_service() {
        assertThat(forwardedRoles(List.of("CLIENT"))).containsExactly("CLIENT");
        assertThat(forwardedRoles(List.of("AGENT", "ADMIN"))).containsExactly("AGENT,ADMIN");
    }

    @Test
    void fake_roles_sent_with_a_valid_token_are_overwritten() {
        // Une seule valeur, celle du token, même si le client répète le header ou change sa casse
        assertThat(forwardedRoles(List.of("CLIENT"), "ADMIN")).containsExactly("CLIENT");
        assertThat(forwardedRoles(List.of("CLIENT"), "AGENT", "ADMIN")).containsExactly("CLIENT");
    }

    @Test
    void fake_roles_are_removed_when_the_token_has_no_role() {
        assertThat(forwardedRoles(null, "ADMIN")).isNull();
        assertThat(forwardedRoles(List.of(), "ADMIN")).isNull();
    }

    @Test
    void login_goes_through_without_the_fake_roles() {
        filter.filter(withFakeRoles(HttpMethod.POST, "/api/auth/login", null, "ADMIN"), chain).block();

        assertThat(forwarded.get()).isNotNull();
        assertThat(forwarded.get().getRequest().getHeaders().containsKey("X-User-Roles")).isFalse();
    }

    @Test
    void fake_roles_do_not_open_a_reserved_path() {
        ServerWebExchange exchange = withFakeRoles(HttpMethod.POST, "/api/cards", List.of("CLIENT"), "ADMIN");

        filter.filter(exchange, chain).block();

        assertForbidden(exchange);
    }

    // ---- Outils ----

    /** Valeurs de X-User-Roles reçues par le service, ou null si le header est absent. */
    private List<String> forwardedRoles(List<String> tokenRoles, String... fakeRoles) {
        forwarded.set(null);
        filter.filter(withFakeRoles(HttpMethod.GET, "/api/cards/5", tokenRoles, fakeRoles), chain).block();
        assertThat(forwarded.get()).isNotNull();
        return forwarded.get().getRequest().getHeaders().get("X-User-Roles");
    }

    /** Requête d'un client qui ajoute lui-même le header, en minuscules comme le fait HTTP/2. */
    private static ServerWebExchange withFakeRoles(HttpMethod method, String path, List<String> tokenRoles,
            String... fakeRoles) {
        return MockServerWebExchange.from(MockServerHttpRequest.method(method, URI.create(path))
                .header(HttpHeaders.AUTHORIZATION,
                        "Bearer " + token(SECRET, ISSUER, Duration.ofMinutes(30), tokenRoles))
                .header("x-user-roles", fakeRoles)
                .build());
    }

    private ServerWebExchange runAs(List<String> roles, String method, String path) {
        ServerWebExchange exchange = exchange(HttpMethod.valueOf(method), path,
                "Bearer " + token(SECRET, ISSUER, Duration.ofMinutes(30), roles), null);
        filter.filter(exchange, chain).block();
        return exchange;
    }

    private void assertForbidden(ServerWebExchange exchange) {
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(((MockServerHttpResponse) exchange.getResponse()).getBodyAsString().block())
                .contains("\"code\":\"FORBIDDEN\"");
        assertThat(forwarded.get()).as("la requête ne doit jamais atteindre le service").isNull();
    }

    private ServerWebExchange run(String authorization, String userIdHeader) {
        ServerWebExchange exchange = exchange(HttpMethod.GET, "/api/users/me", authorization, userIdHeader);
        filter.filter(exchange, chain).block();
        return exchange;
    }

    private void assertRefused(ServerWebExchange exchange) {
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(forwarded.get()).as("la requête ne doit jamais atteindre le service").isNull();
    }

    private static ServerWebExchange exchange(HttpMethod method, String path, String authorization, String userId) {
        // URI.create garde le chemin tel quel : une chaîne serait réencodée (%66 -> %2566)
        MockServerHttpRequest.BaseBuilder<?> request = MockServerHttpRequest.method(method, URI.create(path));
        if (authorization != null) {
            request.header(HttpHeaders.AUTHORIZATION, authorization);
        }
        if (userId != null) {
            request.header("X-User-Id", userId);
        }
        return MockServerWebExchange.from(request.build());
    }

    private static String token(String secret, String issuer, Duration validity) {
        return token(secret, issuer, validity, List.of("CLIENT"));
    }

    /** @param roles contenu du claim "roles", ou null pour un token sans ce claim */
    private static String token(String secret, String issuer, Duration validity, List<String> roles) {
        Instant exp = Instant.now().plus(validity);
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .issuer(issuer)
                .subject(USER_ID)
                .issuedAt(exp.minus(Duration.ofMinutes(30)))
                .expiresAt(exp);
        if (roles != null) {
            claims.claim("roles", roles);
        }
        NimbusJwtEncoder encoder = new NimbusJwtEncoder(new ImmutableSecret<>(
                new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256")));
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims.build()))
                .getTokenValue();
    }
}
