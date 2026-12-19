package com.bankati.user.repository;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.bankati.user.domain.Role;
import com.bankati.user.domain.User;
import com.bankati.user.dto.UserStatsResponse;

public interface UserRepository extends JpaRepository<User, UUID>, JpaSpecificationExecutor<User> {

    Optional<User> findByPhoneNumber(String phoneNumber);

    boolean existsByPhoneNumber(String phoneNumber);

    boolean existsByNationalId(String nationalId);

    /** L'email est unique sans tenir compte de la casse (index uq_users_email en base). */
    boolean existsByEmailIgnoreCase(String email);

    boolean existsByRole(Role role);

    /** Ne touche pas au champ version : une connexion ne fait jamais échouer une autre modification du compte. */
    @Modifying
    @Query("update User u set u.lastLoginAt = :now where u.id = :id")
    void recordLogin(@Param("id") UUID id, @Param("now") Instant now);

    /** Une seule requête pour les quatre compteurs. */
    @Query("""
            select new com.bankati.user.dto.UserStatsResponse(
                count(case when u.role = com.bankati.user.domain.Role.CLIENT then 1 end),
                count(case when u.role = com.bankati.user.domain.Role.AGENT then 1 end),
                count(case when u.role = com.bankati.user.domain.Role.ADMIN then 1 end),
                count(case when u.status = com.bankati.user.domain.UserStatus.BLOCKED
                            and u.lockedAt is not null then 1 end))
            from User u
            """)
    UserStatsResponse computeStats();
}
