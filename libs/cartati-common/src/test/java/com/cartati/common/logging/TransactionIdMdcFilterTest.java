package com.cartati.common.logging;

import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.MDC;

import java.lang.reflect.Proxy;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TransactionIdMdcFilterTest {

    private static final String TX = "3f2b8c1e-7a4d-4e8b-9c2a-1d5e6f7a8b9c";
    private static final String OTHER = "7d9f1c2a-4b3e-4c5d-9e8f-0a1b2c3d4e5f";

    private final TransactionIdMdcFilter filter = new TransactionIdMdcFilter();
    private final AtomicReference<String> seenByController = new AtomicReference<>();
    private final FilterChain controller = (req, res) -> seenByController.set(TransactionMdc.current());

    @AfterEach
    void clear() {
        MDC.clear();
    }

    @Test
    void transaction_id_from_the_path_is_in_the_mdc_during_the_request_then_removed() throws Exception {
        filter.doFilter(request("/api/switch/authorizations/" + TX + "/reversal", Map.of()), response(), controller);

        assertThat(seenByController.get()).isEqualTo(TX);
        assertThat(TransactionMdc.current()).isNull();
    }

    @Test
    void header_wins_over_the_path() throws Exception {
        filter.doFilter(request("/api/v1/authorizations/" + OTHER, Map.of("X-Transaction-Id", TX)),
                response(), controller);

        assertThat(seenByController.get()).isEqualTo(TX);
    }

    @Test
    void a_forged_header_is_ignored_and_the_path_is_used() throws Exception {
        filter.doFilter(request("/api/payments/" + OTHER,
                        Map.of("X-Transaction-Id", TX + "\nINFO fake line")), response(), controller);

        assertThat(seenByController.get()).isEqualTo(OTHER);
    }

    @Test
    void no_transaction_id_on_other_paths() throws Exception {
        filter.doFilter(request("/api/merchants/" + TX + "/terminals", Map.of()), response(), controller);

        assertThat(seenByController.get()).isNull();
    }

    @Test
    void id_set_by_the_controller_from_the_body_is_removed_at_the_end_even_on_error() {
        FilterChain failingController = (req, res) -> {
            TransactionMdc.set(TX);                                  // read from the JSON body
            throw new IllegalStateException("boom");
        };

        assertThatThrownBy(() -> filter.doFilter(request("/api/acquirer/payments", Map.of()),
                response(), failingController)).isInstanceOf(IllegalStateException.class);
        assertThat(TransactionMdc.current()).isNull();
    }

    @Test
    void custom_path_pattern() throws Exception {
        var custom = new TransactionIdMdcFilter(Pattern.compile("/api/clearing/operations/([0-9a-f-]{36})"));

        custom.doFilter(request("/api/clearing/operations/" + TX, Map.of()), response(), controller);

        assertThat(seenByController.get()).isEqualTo(TX);
    }

    @Test
    void every_log_line_of_the_request_shows_the_transaction_id() throws Exception {
        LogCapture logs = new LogCapture();
        Logger log = logs.logger("com.cartati.switchsvc.web.AuthorizationController");
        FilterChain loggingController = (req, res) -> {
            log.info("reversal requested");
            log.info("reversal sent to issuer");
        };

        String out = logs.capture(() -> {
            try {
                filter.doFilter(request("/api/switch/authorizations/" + TX + "/reversal", Map.of()),
                        response(), loggingController);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            log.info("next request, no payment");
        });
        logs.stop();

        String[] lines = out.split("\\R");
        assertThat(lines).hasSize(3);
        assertThat(lines[0]).contains("[tx=" + TX + "]");
        assertThat(lines[1]).contains("[tx=" + TX + "]");
        assertThat(lines[2]).contains("[tx=]");
    }

    // ── Minimal servlet doubles (no Spring, no Mockito) ────────────────────

    private static HttpServletRequest request(String uri, Map<String, String> headers) {
        return (HttpServletRequest) Proxy.newProxyInstance(
                TransactionIdMdcFilterTest.class.getClassLoader(),
                new Class<?>[]{HttpServletRequest.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getRequestURI" -> uri;
                    case "getHeader" -> headers.entrySet().stream()
                            .filter(h -> h.getKey().equalsIgnoreCase((String) args[0]))
                            .map(Map.Entry::getValue).findFirst().orElse(null);
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static HttpServletResponse response() {
        return (HttpServletResponse) Proxy.newProxyInstance(
                TransactionIdMdcFilterTest.class.getClassLoader(),
                new Class<?>[]{HttpServletResponse.class},
                (proxy, method, args) -> {
                    throw new UnsupportedOperationException(method.getName());
                });
    }
}
