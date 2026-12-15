package com.bankati.gateway.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;

import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;

import com.nimbusds.jose.jwk.source.ImmutableSecret;

/** Les tokens sont fabriqués comme le fait user-service, puis relus par le décodeur de la Gateway. */
class JwtDecoderTest {

    private static final String SECRET = "cle-de-test-gateway-0123456789-0123456789-0123456789-0123456789-abcdef";   // 70 octets : HS512 exige 64 minimum
    private static final String OTHER_SECRET = "une-autre-cle-de-test-0123456789-0123456789-0123456789-ab";
    private static final String ISSUER = "user-service";

    private final ReactiveJwtDecoder decoder =
            new JwtConfig().jwtDecoder(new JwtProperties(SECRET, ISSUER));

    @Test
    void valid_token_is_accepted() {
        Jwt jwt = decode(token(SECRET, MacAlgorithm.HS256, ISSUER, Duration.ofMinutes(30)));

        assertThat(jwt.getSubject()).isEqualTo("3f2b8c1e-7a4d-4e8b-9c2a-1d5e6f7a8b9c");
        assertThat(jwt.getClaimAsStringList("roles")).containsExactly("AGENT");
    }

    @Test
    void token_signed_with_another_key_is_refused() {
        assertRefused(token(OTHER_SECRET, MacAlgorithm.HS256, ISSUER, Duration.ofMinutes(30)));
    }

    @Test
    void expired_token_is_refused() {
        assertRefused(token(SECRET, MacAlgorithm.HS256, ISSUER, Duration.ofHours(-1)));
    }

    @Test
    void token_from_another_issuer_is_refused() {
        assertRefused(token(SECRET, MacAlgorithm.HS256, "autre-service", Duration.ofMinutes(30)));
    }

    @Test
    void token_signed_with_another_algorithm_is_refused() {
        // Même clé, mais HS512 : l'algorithme est imposé par la Gateway, pas lu dans le token
        assertRefused(token(SECRET, MacAlgorithm.HS512, ISSUER, Duration.ofMinutes(30)));
    }

    @Test
    void unsigned_token_is_refused() {
        // Attaque classique : "alg": "none" et aucune signature
        String header = base64("{\"alg\":\"none\",\"typ\":\"JWT\"}");
        String payload = base64("{\"sub\":\"3f2b8c1e-7a4d-4e8b-9c2a-1d5e6f7a8b9c\",\"roles\":[\"ADMIN\"],"
                + "\"iss\":\"" + ISSUER + "\",\"exp\":" + Instant.now().plusSeconds(1800).getEpochSecond() + "}");

        assertRefused(header + "." + payload + ".");
    }

    @Test
    void garbage_is_refused() {
        assertRefused("pas-un-jwt");
    }

    private Jwt decode(String token) {
        return decoder.decode(token).block();
    }

    private void assertRefused(String token) {
        assertThatThrownBy(() -> decode(token)).isInstanceOf(JwtException.class);
    }

    private static String token(String secret, MacAlgorithm algorithm, String issuer, Duration validity) {
        Instant exp = Instant.now().plus(validity);
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(issuer)
                .subject("3f2b8c1e-7a4d-4e8b-9c2a-1d5e6f7a8b9c")
                .issuedAt(exp.minus(Duration.ofMinutes(30)))
                .expiresAt(exp)
                .claim("roles", List.of("AGENT"))
                .build();
        NimbusJwtEncoder encoder = new NimbusJwtEncoder(new ImmutableSecret<>(
                new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), algorithm.getName())));
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(algorithm).build(), claims)).getTokenValue();
    }

    private static String base64(String json) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }
}
