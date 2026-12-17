package com.bankati.user.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.util.ReflectionTestUtils;

import com.bankati.user.domain.Role;
import com.bankati.user.domain.User;

/** Le token est relu avec un décodeur indépendant, comme le fera la Gateway. */
class AccessTokenIssuerTest {

    private static final String SECRET = "cle-de-test-uniquement-0123456789-abcdef";
    private static final Duration TTL = Duration.ofMinutes(30);
    private static final UUID USER_ID = UUID.fromString("3f2b8c1e-7a4d-4e8b-9c2a-1d5e6f7a8b9c");

    private final Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);

    @Test
    void token_carries_user_id_role_and_validity() {
        Jwt jwt = decoder(SECRET).decode(issueAt(now, user(Role.AGENT)));

        assertThat(jwt.getSubject()).isEqualTo(USER_ID.toString());
        assertThat(jwt.getClaimAsStringList("roles")).containsExactly("AGENT");
        assertThat(jwt.getIssuedAt()).isEqualTo(now);
        assertThat(jwt.getExpiresAt()).isEqualTo(now.plus(TTL));
    }

    @ParameterizedTest
    @EnumSource(Role.class)
    void every_role_is_carried_by_the_token(Role role) {
        Jwt jwt = decoder(SECRET).decode(issueAt(now, user(role)));

        assertThat(jwt.getClaimAsStringList("roles")).containsExactly(role.name());
    }

    @Test
    void token_says_whether_the_password_is_still_temporary() {
        User user = user(Role.CLIENT);
        assertThat(decoder(SECRET).decode(issueAt(now, user))
            .getClaimAsBoolean("password_change_required")).isTrue();

        user.changePassword("nouveau-hash");
        assertThat(decoder(SECRET).decode(issueAt(now, user))
            .getClaimAsBoolean("password_change_required")).isFalse();
    }

    @Test
    void token_contains_no_personal_data() {
        Jwt jwt = decoder(SECRET).decode(issueAt(now, user(Role.CLIENT)));

        assertThat(jwt.getClaims()).containsOnlyKeys(
            "jti", "iss", "sub", "iat", "exp", "roles", "password_change_required");
    }

    @Test
    void token_signed_with_another_key_is_rejected() {
        String token = issueAt(now, user(Role.ADMIN));

        assertThatThrownBy(() -> decoder("une-autre-cle-de-test-0123456789-abcdef").decode(token))
            .isInstanceOf(BadJwtException.class);
    }

    @Test
    void expired_token_is_rejected() {
        String token = issueAt(now.minus(Duration.ofHours(1)), user(Role.CLIENT));

        assertThatThrownBy(() -> decoder(SECRET).decode(token))
            .isInstanceOf(JwtValidationException.class)
            .hasMessageContaining("expired");
    }

    private static String issueAt(Instant instant, User user) {
        JwtProperties properties = new JwtProperties(SECRET, "user-service", TTL);
        return new AccessTokenIssuer(new JwtConfig().jwtEncoder(properties), properties,
            Clock.fixed(instant, ZoneOffset.UTC)).issueFor(user).value();
    }

    private static NimbusJwtDecoder decoder(String secret) {
        return NimbusJwtDecoder.withSecretKey(
            new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256")).build();
    }

    private static User user(Role role) {
        User user = User.create("0611111111", "Test", "User", null, "AA000001", role, "hash", null);
        ReflectionTestUtils.setField(user, "id", USER_ID);   // normalement généré par JPA
        return user;
    }
}
