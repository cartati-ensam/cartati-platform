package com.bankati.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import com.bankati.user.domain.Role;
import com.bankati.user.domain.User;
import com.bankati.user.repository.UserRepository;

/**
 * Checks the Flyway V2 migration of users_db on a real PostgreSQL (CFL-38, Testcontainers via
 * application-test.yml). The context starts with ddl-auto: validate, so it only loads if the
 * User entity matches the migrated schema.
 * Each test runs in a transaction that is rolled back; after a failed statement PostgreSQL
 * rejects the rest of the transaction, so each test expects at most one failure.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class UsersSchemaMigrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    UserRepository userRepository;

    @Test
    void every_migration_is_applied() {
        List<String> versions = jdbc.queryForList(
                "SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank", String.class);
        assertThat(versions).containsExactly("1", "2", "3");
    }

    @Test
    void all_tables_exist() {
        List<String> tables = jdbc.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'", String.class);
        assertThat(tables).contains("users", "login_attempts", "refresh_tokens");
    }

    @Test
    void the_user_entity_is_saved_and_read_back_through_the_migrated_schema() {
        User user = userRepository.saveAndFlush(
                User.create("0611111111", "Sara", "Alaoui", "sara@example.ma", "AB111111", Role.CLIENT, "hash", null));

        assertThat(jdbc.queryForMap("SELECT status, failed_attempts, must_change_password, version FROM users WHERE id = ?",
                user.getId()))
                .containsEntry("status", "ACTIVE")
                .containsEntry("failed_attempts", 0)
                .containsEntry("must_change_password", true)
                .containsEntry("version", 0L);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ADMIN", "AGENT", "CLIENT", "MERCHANT", "ENSEIGNANT"})
    void every_role_of_the_v2_schema_is_accepted(String role) {
        insertUser("0622222222", "AB222222", null, role);
    }

    @Test
    void an_unknown_role_is_refused() {
        assertThatThrownBy(() -> insertUser("0622222222", "AB222222", null, "SUPERADMIN"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void the_same_phone_number_cannot_be_used_twice() {
        insertUser("0633333333", "AB333333", null, "CLIENT");

        assertThatThrownBy(() -> insertUser("0633333333", "AB333334", null, "CLIENT"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void the_same_national_id_cannot_be_used_twice() {
        insertUser("0644444444", "AB444444", null, "CLIENT");

        assertThatThrownBy(() -> insertUser("0644444445", "AB444444", null, "CLIENT"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void email_is_optional_so_several_users_have_none() {
        insertUser("0655555551", "AB555551", null, "CLIENT");
        insertUser("0655555552", "AB555552", null, "CLIENT");
    }

    @Test
    void the_same_email_cannot_be_used_twice_whatever_its_case() {
        insertUser("0666666661", "AB666661", "sara@example.ma", "CLIENT");

        assertThatThrownBy(() -> insertUser("0666666662", "AB666662", "SARA@Example.ma", "CLIENT"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void a_phone_number_that_is_not_10_digits_is_refused() {
        assertThatThrownBy(() -> insertUser("06-1234567", "AB777777", null, "CLIENT"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void a_refresh_token_is_stored_only_as_a_sha256_hash() {
        UUID user = insertUser("0688888888", "AB888888", null, "CLIENT");

        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO refresh_tokens (user_id, token_hash, expires_at)
                VALUES (?, 'eyJhbGciOiJIUzI1NiJ9.plain.token.not.a.hash', now() + interval '7 days')
                """, user))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void a_login_attempt_belongs_to_an_existing_user() {
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO login_attempts (user_id, success) VALUES (?, false)", UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private UUID insertUser(String phone, String nationalId, String email, String role) {
        return jdbc.queryForObject("""
                INSERT INTO users (phone_number, first_name, last_name, national_id, email, password_hash, role)
                VALUES (?, 'Sara', 'Alaoui', ?, ?, 'hash', ?)
                RETURNING id
                """, UUID.class, phone, nationalId, email, role);
    }
}
