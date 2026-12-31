package app.expenses.identity;

import java.time.Clock;
import java.util.Locale;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class PasswordAuthService {
    private final AccountRepository accounts;
    private final JdbcClient jdbc;
    private final PasswordEncoder passwordEncoder;
    private final AuthTokenService tokens;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final String dummyHash;

    PasswordAuthService(AccountRepository accounts, JdbcClient jdbc, PasswordEncoder passwordEncoder,
            AuthTokenService tokens, TransactionTemplate transactions, Clock clock) {
        this.accounts = accounts;
        this.jdbc = jdbc;
        this.passwordEncoder = passwordEncoder;
        this.tokens = tokens;
        this.transactions = transactions;
        this.clock = clock;
        this.dummyHash = passwordEncoder.encode("dummy-timing-equalizer-password");
    }

    public AccountPrincipal register(String displayName, String email, String password) {
        String cleanEmail = email.strip();
        String lookupEmail = cleanEmail.toLowerCase(Locale.ROOT);
        String cleanName = displayName.strip();
        // Hash outside the DB transaction and advisory lock so BCrypt CPU work never holds a pool connection.
        String hash = passwordEncoder.encode(password);

        RegisterOutcome outcome = transactions.execute(status -> {
            jdbc.sql("select pg_advisory_xact_lock(hashtextextended('identity:password:' || :email, 0))")
                    .param("email", lookupEmail)
                    .query((row, index) -> true).single();
            boolean exists = jdbc.sql("""
                    select exists (select from password_credentials where lower(email collate "C") = lower(cast(:email as text) collate "C"))
                    """).param("email", cleanEmail).query(Boolean.class).single();
            if (exists) {
                throw new IdentityProblem(HttpStatus.CONFLICT, "email-taken", "An account with this email already exists.");
            }

            Account account = accounts.saveAndFlush(new Account(cleanName));
            jdbc.sql("""
                    insert into password_credentials (account_id, email, password_hash, email_verified)
                    values (:accountId, :email, :hash, false)
                    """).param("accountId", account.id).param("email", cleanEmail).param("hash", hash).update();
            AuthTokenService.IssuedEmail verification = tokens.issue(
                    account.id, AuthTokenService.PURPOSE_VERIFY_EMAIL, cleanEmail, cleanName,
                    AuthTokenService.VERIFY_EMAIL_TTL);
            return new RegisterOutcome(new AccountPrincipal(account.id, account.sessionRevision, clock.instant()),
                    verification);
        });
        if (outcome != null) {
            tokens.deliverQuietly(outcome.verification());
            return outcome.principal();
        }
        throw new IllegalStateException("Registration transaction returned no result");
    }

    public AccountPrincipal login(String email, String password) {
        String cleanEmail = email.strip();
        // Fetch credential row outside BCrypt verification so HikariCP connections are released immediately.
        var record = transactions.execute(status -> jdbc.sql("""
                select a.id, a.session_revision, c.password_hash, (a.suspended_at is not null) as suspended
                from password_credentials c
                join accounts a on a.id = c.account_id
                where lower(c.email collate "C") = lower(cast(:email as text) collate "C")
                """).param("email", cleanEmail).query(CredentialRow.class).optional());
        if (record == null || record.isEmpty()) {
            passwordEncoder.matches(password, dummyHash);
            throw invalidCredentials();
        }
        var row = record.get();
        if (!passwordEncoder.matches(password, row.passwordHash())) {
            throw invalidCredentials();
        }
        if (row.suspended()) {
            throw new IdentityProblem(HttpStatus.FORBIDDEN, "account-suspended",
                    "This account has been suspended.");
        }
        return new AccountPrincipal(row.id(), row.sessionRevision(), clock.instant());
    }

    public void requestEmailVerification(AccountPrincipal principal) {
        AuthTokenService.IssuedEmail email = transactions.execute(status -> {
            Account account = accounts.findById(principal.accountId()).orElseThrow(IdentityProblem::signInRequired);
            var credential = jdbc.sql("""
                    select email, email_verified from password_credentials where account_id = :id
                    """).param("id", account.id)
                    .query((row, idx) -> new EmailStatus(row.getString("email"), row.getBoolean("email_verified")))
                    .optional()
                    .orElseThrow(() -> new IdentityProblem(HttpStatus.BAD_REQUEST, "no-password-email",
                            "Add an email and password first to verify an email address."));
            if (credential.verified()) {
                return null;
            }
            return tokens.issue(account.id, AuthTokenService.PURPOSE_VERIFY_EMAIL, credential.email(),
                    account.displayName, AuthTokenService.VERIFY_EMAIL_TTL);
        });
        if (email != null) {
            tokens.deliverQuietly(email);
        }
    }

    public void confirmEmailVerification(String token) {
        transactions.executeWithoutResult(status -> {
            AuthTokenService.ConsumedToken consumed = tokens.consume(token, AuthTokenService.PURPOSE_VERIFY_EMAIL);
            int updated = jdbc.sql("""
                    update password_credentials
                    set email_verified = true
                    where account_id = :accountId
                      and lower(email collate "C") = lower(cast(:email as text) collate "C")
                    """).param("accountId", consumed.accountId()).param("email", consumed.email()).update();
            if (updated == 0) {
                throw new IdentityProblem(HttpStatus.BAD_REQUEST, "invalid-token",
                        "This link is invalid or has expired. Request a new one.");
            }
        });
    }

    public void requestPasswordReset(String email) {
        String cleanEmail = email.strip();
        AuthTokenService.IssuedEmail issued = transactions.execute(status -> {
            var row = jdbc.sql("""
                    select a.id, a.display_name, c.email
                    from password_credentials c
                    join accounts a on a.id = c.account_id
                    where lower(c.email collate "C") = lower(cast(:email as text) collate "C")
                    """).param("email", cleanEmail)
                    .query((rs, idx) -> new ResetTarget(rs.getObject("id", UUID.class),
                            rs.getString("display_name"), rs.getString("email")))
                    .optional();
            if (row.isEmpty()) {
                return null;
            }
            ResetTarget target = row.get();
            return tokens.issue(target.accountId(), AuthTokenService.PURPOSE_PASSWORD_RESET,
                    target.email(), target.displayName(), AuthTokenService.PASSWORD_RESET_TTL);
        });
        if (issued != null) {
            tokens.deliverQuietly(issued);
        }
    }

    public void confirmPasswordReset(String token, String newPassword) {
        // Hash before entering DB transaction so HikariCP connection is never held during BCrypt.
        String newHash = passwordEncoder.encode(newPassword);
        transactions.executeWithoutResult(status -> {
            AuthTokenService.ConsumedToken consumed = tokens.consume(token, AuthTokenService.PURPOSE_PASSWORD_RESET);
            Account account = accounts.findForUpdate(consumed.accountId())
                    .orElseThrow(() -> new IdentityProblem(HttpStatus.BAD_REQUEST, "invalid-token",
                            "This link is invalid or has expired. Request a new one."));
            int updated = jdbc.sql("""
                    update password_credentials
                    set password_hash = :hash
                    where account_id = :accountId
                    """).param("hash", newHash).param("accountId", account.id).update();
            if (updated == 0) {
                throw new IdentityProblem(HttpStatus.BAD_REQUEST, "invalid-token",
                        "This link is invalid or has expired. Request a new one.");
            }
            // Invalidate all existing sessions across all devices after a password reset.
            account.sessionRevision++;
            jdbc.sql("delete from spring_session where principal_name = :principal")
                    .param("principal", account.id.toString()).update();
        });
    }

    public AuthMethods authMethods(AccountPrincipal principal) {
        return transactions.execute(status -> {
            var pw = jdbc.sql("""
                    select email, email_verified from password_credentials where account_id = :id
                    """).param("id", principal.accountId())
                    .query((row, idx) -> new EmailStatus(row.getString("email"), row.getBoolean("email_verified")))
                    .optional();
            var google = jdbc.sql("""
                    select verified_email from provider_identities
                    where account_id = :id and provider = 'google'
                    """).param("id", principal.accountId())
                    .query((row, idx) -> new GoogleRow(row.getString("verified_email")))
                    .optional();
            return new AuthMethods(
                    pw.isPresent(),
                    pw.map(EmailStatus::email).orElse(null),
                    pw.map(EmailStatus::verified).orElse(false),
                    google.isPresent(),
                    google.map(GoogleRow::verifiedEmail).orElse(null));
        });
    }

    public PasswordUpdateResult setOrChangePassword(AccountPrincipal principal, String email,
            String currentPassword, String newPassword, String currentSessionId) {
        // Fetch current password state outside BCrypt verification.
        var existing = transactions.execute(status -> jdbc.sql("""
                select password_hash from password_credentials where account_id = :id
                """).param("id", principal.accountId()).query(String.class).optional());

        if (existing != null && existing.isPresent()) {
            if (currentPassword == null || currentPassword.isEmpty()
                    || !passwordEncoder.matches(currentPassword, existing.get())) {
                throw new IdentityProblem(HttpStatus.UNAUTHORIZED, "invalid-credentials",
                        "Current password is incorrect.");
            }
        }

        String newHash = passwordEncoder.encode(newPassword);

        PasswordUpdateOutcome outcome = transactions.execute(status -> {
            Account account = accounts.findForUpdate(principal.accountId())
                    .orElseThrow(IdentityProblem::signInRequired);
            if (account.sessionRevision != principal.revision()) {
                throw IdentityProblem.signInRequired();
            }

            boolean alreadyHasPassword = jdbc.sql("""
                    select exists (select from password_credentials where account_id = :id)
                    """).param("id", account.id).query(Boolean.class).single();

            AuthTokenService.IssuedEmail verification = null;
            if (alreadyHasPassword) {
                jdbc.sql("update password_credentials set password_hash = :hash where account_id = :id")
                        .param("hash", newHash).param("id", account.id).update();
            } else {
                String googleVerifiedEmail = jdbc.sql("""
                        select verified_email from provider_identities
                        where account_id = :id and provider = 'google'
                        """).param("id", account.id)
                        .query((row, idx) -> new GoogleRow(row.getString("verified_email")))
                        .optional().map(GoogleRow::verifiedEmail).orElse(null);

                String targetEmail = (email != null && !email.isBlank()) ? email.strip() : googleVerifiedEmail;
                if (targetEmail == null || targetEmail.isBlank()) {
                    throw new IdentityProblem(HttpStatus.BAD_REQUEST, "invalid-profile",
                            "Enter a valid email address.");
                }
                String lookupEmail = targetEmail.toLowerCase(Locale.ROOT);
                jdbc.sql("select pg_advisory_xact_lock(hashtextextended('identity:password:' || :email, 0))")
                        .param("email", lookupEmail)
                        .query((row, index) -> true).single();
                boolean taken = jdbc.sql("""
                        select exists (select from password_credentials
                            where lower(email collate "C") = lower(cast(:email as text) collate "C"))
                        """).param("email", targetEmail).query(Boolean.class).single();
                if (taken) {
                    throw new IdentityProblem(HttpStatus.CONFLICT, "email-taken",
                            "An account with this email already exists.");
                }

                // Mark verified immediately only when it matches this same account's Google-verified email.
                boolean verifiedByGoogle = AuthTokenService.emailsMatch(targetEmail, googleVerifiedEmail);
                jdbc.sql("""
                        insert into password_credentials (account_id, email, password_hash, email_verified)
                        values (:accountId, :email, :hash, :verified)
                        """).param("accountId", account.id).param("email", targetEmail)
                        .param("hash", newHash).param("verified", verifiedByGoogle).update();
                if (!verifiedByGoogle) {
                    verification = tokens.issue(account.id, AuthTokenService.PURPOSE_VERIFY_EMAIL,
                            targetEmail, account.displayName, AuthTokenService.VERIFY_EMAIL_TTL);
                }
            }

            // Bump session revision and revoke other devices while keeping the caller's session alive.
            account.sessionRevision++;
            if (currentSessionId != null && !currentSessionId.isBlank()) {
                jdbc.sql("""
                        delete from spring_session
                        where principal_name = :principal and session_id <> :sessionId
                        """).param("principal", account.id.toString()).param("sessionId", currentSessionId).update();
            } else {
                jdbc.sql("delete from spring_session where principal_name = :principal")
                        .param("principal", account.id.toString()).update();
            }
            return new PasswordUpdateOutcome(
                    new AccountPrincipal(account.id, account.sessionRevision, principal.signedInAt()),
                    verification);
        });

        if (outcome != null && outcome.verification() != null) {
            tokens.deliverQuietly(outcome.verification());
        }
        return new PasswordUpdateResult(outcome.principal(), authMethods(outcome.principal()));
    }

    private static IdentityProblem invalidCredentials() {
        return new IdentityProblem(HttpStatus.UNAUTHORIZED, "invalid-credentials", "Invalid email or password.");
    }

    record AuthMethods(boolean hasPassword, String email, boolean emailVerified,
            boolean googleLinked, String googleEmail) {}

    record PasswordUpdateResult(AccountPrincipal updatedPrincipal, AuthMethods methods) {}

    private record RegisterOutcome(AccountPrincipal principal, AuthTokenService.IssuedEmail verification) {}
    private record PasswordUpdateOutcome(AccountPrincipal principal, AuthTokenService.IssuedEmail verification) {}
    private record CredentialRow(UUID id, long sessionRevision, String passwordHash, boolean suspended) {}
    private record EmailStatus(String email, boolean verified) {}
    private record GoogleRow(String verifiedEmail) {}
    private record ResetTarget(UUID accountId, String displayName, String email) {}
}
