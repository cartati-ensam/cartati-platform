package com.bankati.user.dto;

/**
 * Compteurs de l'écran d'administration.
 *
 * @param locked comptes verrouillés après trop d'échecs de connexion, tous rôles confondus
 */
public record UserStatsResponse(
        long clients,
        long agents,
        long admins,
        long locked
) {
}
