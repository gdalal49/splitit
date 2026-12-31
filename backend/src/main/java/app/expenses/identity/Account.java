package app.expenses.identity;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "accounts")
class Account {
    @Id
    UUID id;
    String displayName;
    String username;
    String defaultCurrency;
    String timeZone;
    long sessionRevision;
    boolean platformAdmin;
    Instant suspendedAt;
    String suspendedReason;

    @Version
    Long version;

    protected Account() {}

    Account(String displayName) {
        this.id = UUID.randomUUID();
        this.displayName = displayName;
    }

    Profile profile() {
        return new Profile(id, displayName, username, defaultCurrency, timeZone);
    }

    record Profile(UUID id, String displayName, String username, String defaultCurrency, String timeZone) {}
}
