package com.bankati.user.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.bankati.user.domain.Role;
import com.bankati.user.domain.User;

public interface UserRepository extends JpaRepository<User, UUID> {

    Optional<User> findByPhoneNumber(String phoneNumber);

    boolean existsByPhoneNumber(String phoneNumber);

    boolean existsByNationalId(String nationalId);

    /** L'email est unique sans tenir compte de la casse (index uq_users_email en base). */
    boolean existsByEmailIgnoreCase(String email);

    boolean existsByRole(Role role);
}
