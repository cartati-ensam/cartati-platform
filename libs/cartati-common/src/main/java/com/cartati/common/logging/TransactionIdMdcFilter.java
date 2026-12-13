package com.cartati.common.logging;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.MDC;

import java.io.IOException;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Servlet filter: at the entry of each HTTP request, puts the {@code transactionId} in the MDC
 * ({@link TransactionMdc#KEY}); at the end, removes it (threads are reused by Tomcat).
 *
 * <p>Where the id is taken from, in this order:
 * <ol>
 *   <li>the {@value #HEADER} header, if a caller sends it;</li>
 *   <li>the path: {@code .../authorizations/{transactionId}}, {@code .../payments/{id}},
 *       {@code .../transactions/{id}} (see {@link #DEFAULT_PATH_PATTERN});</li>
 *   <li>otherwise the request has no transactionId yet (e.g. POST with the id in the body):
 *       the controller calls {@link TransactionMdc#set(String)}, this filter still cleans up.</li>
 * </ol>
 *
 * Spring Boot registers any {@code Filter} bean automatically:
 * <pre>{@code
 * @Bean
 * TransactionIdMdcFilter transactionIdMdcFilter() {
 *     return new TransactionIdMdcFilter();
 * }
 * }</pre>
 */
public class TransactionIdMdcFilter implements Filter {

    /** Optional header carrying the transactionId (common.yaml, parameters/TransactionIdHeader). */
    public static final String HEADER = "X-Transaction-Id";

    /** Group 1 = the transactionId. */
    public static final Pattern DEFAULT_PATH_PATTERN = Pattern.compile(
            "/(?:authorizations|payments|transactions)/([0-9A-Fa-f-]{36})(?:/|$)");

    private final Pattern pathPattern;

    public TransactionIdMdcFilter() {
        this(DEFAULT_PATH_PATTERN);
    }

    /** @param pathPattern a regex whose group 1 is the transactionId in the request URI */
    public TransactionIdMdcFilter(Pattern pathPattern) {
        this.pathPattern = Objects.requireNonNull(pathPattern, "pathPattern");
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        String previous = MDC.get(TransactionMdc.KEY);
        if (request instanceof HttpServletRequest http) {
            TransactionMdc.set(transactionIdOf(http));
        }
        try {
            chain.doFilter(request, response);
        } finally {
            if (previous == null) {
                MDC.remove(TransactionMdc.KEY);
            } else {
                MDC.put(TransactionMdc.KEY, previous);
            }
        }
    }

    /** The transactionId found in the header or the path, or null (validated by TransactionMdc). */
    String transactionIdOf(HttpServletRequest request) {
        String header = request.getHeader(HEADER);
        if (TransactionMdc.normalize(header) != null) {
            return header;
        }
        String uri = request.getRequestURI();
        if (uri != null) {
            Matcher m = pathPattern.matcher(uri);
            if (m.find()) {
                return m.group(1);
            }
        }
        return null;
    }
}
