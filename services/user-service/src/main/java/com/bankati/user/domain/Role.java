package com.bankati.user.domain;

/**
 * Profils de la plateforme.
 * <ul>
 *   <li>ADMIN : administre la plateforme, crée tous les autres profils.</li>
 *   <li>AGENT : travaille en agence, crée les clients.</li>
 *   <li>CLIENT : porteur de carte, accède à son espace.</li>
 *   <li>MERCHANT : commerçant, accède à l'espace commerçant (merchant-web).</li>
 *   <li>ENSEIGNANT : seul profil autorisé à déclencher le mode panne.</li>
 * </ul>
 * Mêmes valeurs que la contrainte CHECK de users.role (V2__init_users_schema.sql).
 */
public enum Role {
    ADMIN,
    AGENT,
    CLIENT,
    MERCHANT,
    ENSEIGNANT
}
