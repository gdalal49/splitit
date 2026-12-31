package app.expenses.identity;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

class RateLimitFilter extends OncePerRequestFilter {
    private static final int MAX_BUCKETS = 20_000;
    private static final long WINDOW_MS = Duration.ofMinutes(1).toMillis();

    private final Clock clock;
    private final JsonMapper json;
    private final boolean enabled;
    private final ConcurrentHashMap<String, Bucket> buckets = new ConcurrentHashMap<>();
    private final AtomicLong lastSweep;

    RateLimitFilter(Clock clock, JsonMapper json, boolean enabled) {
        this.clock = clock;
        this.json = json;
        this.enabled = enabled;
        this.lastSweep = new AtomicLong(clock.millis());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!enabled) {
            chain.doFilter(request, response);
            return;
        }
        Rule rule = "GET".equals(request.getMethod())
                ? (request.getServletPath().endsWith("/expenses/export.csv") ? new Rule("csv-export", 15) : null)
                : ("POST".equals(request.getMethod()) ? matchRule(request.getServletPath()) : null);
        if (rule == null) {
            chain.doFilter(request, response);
            return;
        }
        long now = clock.millis();
        maybeSweep(now);
        String key = rule.name() + ":" + clientKey(request);
        if (buckets.size() >= MAX_BUCKETS && !buckets.containsKey(key)) {
            writeLimited(response, 60);
            return;
        }
        Bucket bucket = buckets.compute(key, (ignored, existing) -> {
            if (existing == null || now - existing.windowStart >= WINDOW_MS) {
                return new Bucket(now, new AtomicInteger(1));
            }
            existing.count.incrementAndGet();
            return existing;
        });
        if (bucket.count.get() > rule.limit()) {
            long retrySeconds = Math.max(1, (bucket.windowStart + WINDOW_MS - now + 999) / 1000);
            writeLimited(response, retrySeconds);
            return;
        }
        chain.doFilter(request, response);
    }

    private void maybeSweep(long now) {
        long previous = lastSweep.get();
        if (now - previous < WINDOW_MS || !lastSweep.compareAndSet(previous, now)) {
            return;
        }
        buckets.entrySet().removeIf(entry -> now - entry.getValue().windowStart >= WINDOW_MS);
    }

    private static Rule matchRule(String path) {
        return switch (path) {
            case "/api/v1/auth/login" -> new Rule("auth-login", 20);
            case "/api/v1/auth/register" -> new Rule("auth-register", 10);
            case "/api/v1/auth/verify-email/request" -> new Rule("verify-email-request", 5);
            case "/api/v1/auth/verify-email/confirm" -> new Rule("verify-email-confirm", 10);
            case "/api/v1/auth/password-reset/request" -> new Rule("password-reset-request", 5);
            case "/api/v1/auth/password-reset/confirm" -> new Rule("password-reset-confirm", 10);
            case "/api/v1/me/password" -> new Rule("me-password", 10);
            case "/api/v1/me/google-link/start" -> new Rule("me-google-link", 10);
            case "/api/v1/abuse-reports" -> new Rule("abuse-report", 5);
            case "/api/v1/discovery" -> new Rule("discovery", 30);
            case "/api/v1/guest-settlements/preview", "/api/v1/guest-settlements/decision" -> new Rule("guest-settlement", 30);
            default -> {
                if (path.endsWith("/exchange-quotes")
                        && (path.startsWith("/api/v1/groups/") || path.startsWith("/api/v1/friends/"))) {
                    yield new Rule("exchange-quote", 30);
                }
                yield null;
            }
        };
    }

    private static String clientKey(HttpServletRequest request) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AccountPrincipal principal) {
            return "acct:" + principal.accountId();
        }
        return "ip:" + (request.getRemoteAddr() == null ? "unknown" : request.getRemoteAddr());
    }

    private void writeLimited(HttpServletResponse response, long retrySeconds) throws IOException {
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setHeader("Retry-After", Long.toString(retrySeconds));
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        var problem = new IdentityProblem(HttpStatus.TOO_MANY_REQUESTS, "rate-limited",
                "Too many requests. Wait a moment and try again.");
        json.writeValue(response.getOutputStream(), problem.body());
    }

    private record Rule(String name, int limit) {}
    private record Bucket(long windowStart, AtomicInteger count) {}
}
