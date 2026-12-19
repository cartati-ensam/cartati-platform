package com.bankati.user.repository;

import java.util.Locale;

import org.springframework.data.jpa.domain.Specification;

import com.bankati.user.domain.Role;
import com.bankati.user.domain.User;
import com.bankati.user.domain.UserStatus;
import com.bankati.user.dto.UserStatusFilter;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;

/**
 * Filtres de la liste des utilisateurs (CFL-154). Un filtre absent (null ou vide) ne restreint rien.
 */
public final class UserSpecifications {

    private static final char ESCAPE = '\\';

    private UserSpecifications() {
    }

    public static Specification<User> matching(String text, Role role, UserStatusFilter status) {
        return Specification.where(hasText(text)).and(hasRole(role)).and(hasStatus(status));
    }

    /** Partie du nom (« prénom nom » ou « nom prénom ») ou du numéro de téléphone, même écrit « 06 12 34 ». */
    private static Specification<User> hasText(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String name = text.trim().toLowerCase(Locale.ROOT);
        String phone = name.replaceAll("[\\s.-]", "");
        return (user, query, cb) -> {
            Predicate byName = cb.or(
                    contains(cb, fullName(cb, user, "firstName", "lastName"), name),
                    contains(cb, fullName(cb, user, "lastName", "firstName"), name));
            return phone.matches("[0-9]+") ? cb.or(byName, contains(cb, user.get("phoneNumber"), phone)) : byName;
        };
    }

    private static Specification<User> hasRole(Role role) {
        return role == null ? null : (user, query, cb) -> cb.equal(user.get("role"), role);
    }

    private static Specification<User> hasStatus(UserStatusFilter status) {
        if (status == null) {
            return null;
        }
        return (user, query, cb) -> switch (status) {
            case ACTIVE -> cb.equal(user.get("status"), UserStatus.ACTIVE);
            case BLOCKED -> cb.and(cb.equal(user.get("status"), UserStatus.BLOCKED), cb.isNull(user.get("lockedAt")));
            case LOCKED -> cb.and(cb.equal(user.get("status"), UserStatus.BLOCKED), cb.isNotNull(user.get("lockedAt")));
        };
    }

    private static Expression<String> fullName(CriteriaBuilder cb, Root<User> user, String first, String second) {
        return cb.lower(cb.concat(cb.concat(user.get(first), " "), user.get(second)));
    }

    /** « % » et « _ » saisis par l'utilisateur sont cherchés tels quels, pas comme des jokers SQL. */
    private static Predicate contains(CriteriaBuilder cb, Expression<String> field, String value) {
        String escaped = value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return cb.like(field, "%" + escaped + "%", ESCAPE);
    }
}
