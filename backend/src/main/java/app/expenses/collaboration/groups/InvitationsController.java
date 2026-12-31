package app.expenses.collaboration.groups;

import java.util.List;
import java.util.UUID;

import app.expenses.identity.CurrentAccount;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class InvitationsController {
    private final Invitations invitations;

    InvitationsController(Invitations invitations) {
        this.invitations = invitations;
    }

    @PostMapping("/groups/{groupId}/invitations")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void invite(@CurrentAccount UUID actor, @PathVariable UUID groupId, @Valid @RequestBody Recipient body) {
        invitations.invite(actor, groupId, body.accountId());
    }

    @GetMapping("/groups/{groupId}/invitations")
    List<Invitations.Sent> sent(@CurrentAccount UUID actor, @PathVariable UUID groupId) {
        return invitations.sent(actor, groupId);
    }

    @GetMapping("/invitations")
    List<Invitations.Received> received(@CurrentAccount UUID actor) {
        return invitations.received(actor);
    }

    @PostMapping("/invitations/{invitationId}/accept")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void accept(@CurrentAccount UUID actor, @PathVariable UUID invitationId) {
        invitations.respond(actor, invitationId, GroupInvitation.Status.ACCEPTED);
    }

    @PostMapping("/invitations/{invitationId}/decline")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void decline(@CurrentAccount UUID actor, @PathVariable UUID invitationId) {
        invitations.respond(actor, invitationId, GroupInvitation.Status.DECLINED);
    }

    @PostMapping("/groups/{groupId}/invitations/{invitationId}/revoke")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void revoke(@CurrentAccount UUID actor, @PathVariable UUID groupId, @PathVariable UUID invitationId) {
        invitations.revoke(actor, groupId, invitationId);
    }

    record Recipient(@NotNull UUID accountId) {}
}
