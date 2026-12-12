package com.bankati.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.bankati.user.domain.Role;
import com.bankati.user.domain.User;
import com.bankati.user.dto.LoginRequest;
import com.bankati.user.exception.AccountBlockedException;
import com.bankati.user.exception.InvalidCredentialsException;
import com.bankati.user.repository.UserRepository;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    private static final String PHONE = "0611111111";

    @Mock
    private UserRepository userRepository;
    @Mock
    private PasswordEncoder passwordEncoder;

    private AuthService authService;
    private User user;

    @BeforeEach
    void setUp() {
        authService = new AuthService(userRepository, passwordEncoder);
        user = User.create(PHONE, "Test", "User", null, "AA000001", Role.CLIENT, "hash", null);
        when(userRepository.findByPhoneNumber(PHONE)).thenReturn(Optional.of(user));
    }

    @Test
    void each_wrong_password_increments_the_counter() {
        when(passwordEncoder.matches(anyString(), anyString())).thenReturn(false);

        assertThatThrownBy(() -> authService.login(new LoginRequest(PHONE, "mauvais")))
            .isInstanceOf(InvalidCredentialsException.class);
        assertThatThrownBy(() -> authService.login(new LoginRequest(PHONE, "mauvais")))
            .isInstanceOf(InvalidCredentialsException.class);

        assertThat(user.getFailedAttempts()).isEqualTo(2);
        assertThat(user.isBlocked()).isFalse();
    }

    @Test
    void account_is_blocked_at_the_fifth_failure() {
        when(passwordEncoder.matches(anyString(), anyString())).thenReturn(false);

        for (int i = 1; i <= 4; i++) {
            assertThatThrownBy(() -> authService.login(new LoginRequest(PHONE, "mauvais")))
                .isInstanceOf(InvalidCredentialsException.class);
        }
        assertThatThrownBy(() -> authService.login(new LoginRequest(PHONE, "mauvais")))
            .isInstanceOf(AccountBlockedException.class);

        assertThat(user.isBlocked()).isTrue();
        assertThat(user.getLockedAt()).isNotNull();
    }

    @Test
    void blocked_account_is_refused_even_with_the_right_password() {
        user.block();

        assertThatThrownBy(() -> authService.login(new LoginRequest(PHONE, "bon")))
            .isInstanceOf(AccountBlockedException.class);
    }

    @Test
    void successful_login_resets_the_counter() {
        when(passwordEncoder.matches("mauvais", "hash")).thenReturn(false);
        when(passwordEncoder.matches("bon", "hash")).thenReturn(true);

        for (int i = 1; i <= 4; i++) {
            assertThatThrownBy(() -> authService.login(new LoginRequest(PHONE, "mauvais")))
                .isInstanceOf(InvalidCredentialsException.class);
        }
        authService.login(new LoginRequest(PHONE, "bon"));

        assertThat(user.getFailedAttempts()).isZero();
        assertThat(user.isBlocked()).isFalse();
    }
}
