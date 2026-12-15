package com.bankati.user.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class JwtPropertiesTest {

    private static final Duration TTL = Duration.ofMinutes(30);
    private static final String GOOD_SECRET = "12345678901234567890123456789012";   // 32 octets

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {
        "",
        "   ",
        "1234567890123456789012345678901",        // 31 octets
        "change-me-with-a-long-random-value"      // valeur publique du dépôt
    })
    void bad_secret_is_refused(String secret) {
        assertThatThrownBy(() -> new JwtProperties(secret, "user-service", TTL))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("JWT_SECRET");
    }

    @Test
    void secret_of_32_bytes_is_accepted() {
        assertThatCode(() -> new JwtProperties(GOOD_SECRET, "user-service", TTL))
            .doesNotThrowAnyException();
    }

    @Test
    void secret_is_never_printed() {
        assertThat(new JwtProperties(GOOD_SECRET, "user-service", TTL).toString())
            .doesNotContain(GOOD_SECRET);
    }
}
