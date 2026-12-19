package com.bankati.user.dto;

import java.time.Instant;
import java.util.UUID;

import com.bankati.user.domain.Role;
import com.bankati.user.domain.UserStatus;

/**
 * Vue publique d'un utilisateur. Ne contient jamais le mot de passe ni son hash,
 * ni le numéro de CIN.
 *
 * @param lockedAt  date du verrouillage après trop d'échecs ; null pour un blocage manuel
 * @param createdBy prénom et nom du créateur (affichés tels quels) ; null pour l'administrateur initial
 */
public record UserResponse(
        UUID id,
        String phoneNumber,
        String firstName,
        String lastName,
        String email,
        Role role,
        UserStatus status,
        boolean mustChangePassword,
        Instant createdAt,
        Instant lastLoginAt,
        int failedAttempts,
        Instant lockedAt,
        String createdBy
) {
}
