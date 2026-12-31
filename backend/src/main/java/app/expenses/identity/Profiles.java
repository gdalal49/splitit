package app.expenses.identity;

import java.time.ZoneId;
import java.util.Currency;
import java.util.Set;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class Profiles {
    private static final Set<String> TIME_ZONES = ZoneId.getAvailableZoneIds();
    private final AccountRepository accounts;

    Profiles(AccountRepository accounts) {
        this.accounts = accounts;
    }

    @Transactional(readOnly = true)
    public Account.Profile get(AccountPrincipal principal) {
        return accounts.findById(principal.accountId()).orElseThrow(IdentityProblem::signInRequired).profile();
    }

    @Transactional
    public Account.Profile update(AccountPrincipal principal, ProfileUpdate update) {
        Account account = accounts.findForUpdate(principal.accountId()).orElseThrow(IdentityProblem::signInRequired);
        if (account.sessionRevision != principal.revision()) {
            throw IdentityProblem.signInRequired();
        }

        if (update.displayName() != null) {
            if (update.displayName().isBlank()) {
                throw invalid("Enter a display name.");
            }
            account.displayName = update.displayName().strip();
        }
        if (update.username() != null) {
            account.username = unsetIfEmpty(update.username());
        }
        if (update.defaultCurrency() != null) {
            account.defaultCurrency = unsetIfEmpty(update.defaultCurrency());
            if (account.defaultCurrency != null) {
                try {
                    Currency.getInstance(account.defaultCurrency);
                } catch (IllegalArgumentException error) {
                    throw invalid("Enter a valid ISO currency code.");
                }
            }
        }
        if (update.timeZone() != null) {
            account.timeZone = unsetIfEmpty(update.timeZone());
            if (account.timeZone != null && !TIME_ZONES.contains(account.timeZone)) {
                throw invalid("Enter a valid IANA time zone, such as Asia/Kolkata.");
            }
        }

        try {
            accounts.flush();
        } catch (DataIntegrityViolationException error) {
            if (error.getCause() instanceof ConstraintViolationException constraint
                    && "accounts_username_lower_key".equals(constraint.getConstraintName())) {
                throw new IdentityProblem(HttpStatus.CONFLICT, "username-taken", "That username is already in use.");
            }
            throw error;
        }
        return account.profile();
    }

    private static IdentityProblem invalid(String detail) {
        return new IdentityProblem(HttpStatus.BAD_REQUEST, "invalid-profile", detail);
    }

    private static String unsetIfEmpty(String value) {
        return value.isEmpty() ? null : value;
    }
}
