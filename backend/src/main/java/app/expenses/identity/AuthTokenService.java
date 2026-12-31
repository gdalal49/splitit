package app.expenses.identity;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Locale;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class AuthTokenService {
    static final String PURPOSE_VERIFY_EMAIL = "EMAIL_VERIFICATION";
    static final String PURPOSE_PASSWORD_RESET = "PASSWORD_RESET";
    static final Duration VERIFY_EMAIL_TTL = Duration.ofHours(24);
    static final Duration PASSWORD_RESET_TTL = Duration.ofMinutes(30);

    private static final Logger log = LoggerFactory.getLogger(AuthTokenService.class);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient jdbc;
    private final EmailSender emailSender;
    private final Clock clock;
    private final URI publicBaseUrl;

    AuthTokenService(JdbcClient jdbc, EmailSender emailSender, Clock clock,
            @Value("${app.public-base-url:http://localhost:5173}") String publicBaseUrl) {
        this.jdbc = jdbc;
        this.emailSender = emailSender;
        this.clock = clock;
        URI parsed = URI.create(publicBaseUrl.strip());
        if (parsed.getScheme() == null || parsed.getHost() == null
                || parsed.getQuery() != null || parsed.getFragment() != null) {
            throw new IllegalStateException("Configure a valid PUBLIC_BASE_URL without query or fragment");
        }
        String normalized = parsed.toString().replaceAll("/+$", "");
        this.publicBaseUrl = URI.create(normalized);
    }

    @Transactional
    public IssuedEmail issue(UUID accountId, String purpose, String email, String displayName, Duration ttl) {
        String cleanEmail = email.strip();
        Instant now = clock.instant();
        Instant expiresAt = now.plus(ttl);
        // Invalidate any prior unconsumed tokens for the same account and purpose.
        jdbc.sql("""
                update auth_tokens
                set consumed_at = :now
                where account_id = :accountId and purpose = :purpose and consumed_at is null
                """)
                .param("now", Timestamp.from(now))
                .param("accountId", accountId)
                .param("purpose", purpose)
                .update();

        String rawToken = generateToken();
        jdbc.sql("""
                insert into auth_tokens (id, account_id, purpose, email, token_hash, expires_at, created_at)
                values (:id, :accountId, :purpose, :email, :hash, :expiresAt, :createdAt)
                """)
                .param("id", UUID.randomUUID())
                .param("accountId", accountId)
                .param("purpose", purpose)
                .param("email", cleanEmail)
                .param("hash", sha256(rawToken))
                .param("expiresAt", Timestamp.from(expiresAt))
                .param("createdAt", Timestamp.from(now))
                .update();

        String path = PURPOSE_VERIFY_EMAIL.equals(purpose) ? "/verify-email" : "/reset-password";
        String link = publicBaseUrl + path + "#token=" + rawToken;
        return new IssuedEmail(purpose, cleanEmail, displayName, link);
    }

    public void deliverQuietly(IssuedEmail email) {
        try {
            if (PURPOSE_VERIFY_EMAIL.equals(email.purpose())) {
                emailSender.sendEmailVerification(email.toEmail(), email.displayName(), email.link());
            } else {
                emailSender.sendPasswordReset(email.toEmail(), email.displayName(), email.link());
            }
        } catch (RuntimeException error) {
            log.warn("Failed to deliver {} email: {}", email.purpose(), error.getClass().getSimpleName());
        }
    }

    public ConsumedToken consume(String rawToken, String expectedPurpose) {
        if (rawToken == null || !rawToken.matches("^[A-Za-z0-9_-]{43}$")) {
            throw invalidToken();
        }
        Instant now = clock.instant();
        var consumed = jdbc.sql("""
                update auth_tokens
                set consumed_at = :now
                where token_hash = :hash
                  and purpose = :purpose
                  and consumed_at is null
                  and expires_at > :now
                returning account_id, email
                """)
                .param("now", Timestamp.from(now))
                .param("hash", sha256(rawToken))
                .param("purpose", expectedPurpose)
                .query((row, idx) -> new ConsumedToken(row.getObject("account_id", UUID.class), row.getString("email")))
                .optional();
        return consumed.orElseThrow(AuthTokenService::invalidToken);
    }

    @Scheduled(cron = "${app.retention.auth-tokens-cron:0 23 3 * * *}")
    @Transactional
    public void cleanupExpired() {
        jdbc.sql("""
                delete from auth_tokens
                where expires_at < current_timestamp - interval '7 days'
                   or (consumed_at is not null and consumed_at < current_timestamp - interval '7 days')
                """).update();
    }

    static boolean emailsMatch(String left, String right) {
        return left != null && right != null
                && left.strip().toLowerCase(Locale.ROOT).equals(right.strip().toLowerCase(Locale.ROOT));
    }

    private static IdentityProblem invalidToken() {
        return new IdentityProblem(HttpStatus.BAD_REQUEST, "invalid-token",
                "This link is invalid or has expired. Request a new one.");
    }

    private static String generateToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static byte[] sha256(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-256 is unavailable", error);
        }
    }

    record IssuedEmail(String purpose, String toEmail, String displayName, String link) {}
    record ConsumedToken(UUID accountId, String email) {}
}
