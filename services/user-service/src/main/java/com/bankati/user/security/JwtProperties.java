package com.bankati.user.security;

import java.nio.charset.StandardCharsets;
import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Réglages du JWT (bankati.jwt dans application.yml). */
@ConfigurationProperties("bankati.jwt")
public record JwtProperties(String secret, String issuer, Duration ttl) {

    static final int MIN_SECRET_BYTES = 32;   // HS256 : 256 bits minimum

    public JwtProperties {
        if (secret == null || secret.isBlank()) {
            throw new IllegalArgumentException("JWT_SECRET n'est pas défini");
        }
        if (secret.startsWith("change-me")) {
            throw new IllegalArgumentException("JWT_SECRET a encore sa valeur d'exemple");
        }
        if (secret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalArgumentException("JWT_SECRET est trop court : 32 octets minimum");
        }
        if (issuer == null || issuer.isBlank()) {
            throw new IllegalArgumentException("bankati.jwt.issuer est obligatoire");
        }
        if (ttl == null || ttl.compareTo(Duration.ofSeconds(1)) < 0) {
            throw new IllegalArgumentException("bankati.jwt.ttl doit être d'au moins une seconde");
        }
    }

    /** Le toString automatique d'un record afficherait la clé dans les logs. */
    @Override
    public String toString() {
        return "JwtProperties[secret=***, issuer=" + issuer + ", ttl=" + ttl + "]";
    }
}
