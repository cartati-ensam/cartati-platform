package com.bankati.user.domain;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/**
 * Utilisateur de la banque.
 *
 * Règles portées par l'entité elle-même (et non par le service) :
 * un utilisateur est toujours créé ACTIF avec un mot de passe provisoire
 * qu'il devra changer à sa première connexion.
 */
@Entity
@Table(name = "users")
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    /** Le login est le numéro de téléphone. */
    @Column(name = "phone_number", nullable = false, unique = true, length = 10)
    private String phoneNumber;

    @Column(name = "first_name", nullable = false, length = 100)
    private String firstName;

    @Column(name = "last_name", nullable = false, length = 100)
    private String lastName;

    /** Facultatif. */
    @Column(length = 150)
    private String email;

    /** Numéro de CIN. */
    @Column(name = "national_id", nullable = false, unique = true, length = 20)
    private String nationalId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Role role;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private UserStatus status;

    @Column(name = "password_hash", nullable = false, length = 100)
    private String passwordHash;

    @Column(name = "must_change_password", nullable = false)
    private boolean mustChangePassword;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Identifiant de l'utilisateur qui a fait la création (null pour l'administrateur initial). */
    @Column(name = "created_by", updatable = false)
    private UUID createdBy;

    /** Échecs de connexion consécutifs, remis à zéro après une connexion réussie. */
    @Column(name = "failed_attempts", nullable = false, columnDefinition = "integer not null default 0")
    private int failedAttempts;
    /** Date du blocage automatique après trop d'échecs (null sinon). */
    @Column(name = "locked_at")
    private Instant lockedAt;

    /**
     * Dernière connexion réussie (null si jamais connecté). Lecture seule ici : écrite par
     * UserRepository.recordLogin, pour que deux connexions simultanées ne se heurtent pas au champ version.
     */
    @Column(name = "last_login_at", insertable = false, updatable = false)
    private Instant lastLoginAt;

    /** Verrouillage optimiste : empêche deux modifications simultanées de s'écraser. */
    @Version
    private Long version;

    protected User() {
        // requis par JPA
    }

    public static User create(String phoneNumber, String firstName, String lastName, String email,
                              String nationalId, Role role, String passwordHash, UUID createdBy) {
        User user = new User();
        user.phoneNumber = phoneNumber;
        user.firstName = firstName;
        user.lastName = lastName;
        // Facultatif : une chaîne vide devient NULL (l'email est UNIQUE en base quand il est présent)
        user.email = (email == null || email.isBlank()) ? null : email.trim();
        user.nationalId = nationalId;
        user.role = role;
        user.passwordHash = passwordHash;
        user.createdBy = createdBy;
        user.status = UserStatus.ACTIVE;
        user.mustChangePassword = true;
        user.createdAt = Instant.now();
        return user;
    }

    /** Compte un mauvais mot de passe ; bloque le compte quand le maximum est atteint. */
    public void registerFailedLogin(int maxAttempts) {
        this.failedAttempts++;
        if (this.failedAttempts >= maxAttempts) {
            this.status = UserStatus.BLOCKED;
            this.lockedAt = Instant.now();
        }
    }

    public void registerSuccessfulLogin() {
        this.failedAttempts = 0;
    }
    public int getFailedAttempts() {
        return failedAttempts;
    }

    public Instant getLockedAt() {
        return lockedAt;
    }

    public Instant getLastLoginAt() {
        return lastLoginAt;
    }

    public void changePassword(String newPasswordHash) {
        this.passwordHash = newPasswordHash;
        this.mustChangePassword = false;
    }

    /** Remplace le mot de passe par un provisoire, à changer à la prochaine connexion. Ne débloque pas le compte. */
    public void resetPassword(String temporaryPasswordHash) {
        this.passwordHash = temporaryPasswordHash;
        this.mustChangePassword = true;
    }

    /** Blocage manuel : remplace un éventuel verrouillage automatique (lockedAt). */
    public void block() {
        this.status = UserStatus.BLOCKED;
        this.lockedAt = null;
    }

    /** Annule un blocage manuel ou un verrouillage après trop d'échecs ; le compteur repart à zéro. */
    public void unblock() {
        this.status = UserStatus.ACTIVE;
        this.failedAttempts = 0;
        this.lockedAt = null;
    }

    public boolean isBlocked() {
        return status == UserStatus.BLOCKED;
    }

    public UUID getId() {
        return id;
    }

    public String getPhoneNumber() {
        return phoneNumber;
    }

    public String getFirstName() {
        return firstName;
    }

    public String getLastName() {
        return lastName;
    }

    public String getEmail() {
        return email;
    }

    public String getNationalId() {
        return nationalId;
    }

    public Role getRole() {
        return role;
    }

    public UserStatus getStatus() {
        return status;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public boolean isMustChangePassword() {
        return mustChangePassword;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public UUID getCreatedBy() {
        return createdBy;
    }
}
