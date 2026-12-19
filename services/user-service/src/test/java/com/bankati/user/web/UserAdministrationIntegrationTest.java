package com.bankati.user.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.bankati.user.domain.Role;
import com.bankati.user.domain.User;
import com.bankati.user.repository.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Administration des utilisateurs (CFL-154) sur un vrai PostgreSQL : déblocage, réinitialisation du mot de
 * passe, filtres, compteurs et refus par rôle. Chaque test crée ses propres utilisateurs.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ExtendWith(OutputCaptureExtension.class)
class UserAdministrationIntegrationTest {

    private static final String USER_ID = "X-User-Id";
    private static final String PASSWORD = "Bon-Mot-De-Passe-1";
    private static final AtomicInteger SEQUENCE = new AtomicInteger();

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private UserRepository users;
    @Autowired private PasswordEncoder passwordEncoder;

    /** Nom de famille propre à chaque test : isole ses utilisateurs dans la liste. */
    private final String family = "Famille" + UUID.randomUUID().toString().substring(0, 8);
    private User admin;
    private User agent;
    private User client;

    @BeforeEach
    void someUsers() {
        admin = save("Amina", Role.ADMIN, null);
        agent = save("Karim", Role.AGENT, admin.getId());
        client = save("Sara", Role.CLIENT, agent.getId());
    }

    // ── Déblocage (USR-02) ──────────────────────────────────────────────────

    @Test
    void a_locked_account_is_unblocked_and_can_log_in_again() throws Exception {
        lock(client);
        login(client, PASSWORD).andExpect(status().isForbidden());

        mvc.perform(patch("/api/users/{id}/unblock", client.getId()).header(USER_ID, admin.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.failedAttempts").value(0))
                .andExpect(jsonPath("$.lockedAt").value(nullValue()));

        User saved = reload(client);
        assertThat(saved.isBlocked()).isFalse();
        assertThat(saved.getFailedAttempts()).isZero();
        assertThat(saved.getLockedAt()).isNull();
        login(client, PASSWORD).andExpect(status().isOk());
    }

    @Test
    void an_agent_blocks_and_unblocks_a_client() throws Exception {
        mvc.perform(patch("/api/users/{id}/block", client.getId()).header(USER_ID, agent.getId()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("BLOCKED"));
        mvc.perform(patch("/api/users/{id}/unblock", client.getId()).header(USER_ID, agent.getId()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACTIVE"));
    }

    @ParameterizedTest
    @CsvSource({"ADMIN, block", "ADMIN, unblock", "AGENT, block", "AGENT, unblock",
            "MERCHANT, block", "MERCHANT, unblock", "ENSEIGNANT, block", "ENSEIGNANT, unblock"})
    void an_agent_never_changes_the_access_of_anyone_but_a_client(Role target, String action) throws Exception {
        User other = save("Autre", target, admin.getId());
        boolean blockedBefore = action.equals("unblock");
        if (blockedBefore) {
            other.block();
            users.save(other);
        }

        expectForbidden(mvc.perform(patch("/api/users/{id}/" + action, other.getId()).header(USER_ID, agent.getId())));

        assertThat(reload(other).isBlocked()).isEqualTo(blockedBefore);
    }

    // ── Réinitialisation du mot de passe (USR-03) ───────────────────────────

    @Test
    void the_admin_gets_a_temporary_password_that_must_be_changed(CapturedOutput logs) throws Exception {
        String body = mvc.perform(post("/api/users/{id}/reset-password", client.getId()).header(USER_ID, admin.getId()))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.user.mustChangePassword").value(true))
                .andReturn().getResponse().getContentAsString();
        String temporary = json.readTree(body).get("temporaryPassword").asText();

        // même règle que les mots de passe choisis : 10 caractères, minuscule, majuscule, chiffre
        assertThat(temporary).hasSizeGreaterThanOrEqualTo(10)
                .containsPattern("[a-z]").containsPattern("[A-Z]").containsPattern("[0-9]");
        login(client, PASSWORD).andExpect(status().isUnauthorized());
        login(client, temporary).andExpect(status().isOk()).andExpect(jsonPath("$.passwordChangeRequired").value(true));

        // affiché une seule fois : ni dans la fiche, ni dans les logs, et haché en base
        mvc.perform(get("/api/users/{id}", client.getId()).header(USER_ID, admin.getId()))
                .andExpect(jsonPath("$.temporaryPassword").doesNotExist());
        assertThat(reload(client).getPasswordHash()).doesNotContain(temporary);
        assertThat(logs.getAll()).contains("Mot de passe réinitialisé id=" + client.getId()).doesNotContain(temporary);
    }

    @Test
    void a_reset_does_not_unlock_the_account() throws Exception {
        lock(client);

        mvc.perform(post("/api/users/{id}/reset-password", client.getId()).header(USER_ID, admin.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.status").value("BLOCKED"));
    }

    @Test
    void an_admin_cannot_reset_their_own_password_nor_block_themselves() throws Exception {
        expectForbidden(mvc.perform(post("/api/users/{id}/reset-password", admin.getId()).header(USER_ID, admin.getId())));
        expectForbidden(mvc.perform(patch("/api/users/{id}/block", admin.getId()).header(USER_ID, admin.getId())));

        assertThat(reload(admin).isMustChangePassword()).isFalse();
        assertThat(reload(admin).isBlocked()).isFalse();
    }

    // ── Liste et filtres (USR-04) ───────────────────────────────────────────

    @Test
    void the_list_is_filtered_by_role_and_status() throws Exception {
        User locked = save("Verrou", Role.CLIENT, admin.getId());
        lock(locked);
        User blocked = save("Bloque", Role.CLIENT, admin.getId());
        blocked.block();
        users.save(blocked);

        expectFirstNames("role=CLIENT", "Sara", "Verrou", "Bloque");
        expectFirstNames("role=AGENT", "Karim");
        expectFirstNames("status=ACTIVE", "Amina", "Karim", "Sara");
        expectFirstNames("status=BLOCKED", "Bloque");
        expectFirstNames("status=LOCKED", "Verrou");
        expectFirstNames("role=AGENT&status=LOCKED");
        expectFirstNames("role=&status=", "Amina", "Karim", "Sara", "Verrou", "Bloque");   // filtres vides ignorés
    }

    @Test
    void the_text_finds_a_name_in_both_orders_or_a_part_of_the_phone() throws Exception {
        String phone = client.getPhoneNumber();

        for (String text : new String[] {"sara " + family, family + " SARA", phone, phone.substring(2),
                phone.substring(0, 2) + " " + phone.substring(2, 4) + " " + phone.substring(4)}) {
            mvc.perform(get("/api/users").param("q", text).header(USER_ID, admin.getId()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.page.totalElements").value(1))
                    .andExpect(jsonPath("$.content[0].id").value(client.getId().toString()));
        }
        // « % » et « _ » ne sont pas des jokers
        mvc.perform(get("/api/users").param("q", "%" + family).header(USER_ID, admin.getId()))
                .andExpect(jsonPath("$.page.totalElements").value(0));
        mvc.perform(get("/api/users").param("q", "Sara_" + family).header(USER_ID, admin.getId()))
                .andExpect(jsonPath("$.page.totalElements").value(0));
    }

    @Test
    void the_total_counts_every_page_of_the_filtered_list() throws Exception {
        mvc.perform(get("/api/users").param("q", family).param("size", "2").param("page", "1")
                        .header(USER_ID, admin.getId()))
                .andExpect(jsonPath("$.page.totalElements").value(3))
                .andExpect(jsonPath("$.page.totalPages").value(2))
                .andExpect(jsonPath("$.content", hasSize(1)));
    }

    @ParameterizedTest
    @CsvSource({"status, VERROUILLE", "role, DIRECTEUR"})
    void an_unknown_filter_value_is_a_400(String parameter, String value) throws Exception {
        mvc.perform(get("/api/users").param(parameter, value).header(USER_ID, admin.getId()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    // ── Champs de UserResponse et compteurs (USR-04) ────────────────────────

    @Test
    void the_user_file_shows_the_last_login_the_failures_and_the_creator() throws Exception {
        mvc.perform(get("/api/users/{id}", client.getId()).header(USER_ID, admin.getId()))
                .andExpect(jsonPath("$.lastLoginAt").value(nullValue()))
                .andExpect(jsonPath("$.createdBy").value("Karim " + family));

        Instant before = Instant.now().minusSeconds(1);
        login(client, "mauvais").andExpect(status().isUnauthorized());
        assertThat(reload(client).getLastLoginAt()).isNull();   // un échec n'est pas une connexion
        login(client, PASSWORD).andExpect(status().isOk());
        login(client, "mauvais").andExpect(status().isUnauthorized());

        mvc.perform(get("/api/users/{id}", client.getId()).header(USER_ID, admin.getId()))
                .andExpect(jsonPath("$.failedAttempts").value(1));
        assertThat(reload(client).getLastLoginAt()).isBetween(before, Instant.now().plusSeconds(1));
    }

    @Test
    void the_list_shows_the_creator_of_each_user() throws Exception {
        mvc.perform(get("/api/users").param("q", family).param("role", "CLIENT").header(USER_ID, admin.getId()))
                .andExpect(jsonPath("$.content[0].createdBy").value("Karim " + family));
        mvc.perform(get("/api/users").param("q", family).param("role", "ADMIN").header(USER_ID, admin.getId()))
                .andExpect(jsonPath("$.content[0].createdBy").value(nullValue()));
    }

    @Test
    void the_stats_count_the_roles_and_the_locked_accounts() throws Exception {
        JsonNode before = stats();
        save("Client", Role.CLIENT, null);
        save("Agent", Role.AGENT, null);
        save("Admin", Role.ADMIN, null);
        save("Marchand", Role.MERCHANT, null);
        lock(save("Verrou", Role.CLIENT, null));
        User blocked = save("Bloque", Role.CLIENT, null);
        blocked.block();   // blocage manuel : pas un compte verrouillé
        users.save(blocked);
        JsonNode after = stats();

        assertThat(after.get("clients").asLong() - before.get("clients").asLong()).isEqualTo(3);
        assertThat(after.get("agents").asLong() - before.get("agents").asLong()).isEqualTo(1);
        assertThat(after.get("admins").asLong() - before.get("admins").asLong()).isEqualTo(1);
        assertThat(after.get("locked").asLong() - before.get("locked").asLong()).isEqualTo(1);
    }

    // ── Accès refusé par rôle ───────────────────────────────────────────────

    @ParameterizedTest(name = "{0} {1} {2}")
    @CsvSource({
            "AGENT,      GET,   /api/users",
            "AGENT,      GET,   /api/users/stats",
            "AGENT,      POST,  /api/users/{id}/reset-password",
            "CLIENT,     GET,   /api/users",
            "CLIENT,     GET,   /api/users/stats",
            "CLIENT,     PATCH, /api/users/{id}/block",
            "CLIENT,     PATCH, /api/users/{id}/unblock",
            "CLIENT,     POST,  /api/users/{id}/reset-password",
            "MERCHANT,   GET,   /api/users/stats",
            "MERCHANT,   PATCH, /api/users/{id}/unblock",
            "MERCHANT,   POST,  /api/users/{id}/reset-password",
            "ENSEIGNANT, GET,   /api/users/stats",
            "ENSEIGNANT, PATCH, /api/users/{id}/unblock",
            "ENSEIGNANT, POST,  /api/users/{id}/reset-password"
    })
    void the_wrong_role_is_refused_and_nothing_changes(Role role, String method, String path) throws Exception {
        User caller = save("Appelant", role, null);

        expectForbidden(mvc.perform(request(HttpMethod.valueOf(method), path.replace("{id}", client.getId().toString()))
                .header(USER_ID, caller.getId())));

        assertThat(reload(client).isBlocked()).isFalse();
        assertThat(reload(client).getPasswordHash()).isEqualTo(client.getPasswordHash());
    }

    @Test
    void without_an_identity_every_new_endpoint_answers_401() throws Exception {
        mvc.perform(get("/api/users/stats")).andExpect(status().isUnauthorized());
        mvc.perform(patch("/api/users/{id}/unblock", client.getId())).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/users/{id}/reset-password", client.getId())).andExpect(status().isUnauthorized());
    }

    @Test
    void an_unknown_user_is_a_404() throws Exception {
        UUID unknown = UUID.randomUUID();
        mvc.perform(patch("/api/users/{id}/unblock", unknown).header(USER_ID, admin.getId()))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/users/{id}/reset-password", unknown).header(USER_ID, admin.getId()))
                .andExpect(status().isNotFound());
    }

    // ── helpers ─────────────────────────────────────────────────────────────

    /** Un utilisateur actif, mot de passe provisoire déjà changé. */
    private User save(String firstName, Role role, UUID createdBy) {
        int n = SEQUENCE.incrementAndGet();
        User user = User.create("07%08d".formatted(31_000_000 + n), firstName, family, null, "ADM" + n, role, "x", createdBy);
        user.changePassword(passwordEncoder.encode(PASSWORD));
        return users.save(user);
    }

    /** Cinq mauvais mots de passe, comme un vrai utilisateur. */
    private void lock(User user) throws Exception {
        for (int i = 0; i < 5; i++) {
            login(user, "mauvais");
        }
        assertThat(reload(user).getLockedAt()).isNotNull();
    }

    private ResultActions login(User user, String password) throws Exception {
        return mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content("""
                {"phoneNumber": "%s", "password": "%s"}
                """.formatted(user.getPhoneNumber(), password)));
    }

    private User reload(User user) {
        return users.findById(user.getId()).orElseThrow();
    }

    private void expectFirstNames(String filters, String... firstNames) throws Exception {
        mvc.perform(get("/api/users?q=" + family + "&" + filters).header(USER_ID, admin.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[*].firstName", containsInAnyOrder(firstNames)));
    }

    private JsonNode stats() throws Exception {
        return json.readTree(mvc.perform(get("/api/users/stats").header(USER_ID, admin.getId()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private static void expectForbidden(ResultActions result) throws Exception {
        result.andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN_OPERATION"));
    }
}
