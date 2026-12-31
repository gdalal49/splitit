package app.expenses.collaboration.groups;

import java.util.UUID;

import app.expenses.identity.CurrentAccount;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class GuestClaimsController {
    private final GuestClaims claims;

    GuestClaimsController(GuestClaims claims) {
        this.claims = claims;
    }

    @PostMapping("/groups/{groupId}/guests/{guestId}/claim-links")
    @ResponseStatus(HttpStatus.CREATED)
    GuestClaims.Issued issue(@CurrentAccount UUID actor, @PathVariable UUID groupId, @PathVariable UUID guestId,
            @Valid @RequestBody EmailTarget target) {
        return claims.issue(actor, groupId, guestId, target.email());
    }

    @PostMapping("/guest-claims/preview")
    GuestClaims.Preview preview(@CurrentAccount UUID actor, @Valid @RequestBody Claim body) {
        return claims.preview(actor, body.token());
    }

    @PostMapping("/guest-claims/accept")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void accept(@CurrentAccount UUID actor, @Valid @RequestBody Claim body) {
        claims.respond(actor, body.token(), GroupInvitation.Status.ACCEPTED);
    }

    @PostMapping("/guest-claims/decline")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void decline(@CurrentAccount UUID actor, @Valid @RequestBody Claim body) {
        claims.respond(actor, body.token(), GroupInvitation.Status.DECLINED);
    }

    record EmailTarget(@NotBlank @Size(max = 320) @Email String email) {}
    record Claim(@NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{43}") String token) {}
}
