package com.bankati.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.bankati.user.domain.Role;
import com.bankati.user.domain.User;
import com.bankati.user.dto.CreateUserRequest;
import com.bankati.user.dto.CreatedUserResponse;
import com.bankati.user.exception.DuplicateUserException;
import com.bankati.user.exception.ForbiddenOperationException;
import com.bankati.user.mapper.UserMapper;
import com.bankati.user.repository.UserRepository;
import com.bankati.user.security.AuthenticatedUser;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    @Mock
    private UserRepository userRepository;
    @Mock
    private PasswordEncoder passwordEncoder;
    @Mock
    private TemporaryPasswordGenerator passwordGenerator;

    private UserService userService;

    private final AuthenticatedUser admin = new AuthenticatedUser(UUID.randomUUID(), Role.ADMIN);
    private final AuthenticatedUser agent = new AuthenticatedUser(UUID.randomUUID(), Role.AGENT);

    @BeforeEach
    void setUp() {
        userService = new UserService(userRepository, passwordEncoder, passwordGenerator, new UserMapper());
    }

    @Test
    void admin_can_create_an_agent_with_a_hashed_temporary_password() {
        when(passwordGenerator.generate()).thenReturn("Temp1234abcd");
        when(passwordEncoder.encode("Temp1234abcd")).thenReturn("hashed");

        CreatedUserResponse response = userService.createUser(request("0611111111", Role.AGENT), admin);

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(saved.capture());
        assertThat(saved.getValue().getPasswordHash()).isEqualTo("hashed");
        assertThat(saved.getValue().isMustChangePassword()).isTrue();
        assertThat(saved.getValue().getCreatedBy()).isEqualTo(admin.id());
        assertThat(response.temporaryPassword()).isEqualTo("Temp1234abcd");
        assertThat(response.user().role()).isEqualTo(Role.AGENT);
    }

    @Test
    void agent_can_create_a_client() {
        when(passwordGenerator.generate()).thenReturn("Temp1234abcd");
        when(passwordEncoder.encode(any())).thenReturn("hashed");

        CreatedUserResponse response = userService.createUser(request("0622222222", Role.CLIENT), agent);

        assertThat(response.user().role()).isEqualTo(Role.CLIENT);
    }

    @Test
    void agent_cannot_create_an_admin() {
        assertThatThrownBy(() -> userService.createUser(request("0633333333", Role.ADMIN), agent))
                .isInstanceOf(ForbiddenOperationException.class);
        verify(userRepository, never()).save(any());
    }
    @Test
    void agent_cannot_create_an_agent() {
        assertThatThrownBy(() -> userService.createUser(request("0644444444", Role.AGENT), agent))
            .isInstanceOf(ForbiddenOperationException.class);
        verify(userRepository, never()).save(any());
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"MERCHANT", "ENSEIGNANT"})
    void admin_can_create_a_merchant_and_a_teacher(Role role) {
        when(passwordGenerator.generate()).thenReturn("Temp1234abcd");
        when(passwordEncoder.encode(any())).thenReturn("hashed");

        CreatedUserResponse response = userService.createUser(request("0611111112", role), admin);

        assertThat(response.user().role()).isEqualTo(role);
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"MERCHANT", "ENSEIGNANT"})
    void agent_cannot_create_a_merchant_or_a_teacher(Role role) {
        assertThatThrownBy(() -> userService.createUser(request("0611111113", role), agent))
                .isInstanceOf(ForbiddenOperationException.class);
        verify(userRepository, never()).save(any());
    }

    @Test
    void creation_is_refused_when_phone_number_already_exists() {
        when(userRepository.existsByPhoneNumber("0644444444")).thenReturn(true);

        assertThatThrownBy(() -> userService.createUser(request("0644444444", Role.CLIENT), admin))
                .isInstanceOf(DuplicateUserException.class);
        verify(userRepository, never()).save(any());
    }

    @Test
    void creation_is_refused_when_email_already_exists() {
        when(userRepository.existsByEmailIgnoreCase("sara@example.ma")).thenReturn(true);
        CreateUserRequest withEmail = new CreateUserRequest(
                "0666666666", "Sara", "Alaoui", " sara@example.ma ", "CIN0666666666", Role.CLIENT);

        assertThatThrownBy(() -> userService.createUser(withEmail, admin))
                .isInstanceOf(DuplicateUserException.class);
        verify(userRepository, never()).save(any());
    }

    @Test
    void blank_email_is_stored_as_null() {
        User user = User.create("0677777777", "Sara", "Alaoui", "  ", "AB777777", Role.CLIENT, "hash", null);

        assertThat(user.getEmail()).isNull();
    }

    @Test
    void admin_cannot_block_himself() {
        assertThatThrownBy(() -> userService.block(admin.id(), admin))
                .isInstanceOf(ForbiddenOperationException.class);
    }

    @Test
    void blocking_a_user_changes_its_status() {
        User user = User.create("0655555555", "Sara", "Alaoui", null, "AB123456", Role.CLIENT, "hash", admin.id());
        UUID id = UUID.randomUUID();
        when(userRepository.findById(id)).thenReturn(Optional.of(user));

        userService.block(id, admin);

        assertThat(user.isBlocked()).isTrue();
    }

    private static CreateUserRequest request(String phone, Role role) {
        return new CreateUserRequest(phone, "Youssef", "Bennani", null, "CIN" + phone, role);
    }
}
