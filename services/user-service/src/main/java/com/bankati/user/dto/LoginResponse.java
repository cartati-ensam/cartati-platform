package com.bankati.user.dto;

import java.util.UUID;

import com.bankati.user.domain.Role;

/**
 * Réponse à une connexion réussie. Le client renvoie ensuite le token dans
 * l'en-tête "Authorization : Bearer &lt;accessToken&gt;".
 *
 * @param expiresIn              durée de validité du token, en secondes
 * @param passwordChangeRequired si vrai, seul le changement de mot de passe est autorisé
 */
public record LoginResponse(
    String accessToken,
    String tokenType,
    long expiresIn,
    UUID userId,
    Role role,
    boolean passwordChangeRequired
) {
}

