package app.expenses.identity;

import java.time.Clock;
import java.time.Duration;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class AccountSessions {
    static final Duration ABSOLUTE_LIFETIME = Duration.ofDays(30);

    private final AccountRepository accounts;
    private final JdbcClient jdbc;
    private final Clock clock;

    AccountSessions(AccountRepository accounts, JdbcClient jdbc, Clock clock) {
        this.accounts = accounts;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    boolean isActive(AccountPrincipal principal) {
        return clock.instant().isBefore(principal.signedInAt().plus(ABSOLUTE_LIFETIME))
                && accounts.findSessionRevision(principal.accountId()).orElse(-1L) == principal.revision();
    }

    @Transactional
    public void revokeAll(AccountPrincipal principal) {
        Account account = accounts.findForUpdate(principal.accountId()).orElseThrow(IdentityProblem::signInRequired);
        if (account.sessionRevision != principal.revision()) {
            throw IdentityProblem.signInRequired();
        }
        account.sessionRevision++;
        jdbc.sql("delete from spring_session where principal_name = :principal")
                .param("principal", principal.getName()).update();
    }
}
