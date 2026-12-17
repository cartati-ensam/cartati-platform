package com.bankati.user.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.bankati.user.domain.Role;
import com.bankati.user.domain.User;
import com.bankati.user.repository.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import com.bankati.user.security.JwtProperties;


/**
 * Parcours complet dans le service :
 * connexion de l'administrateur initial, changement de mot de passe obligatoire,
 * création d'un agent, puis création d'un client par cet agent.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuthFlowIntegrationTest {

    private static final String USER_ID = "X-User-Id";
    private static final String ADMIN_PHONE = "0600000000";
    private static final String ADMIN_INITIAL_PASSWORD = "Admin-Initial-2026";
    private static final String ADMIN_NEW_PASSWORD = "Admin-Nouveau-2026";

    @Autowired
    private JwtProperties jwtProperties;

    @Autowired
    private MockMvc mvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;

    private ResultActions attemptLogin(String phone, String password) throws Exception {
        return mvc.perform(post("/api/auth/login")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                        {"phoneNumber": "%s", "password": "%s"}
                        """.formatted(phone, password)));
    }

    @Test
    void full_onboarding_flow() throws Exception {
        // 1. Première connexion : seul le changement de mot de passe est autorisé
        JsonNode firstLogin = login(ADMIN_PHONE, ADMIN_INITIAL_PASSWORD);
        assertThat(firstLogin.get("passwordChangeRequired").asBoolean()).isTrue();
        String adminId = firstLogin.get("userId").asText();

        mvc.perform(get("/api/users/me").header(USER_ID, adminId))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("PASSWORD_CHANGE_REQUIRED"));

        // 2. Changement de mot de passe
        changePassword(adminId, ADMIN_INITIAL_PASSWORD, ADMIN_NEW_PASSWORD);

        // 3. L'administrateur a maintenant accès à son profil
        assertThat(login(ADMIN_PHONE, ADMIN_NEW_PASSWORD).get("passwordChangeRequired").asBoolean()).isFalse();
        mvc.perform(get("/api/users/me").header(USER_ID, adminId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.role").value("ADMIN"));

        // 4. L'administrateur crée un agent
        JsonNode agent = createUser(adminId, "0612345678", "AGENT", "AA111111");
        String agentPhone = agent.get("user").get("phoneNumber").asText();
        String agentTempPassword = agent.get("temporaryPassword").asText();

        // 5. L'agent se connecte, change son mot de passe, puis crée un client
        String agentId = login(agentPhone, agentTempPassword).get("userId").asText();
        changePassword(agentId, agentTempPassword, "Agent-Nouveau-2026");

        createUser(agentId, "0698765432", "CLIENT", "BB222222");

        // 6. Un agent ne peut pas lister tous les utilisateurs
        mvc.perform(get("/api/users").header(USER_ID, agentId))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("FORBIDDEN_OPERATION"));
    }

    @Test
    void wrong_password_is_rejected_with_a_stable_error_code() throws Exception {
        mvc.perform(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                                {"phoneNumber": "0600000000", "password": "mauvais"}
                                """))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
    }

    /**
     * Vérifie avec une vraie transaction que le compteur et le blocage sont bien enregistrés
     * (ils ne doivent pas être annulés par l'exception de connexion refusée).
     */
    @Test
    void account_is_blocked_after_five_failed_logins() throws Exception {
        User user = userRepository.save(User.create("0677777777", "Test", "Blocage", null,
            "CC333333", Role.CLIENT, passwordEncoder.encode("Bon-Mot-De-Passe-1"), null));

        for (int i = 1; i <= 4; i++) {
            attemptLogin("0677777777", "mauvais")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
        }
        attemptLogin("0677777777", "mauvais")
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("ACCOUNT_BLOCKED"));

        // Même le bon mot de passe est refusé
        attemptLogin("0677777777", "Bon-Mot-De-Passe-1")
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("ACCOUNT_BLOCKED"));

        User saved = userRepository.findById(user.getId()).orElseThrow();
        assertThat(saved.isBlocked()).isTrue();
        assertThat(saved.getFailedAttempts()).isEqualTo(5);
        assertThat(saved.getLockedAt()).isNotNull();
    }

    @Test
    void request_without_user_id_is_rejected() throws Exception {
        mvc.perform(get("/api/users/me"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    /**
     * X-Correlation-Id est posé sur la réponse par la Gateway seule.
     * Si user-service le posait aussi, le client le recevrait deux fois.
     */
    @Test
    void user_service_does_not_set_the_correlation_header_itself() throws Exception {
        mvc.perform(get("/api/users/me").header("X-Correlation-Id", "test-123"))
            .andExpect(header().doesNotExist("X-Correlation-Id"));
    }

    @Test
    void login_returns_a_signed_jwt_with_user_id_and_role() throws Exception {
        User user = userRepository.save(User.create("0655555555", "Test", "Jwt", null,
            "DD444444", Role.CLIENT, passwordEncoder.encode("Bon-Mot-De-Passe-1"), null));
        JsonNode response = login("0655555555", "Bon-Mot-De-Passe-1");
        Jwt jwt = NimbusJwtDecoder.withSecretKey(new SecretKeySpec(
                jwtProperties.secret().getBytes(StandardCharsets.UTF_8), "HmacSHA256")).build()
            .decode(response.get("accessToken").asText());
        assertThat(response.get("tokenType").asText()).isEqualTo("Bearer");
        assertThat(jwt.getSubject()).isEqualTo(user.getId().toString());
        assertThat(jwt.getClaimAsStringList("roles")).containsExactly("CLIENT");
    }

    /** CFL-61 : un commerçant et un enseignant se connectent, mais n'ont aucun droit sur les utilisateurs. */
    @ParameterizedTest
    @CsvSource({
        "MERCHANT,   0655555561, EE555561, 0655555571, EE555571",
        "ENSEIGNANT, 0655555562, EE555562, 0655555572, EE555572"
    })
    void merchant_and_teacher_log_in_but_cannot_manage_users(Role role, String phone, String nationalId,
            String otherPhone, String otherNationalId) throws Exception {
        User user = User.create(phone, "Test", "Role", null, nationalId, role,
            passwordEncoder.encode("provisoire"), null);
        user.changePassword(passwordEncoder.encode("Bon-Mot-De-Passe-1"));   // plus de mot de passe provisoire
        String id = userRepository.save(user).getId().toString();

        assertThat(login(phone, "Bon-Mot-De-Passe-1").get("role").asText()).isEqualTo(role.name());
        mvc.perform(get("/api/users/me").header(USER_ID, id))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.role").value(role.name()));

        expectForbidden(mvc.perform(get("/api/users").header(USER_ID, id)));
        expectForbidden(mvc.perform(get("/api/users/" + id).header(USER_ID, id)));
        expectForbidden(mvc.perform(patch("/api/users/" + id + "/block").header(USER_ID, id)));
        expectForbidden(mvc.perform(post("/api/users").header(USER_ID, id)
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                            {"phoneNumber": "%s", "firstName": "Test", "lastName": "Refus",
                             "nationalId": "%s", "role": "CLIENT"}
                            """.formatted(otherPhone, otherNationalId))));
        assertThat(userRepository.existsByPhoneNumber(otherPhone)).isFalse();
    }

    private static void expectForbidden(ResultActions result) throws Exception {
        result.andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("FORBIDDEN_OPERATION"));
    }

    private JsonNode login(String phone, String password) throws Exception {
        MvcResult result = mvc.perform(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                                {"phoneNumber": "%s", "password": "%s"}
                                """.formatted(phone, password)))
            .andExpect(status().isOk())
            .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private void changePassword(String userId, String current, String next) throws Exception {
        mvc.perform(post("/api/auth/change-password")
                .header(USER_ID, userId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                                {"currentPassword": "%s", "newPassword": "%s"}
                                """.formatted(current, next)))
            .andExpect(status().isNoContent());
    }

    private JsonNode createUser(String callerId, String phone, String role, String nationalId) throws Exception {
        MvcResult result = mvc.perform(post("/api/users")
                .header(USER_ID, callerId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                                {"phoneNumber": "%s", "firstName": "Test", "lastName": "CardFlow",
                                 "nationalId": "%s", "role": "%s"}
                                """.formatted(phone, nationalId, role)))
            .andExpect(status().isCreated())
            .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }
}
