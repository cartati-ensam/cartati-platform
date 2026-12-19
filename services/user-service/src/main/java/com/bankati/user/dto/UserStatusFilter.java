package com.bankati.user.dto;

/**
 * État d'un compte tel que l'administrateur le filtre (CFL-154). Chaque compte a un seul état.
 * Différent de UserStatus, où un compte verrouillé est simplement BLOCKED.
 */
public enum UserStatusFilter {
    ACTIVE,
    /** Bloqué à la main. */
    BLOCKED,
    /** Bloqué automatiquement après trop d'échecs de connexion (lockedAt renseigné). */
    LOCKED
}
