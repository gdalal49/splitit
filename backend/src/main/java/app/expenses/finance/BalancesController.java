package app.expenses.finance;

import java.util.UUID;

import app.expenses.identity.CurrentAccount;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class BalancesController {
    private final Balances balances;

    BalancesController(Balances balances) { this.balances = balances; }

    @GetMapping("/groups/{groupId}/balances")
    Balances.View group(@CurrentAccount UUID actor, @PathVariable UUID groupId) { return balances.view(actor, groupId, true); }

    @GetMapping("/direct-contexts/{friendId}/balances")
    Balances.View direct(@CurrentAccount UUID actor, @PathVariable UUID friendId) { return balances.view(actor, friendId, false); }

    @PutMapping("/groups/{groupId}/simplification")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void mode(@CurrentAccount UUID actor, @PathVariable UUID groupId, @Valid @RequestBody Simplification value) {
        balances.mode(actor, groupId, value.enabled());
    }

    record Simplification(@NotNull Boolean enabled) {}
}
