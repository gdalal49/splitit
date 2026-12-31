package app.expenses.identity;

import java.time.Clock;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class GoogleAccounts {
    private final AccountRepository accounts;
    private final JdbcClient jdbc;
    private final Clock clock;

    GoogleAccounts(AccountRepository accounts, JdbcClient jdbc, Clock clock) {
        this.accounts = accounts;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional
    public AccountPrincipal signIn(OidcUser user) {
        String subject = user.getSubject();
        if (subject == null || subject.isBlank() || subject.length() > 255) {
            throw new OAuth2AuthenticationException("invalid_google_subject");
        }

        // Lock the provider identity even on its first login, when it has no database row yet.
        jdbc.sql("select pg_advisory_xact_lock(hashtextextended('identity:google:' || :subject, 0))")
                .param("subject", subject)
                .query((row, index) -> true).single();
        UUID accountId = jdbc.sql("select account_id from provider_identities where provider = 'google' and subject = :subject")
                .param("subject", subject).query(UUID.class).optional().orElse(null);
        String email = user.getEmail();
        String verifiedEmail = Boolean.TRUE.equals(user.getEmailVerified()) && email != null && email.length() <= 320
                ? email : null;

        Account account;
        if (accountId == null) {
            String name = user.getFullName();
            if (name == null || name.isBlank() || name.strip().length() > 100) {
                name = "New account";
            }
            account = accounts.saveAndFlush(new Account(name.strip()));
            jdbc.sql("""
                    insert into provider_identities (provider, subject, account_id, verified_email)
                    values ('google', :subject, :id, :email)
                    """).param("subject", subject).param("id", account.id).param("email", verifiedEmail).update();
        } else {
            account = accounts.findForUpdate(accountId).orElseThrow();
            if (account.suspendedAt != null) {
                throw new OAuth2AuthenticationException(new OAuth2Error("account_suspended"));
            }
            jdbc.sql("""
                    update provider_identities set verified_email = :email
                    where provider = 'google' and subject = :subject
                    """).param("email", verifiedEmail).param("subject", subject).update();
        }

        return new AccountPrincipal(account.id, account.sessionRevision, clock.instant());
    }

    @Transactional
    public AccountPrincipal linkAccount(OidcUser user, UUID targetAccountId) {
        String subject = user.getSubject();
        if (subject == null || subject.isBlank() || subject.length() > 255) {
            throw new OAuth2AuthenticationException("invalid_google_subject");
        }
        jdbc.sql("select pg_advisory_xact_lock(hashtextextended('identity:google:' || :subject, 0))")
                .param("subject", subject)
                .query((row, index) -> true).single();

        Account target = accounts.findForUpdate(targetAccountId)
                .orElseThrow(() -> new OAuth2AuthenticationException("account_unavailable"));
        String email = user.getEmail();
        String verifiedEmail = Boolean.TRUE.equals(user.getEmailVerified()) && email != null && email.length() <= 320
                ? email : null;

        UUID existingOwner = jdbc.sql("""
                select account_id from provider_identities
                where provider = 'google' and subject = :subject
                """).param("subject", subject).query(UUID.class).optional().orElse(null);
        if (existingOwner != null && !existingOwner.equals(target.id)) {
            throw new OAuth2AuthenticationException(new OAuth2Error("google_already_linked"));
        }

        if (existingOwner == null) {
            String existingSubject = jdbc.sql("""
                    select subject from provider_identities
                    where provider = 'google' and account_id = :accountId
                    """).param("accountId", target.id).query(String.class).optional().orElse(null);
            if (existingSubject != null) {
                throw new OAuth2AuthenticationException(new OAuth2Error("google_slot_taken"));
            }
            jdbc.sql("""
                    insert into provider_identities (provider, subject, account_id, verified_email)
                    values ('google', :subject, :id, :email)
                    """).param("subject", subject).param("id", target.id).param("email", verifiedEmail).update();
        } else {
            jdbc.sql("""
                    update provider_identities set verified_email = :email
                    where provider = 'google' and subject = :subject
                    """).param("email", verifiedEmail).param("subject", subject).update();
        }

        return new AccountPrincipal(target.id, target.sessionRevision, clock.instant());
    }
}
