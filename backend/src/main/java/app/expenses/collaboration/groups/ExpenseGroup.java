package app.expenses.collaboration.groups;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

@Entity
@Table(name = "expense_groups")
class ExpenseGroup {
    @Id
    UUID id;
    String name;
    String baseCurrency;
    UUID createdBy;
    boolean simplified = true;
    long modeVersion;
    Instant archivedAt;
    @Version
    Long version;

    protected ExpenseGroup() {}

    ExpenseGroup(String name, String baseCurrency, UUID creator) {
        id = UUID.randomUUID();
        this.name = name;
        this.baseCurrency = baseCurrency;
        createdBy = creator;
    }
}
