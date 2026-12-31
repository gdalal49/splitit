package app.expenses.expense;

import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.springframework.data.jpa.repository.JpaRepository;

@Entity
@Table(name = "expenses")
class Expense {
    @Id
    UUID id;
    UUID contextId;
    UUID createdBy;
    UUID currentRevisionId;
    boolean financiallyLocked;
    @Version
    Long version;

    protected Expense() {}

    Expense(UUID contextId, UUID createdBy) {
        id = UUID.randomUUID();
        this.contextId = contextId;
        this.createdBy = createdBy;
    }
}

interface ExpenseRepository extends JpaRepository<Expense, UUID> {
    Optional<Expense> findByContextIdAndId(UUID contextId, UUID id);
}
