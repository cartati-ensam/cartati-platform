package com.bankati.user.service;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.bankati.user.domain.Role;
import com.bankati.user.domain.User;
import com.bankati.user.dto.CreateUserRequest;
import com.bankati.user.dto.CreatedUserResponse;
import com.bankati.user.dto.UserResponse;
import com.bankati.user.dto.UserStatsResponse;
import com.bankati.user.dto.UserStatusFilter;
import com.bankati.user.exception.DuplicateUserException;
import com.bankati.user.exception.ForbiddenOperationException;
import com.bankati.user.exception.UserNotFoundException;
import com.bankati.user.mapper.UserMapper;
import com.bankati.user.repository.UserRepository;
import com.bankati.user.repository.UserSpecifications;
import com.bankati.user.security.AuthenticatedUser;

/**
 * Gestion des utilisateurs.
 *
 * Règles de création :
 * <ul>
 *   <li>un ADMIN peut créer tous les rôles, y compris MERCHANT et ENSEIGNANT ;</li>
 *   <li>un AGENT peut créer uniquement des CLIENT ;</li>
 *   <li>CLIENT, MERCHANT et ENSEIGNANT ne peuvent créer personne (bloqués dans le contrôleur).</li>
 * </ul>
 * Blocage et déblocage (CFL-154) : un ADMIN agit sur tous les comptes sauf le sien, un AGENT uniquement
 * sur les CLIENT. La réinitialisation du mot de passe est réservée à l'ADMIN.
 */
@Service
@Transactional(readOnly = true)
public class UserService {

    private static final Logger log = LoggerFactory.getLogger(UserService.class);

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final TemporaryPasswordGenerator passwordGenerator;
    private final UserMapper mapper;

    public UserService(UserRepository userRepository, PasswordEncoder passwordEncoder,
                       TemporaryPasswordGenerator passwordGenerator, UserMapper mapper) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.passwordGenerator = passwordGenerator;
        this.mapper = mapper;
    }

    @Transactional
    public CreatedUserResponse createUser(CreateUserRequest request, AuthenticatedUser creator) {
        checkCreationAllowed(creator.role(), request.role());

        if (userRepository.existsByPhoneNumber(request.phoneNumber())) {
            throw new DuplicateUserException("numéro de téléphone");
        }
        if (userRepository.existsByNationalId(request.nationalId())) {
            throw new DuplicateUserException("numéro de CIN");
        }
        if (request.email() != null && !request.email().isBlank()
                && userRepository.existsByEmailIgnoreCase(request.email().trim())) {
            throw new DuplicateUserException("email");
        }

        String temporaryPassword = passwordGenerator.generate();
        User user = User.create(
                request.phoneNumber(),
                request.firstName(),
                request.lastName(),
                request.email(),
                request.nationalId(),
                request.role(),
                passwordEncoder.encode(temporaryPassword),
                creator.id());
        userRepository.save(user);

        // Jamais de mot de passe ni de CIN dans les logs
        log.info("Utilisateur créé id={} role={} par={}", user.getId(), user.getRole(), creator.id());
        return new CreatedUserResponse(toResponse(user), temporaryPassword);
    }

    /** @param text partie du nom ou du téléphone ; chaque filtre null est ignoré */
    public Page<UserResponse> search(String text, Role role, UserStatusFilter status, Pageable pageable) {
        Page<User> page = userRepository.findAll(UserSpecifications.matching(text, role, status), pageable);
        // Une seule requête pour les créateurs de toute la page
        Map<UUID, String> creators = userRepository.findAllById(
                        page.stream().map(User::getCreatedBy).filter(Objects::nonNull).distinct().toList())
                .stream().collect(Collectors.toMap(User::getId, UserService::fullName));
        return page.map(user -> mapper.toResponse(user,
                user.getCreatedBy() == null ? null : creators.get(user.getCreatedBy())));
    }

    public UserStatsResponse stats() {
        return userRepository.computeStats();
    }

    public UserResponse findById(UUID id) {
        return toResponse(getUser(id));
    }

    @Transactional
    public UserResponse block(UUID id, AuthenticatedUser caller) {
        if (id.equals(caller.id())) {
            throw new ForbiddenOperationException("Vous ne pouvez pas bloquer votre propre compte");
        }
        User user = getUser(id);
        checkAccessChangeAllowed(caller, user);
        user.block();
        log.info("Utilisateur bloqué id={} par={}", id, caller.id());
        return toResponse(user);
    }

    /** Sans effet visible sur un compte déjà actif, à part le compteur d'échecs remis à zéro. */
    @Transactional
    public UserResponse unblock(UUID id, AuthenticatedUser caller) {
        User user = getUser(id);
        checkAccessChangeAllowed(caller, user);
        user.unblock();
        log.info("Utilisateur débloqué id={} par={}", id, caller.id());
        return toResponse(user);
    }

    /**
     * Remplace le mot de passe par un provisoire, renvoyé une seule fois. Le compte garde son état : un compte
     * verrouillé doit aussi être débloqué.
     */
    @Transactional
    public CreatedUserResponse resetPassword(UUID id, AuthenticatedUser admin) {
        if (id.equals(admin.id())) {
            // change-password exige le mot de passe actuel : une session volée ne doit pas pouvoir s'en passer
            throw new ForbiddenOperationException(
                    "Utilisez le changement de mot de passe pour votre propre compte");
        }
        User user = getUser(id);
        String temporaryPassword = passwordGenerator.generate();
        user.resetPassword(passwordEncoder.encode(temporaryPassword));
        // Jamais le mot de passe dans les logs
        log.info("Mot de passe réinitialisé id={} par={}", id, admin.id());
        return new CreatedUserResponse(toResponse(user), temporaryPassword);
    }

    User getUser(UUID id) {
        return userRepository.findById(id).orElseThrow(() -> new UserNotFoundException(id));
    }

    private UserResponse toResponse(User user) {
        String createdBy = user.getCreatedBy() == null ? null
                : userRepository.findById(user.getCreatedBy()).map(UserService::fullName).orElse(null);
        return mapper.toResponse(user, createdBy);
    }

    private static String fullName(User user) {
        return user.getFirstName() + " " + user.getLastName();
    }

    private void checkAccessChangeAllowed(AuthenticatedUser caller, User target) {
        if (caller.role() == Role.AGENT && target.getRole() != Role.CLIENT) {
            throw new ForbiddenOperationException("Un agent ne peut bloquer ou débloquer que des clients");
        }
    }

    private void checkCreationAllowed(Role creatorRole, Role requestedRole) {
        if (creatorRole == Role.AGENT && requestedRole != Role.CLIENT) {
            throw new ForbiddenOperationException("Un agent ne peut créer que des clients");
        }
    }
}
