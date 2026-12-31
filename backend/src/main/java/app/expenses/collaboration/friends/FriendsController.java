package app.expenses.collaboration.friends;

import java.util.UUID;
import java.util.List;

import app.expenses.identity.AccountDirectory;
import app.expenses.identity.CurrentAccount;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class FriendsController {
    private final FriendRequests requests;
    private final AccountDirectory directory;

    FriendsController(FriendRequests requests, AccountDirectory directory) {
        this.requests = requests;
        this.directory = directory;
    }

    @PostMapping("/discovery")
    LookupResult find(@CurrentAccount UUID actor, @Valid @RequestBody Lookup body) {
        var value = body.value().strip();
        var match = switch (body.by()) {
            case USERNAME -> directory.byExactUsername(value);
            case EMAIL -> directory.uniqueVerifiedEmailOwner(value).map(id -> directory.people(List.of(id)).get(id));
        };
        return new LookupResult(match.filter(person -> !person.id().equals(actor)).orElse(null));
    }

    @GetMapping("/friends")
    FriendRequests.Relationships list(@CurrentAccount UUID actor) {
        return requests.list(actor);
    }

    @PostMapping("/friend-requests")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void send(@CurrentAccount UUID actor, @Valid @RequestBody Recipient body) {
        requests.send(actor, body.accountId());
    }

    @PostMapping("/friend-requests/{requestId}/accept")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void accept(@CurrentAccount UUID actor, @PathVariable UUID requestId) {
        requests.respond(actor, requestId, FriendRequest.Status.ACCEPTED);
    }

    @PostMapping("/friend-requests/{requestId}/decline")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void decline(@CurrentAccount UUID actor, @PathVariable UUID requestId) {
        requests.respond(actor, requestId, FriendRequest.Status.DECLINED);
    }

    @DeleteMapping("/friends/{friendId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void unfriend(@CurrentAccount UUID actor, @PathVariable UUID friendId) {
        requests.unfriend(actor, friendId);
    }

    record Recipient(@NotNull UUID accountId) {}
    record Lookup(@NotNull LookupBy by, @NotBlank @Size(max = 320) String value) {}
    record LookupResult(AccountDirectory.Person match) {}
    enum LookupBy { EMAIL, USERNAME }
}
