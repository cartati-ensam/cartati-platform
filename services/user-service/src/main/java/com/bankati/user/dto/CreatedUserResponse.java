package com.bankati.user.dto;

/**
 * Réponse à une création d'utilisateur ou à une réinitialisation de mot de passe.
 *
 * Dans un vrai système, le mot de passe provisoire serait envoyé par SMS
 * et jamais renvoyé par l'API. Ici il est renvoyé une seule fois pour
 * simuler cet envoi pendant les tests.
 */
public record CreatedUserResponse(
        UserResponse user,
        String temporaryPassword
) {

    /** Le toString généré d'un record afficherait le mot de passe dans un log. */
    @Override
    public String toString() {
        return "CreatedUserResponse[user=" + user.id() + ", temporaryPassword=***]";
    }
}
