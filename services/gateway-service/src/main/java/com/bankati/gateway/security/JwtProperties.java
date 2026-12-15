package com.bankati.gateway.security;

import java.nio.charset.StandardCharsets;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Réglages de vérification du JWT (bankati.jwt dans application.yml).
 *
 * La clé est la même que celle de user-service, qui signe les tokens. Si elle est absente,
 * trop courte ou restée à la valeur d'exemple, la Gateway refuse de démarrer.
 *
 * @param secret clé HMAC partagée (octets UTF-8 de la chaîne, 32 minimum)
 * @param issuer valeur attendue du claim "iss"
 */
@ConfigurationProperties("bankati.jwt")
public record JwtProperties(String secret, String issuer) {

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
    }

    /** Le toString automatique d'un record afficherait la clé dans les logs. */
    @Override
    public String toString() {
        return "JwtProperties[secret=***, issuer=" + issuer + "]";
    }
}
