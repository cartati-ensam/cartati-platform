package com.bankati.gateway.security;

import java.net.InetSocketAddress;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;

/**
 * CFL-166 : la page de paiement de la boutique en ligne marche sans connexion (modèle « page de paiement
 * hébergée »). Seuls deux appels sont publics, écrits en toutes lettres :
 * <ul>
 *   <li>{@code POST /api/acquirer/payments} : payer, puis renvoyer le même paiement avec l'OTP ;</li>
 *   <li>{@code GET /api/acquirer/payments/{transactionId}} : suivre le statut pendant EN_ATTENTE.</li>
 * </ul>
 * Tout le reste de l'acquéreur reste protégé : capture, annulation, remboursements, espace marchand.
 * Un appel anonyme ne peut que <em>tenter</em> un paiement : il faut encore une carte valide, son CVV et l'OTP
 * reçu par le porteur.
 *
 * <p>Contre les robots qui essaient des CVV, chaque adresse IP a un nombre maximal d'appels anonymes par
 * minute (un compteur par IP et par appel, remis à zéro chaque minute) ; au-delà, la Gateway répond 429.
 * Les compteurs sont en mémoire : une seule instance de Gateway tourne (docker compose).
 */
@Component
public class PublicPaymentAccess {

    private static final String PAYMENTS_PATH = "/api/acquirer/payments";
    /** Un seul segment après /payments : un identifiant, jamais /capture ni /cancel. */
    private static final Pattern PAYMENT_STATUS_PATH = Pattern.compile("^/api/acquirer/payments/[A-Za-z0-9-]{1,64}$");
    private static final Duration WINDOW = Duration.ofMinutes(1);
    /** Au-delà, les fenêtres terminées sont retirées, pour que la mémoire ne grossisse pas sans fin. */
    private static final int CLEANUP_THRESHOLD = 10_000;

    private final int maxPaymentsPerMinute;
    private final int maxStatusChecksPerMinute;
    private final Clock clock;
    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    @Autowired
    public PublicPaymentAccess(
            @Value("${cartati.public-payments.max-payments-per-minute:20}") int maxPaymentsPerMinute,
            @Value("${cartati.public-payments.max-status-checks-per-minute:120}") int maxStatusChecksPerMinute) {
        this(maxPaymentsPerMinute, maxStatusChecksPerMinute, Clock.systemUTC());
    }

    public PublicPaymentAccess(int maxPaymentsPerMinute, int maxStatusChecksPerMinute, Clock clock) {
        if (maxPaymentsPerMinute < 1 || maxStatusChecksPerMinute < 1) {
            throw new IllegalArgumentException("cartati.public-payments : les limites doivent être >= 1");
        }
        this.maxPaymentsPerMinute = maxPaymentsPerMinute;
        this.maxStatusChecksPerMinute = maxStatusChecksPerMinute;
        this.clock = clock;
    }

    /** Vrai pour les deux seuls appels de paiement ouverts sans token. */
    public boolean isPublic(HttpMethod method, String path) {
        if (HttpMethod.POST.equals(method)) {
            return PAYMENTS_PATH.equals(path);
        }
        if (HttpMethod.GET.equals(method)) {
            return PAYMENT_STATUS_PATH.matcher(path).matches();
        }
        return false;
    }

    /** Compte un appel anonyme de cette IP ; faux si sa limite de la minute est déjà atteinte. */
    public boolean tryAcquire(ServerHttpRequest request) {
        boolean payment = HttpMethod.POST.equals(request.getMethod());
        int limit = payment ? maxPaymentsPerMinute : maxStatusChecksPerMinute;
        String key = (payment ? "pay|" : "status|") + clientIp(request);
        long now = clock.millis();
        if (windows.size() > CLEANUP_THRESHOLD) {
            windows.values().removeIf(w -> now - w.start >= WINDOW.toMillis());
        }
        Window window = windows.compute(key, (k, w) ->
                w == null || now - w.start >= WINDOW.toMillis() ? new Window(now, 1) : new Window(w.start, w.count + 1));
        return window.count <= limit;
    }

    /** Secondes avant la prochaine fenêtre : valeur du header Retry-After. */
    public long retryAfterSeconds() {
        return WINDOW.toSeconds();
    }

    /**
     * L'IP du client. Caddy est devant la Gateway : il ne fait pas confiance au X-Forwarded-For envoyé par le
     * client et y écrit l'IP qu'il voit. On prend la dernière valeur : c'est celle du proxy le plus proche, et
     * des valeurs placées avant (inventées par le client) ne changent pas le compteur.
     */
    static String clientIp(ServerHttpRequest request) {
        List<String> forwarded = request.getHeaders().get("X-Forwarded-For");
        if (forwarded != null && !forwarded.isEmpty()) {
            String last = forwarded.get(forwarded.size() - 1);
            String[] parts = last.split(",");
            String ip = parts[parts.length - 1].trim();
            if (!ip.isEmpty()) {
                return ip;
            }
        }
        InetSocketAddress remote = request.getRemoteAddress();
        return remote == null || remote.getAddress() == null ? "unknown" : remote.getAddress().getHostAddress();
    }

    private record Window(long start, int count) {
    }
}
