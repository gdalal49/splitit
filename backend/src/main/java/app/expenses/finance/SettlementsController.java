package app.expenses.finance;

import java.util.List;
import java.util.UUID;

import app.expenses.identity.CurrentAccount;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping({"/api/v1/groups/{groupId}/settlements", "/api/v1/direct-contexts/{friendId}/settlements"})
class SettlementsController {
    private final Settlements service;

    SettlementsController(Settlements service) { this.service = service; }

    @GetMapping
    List<Settlements.View> list(@CurrentAccount UUID actor, @PathVariable(required = false) UUID groupId,
            @PathVariable(required = false) UUID friendId) {
        return service.list(actor, context(groupId, friendId), groupId != null);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Settlements.View record(@CurrentAccount UUID actor, @PathVariable(required = false) UUID groupId,
            @PathVariable(required = false) UUID friendId, @RequestHeader("Idempotency-Key") UUID key,
            @Valid @RequestBody Settlements.Report body) {
        return service.record(actor, context(groupId, friendId), groupId != null, key, body);
    }

    @PostMapping("/{settlementId}/decision")
    Settlements.View decide(@CurrentAccount UUID actor, @PathVariable(required = false) UUID groupId,
            @PathVariable(required = false) UUID friendId, @PathVariable UUID settlementId, @Valid @RequestBody PaymentDecision body) {
        return service.decide(actor, context(groupId, friendId), groupId != null, settlementId, body.decision());
    }

    @PostMapping("/{settlementId}/reversals")
    @ResponseStatus(HttpStatus.CREATED)
    Settlements.View requestReversal(@CurrentAccount UUID actor, @PathVariable(required = false) UUID groupId,
            @PathVariable(required = false) UUID friendId, @PathVariable UUID settlementId, @RequestHeader("Idempotency-Key") UUID key) {
        return service.requestReversal(actor, context(groupId, friendId), groupId != null, settlementId, key);
    }

    @PostMapping("/{settlementId}/reversals/{reversalId}/decision")
    Settlements.View decideReversal(@CurrentAccount UUID actor, @PathVariable(required = false) UUID groupId,
            @PathVariable(required = false) UUID friendId, @PathVariable UUID settlementId, @PathVariable UUID reversalId,
            @Valid @RequestBody ReversalDecision body) {
        return service.decideReversal(actor, context(groupId, friendId), groupId != null, settlementId, reversalId, body.decision());
    }

    private static UUID context(UUID group, UUID friend) { return group == null ? friend : group; }

    record PaymentDecision(@NotNull Settlements.Decision decision) {}
    record ReversalDecision(@NotNull Settlements.Approval decision) {}
}

@RestController
@RequestMapping("/api/v1")
class GuestSettlementsController {
    private final Settlements service;

    GuestSettlementsController(Settlements service) { this.service = service; }

    @PostMapping("/groups/{groupId}/settlements/{settlementId}/guest-links")
    @ResponseStatus(HttpStatus.CREATED)
    Settlements.IssuedLink issue(@CurrentAccount UUID actor, @PathVariable UUID groupId, @PathVariable UUID settlementId) {
        return service.issueLink(actor, groupId, settlementId, null);
    }

    @PostMapping("/groups/{groupId}/settlements/{settlementId}/reversals/{reversalId}/guest-links")
    @ResponseStatus(HttpStatus.CREATED)
    Settlements.IssuedLink reversal(@CurrentAccount UUID actor, @PathVariable UUID groupId, @PathVariable UUID settlementId,
            @PathVariable UUID reversalId) {
        return service.issueLink(actor, groupId, settlementId, reversalId);
    }

    @PostMapping("/guest-settlements/preview")
    Settlements.GuestPreview preview(@Valid @RequestBody Token body) { return service.preview(body.token()); }

    @PostMapping("/guest-settlements/decision")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void decide(@Valid @RequestBody GuestDecision body) { service.guestDecide(body.token(), body.accept()); }

    record Token(@NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{43}") String token) {}
    record GuestDecision(@NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{43}") String token, @NotNull Boolean accept) {}
}
