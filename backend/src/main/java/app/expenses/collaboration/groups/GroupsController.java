package app.expenses.collaboration.groups;

import java.util.List;
import java.util.UUID;

import app.expenses.identity.CurrentAccount;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/groups")
class GroupsController {
    private final Groups groups;
    private final GroupLifecycle lifecycle;

    GroupsController(Groups groups, GroupLifecycle lifecycle) {
        this.groups = groups;
        this.lifecycle = lifecycle;
    }

    @GetMapping
    List<Groups.ListEntry> list(@CurrentAccount UUID actor) {
        return groups.list(actor);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Groups.Summary create(@CurrentAccount UUID actor, @Valid @RequestBody Create body) {
        return groups.create(actor, body.name(), body.baseCurrency());
    }

    @GetMapping("/{groupId}")
    Groups.Detail detail(@CurrentAccount UUID actor, @PathVariable UUID groupId) {
        return groups.detail(actor, groupId);
    }

    @PutMapping("/{groupId}/participants/{participantId}/role")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void role(@CurrentAccount UUID actor, @PathVariable UUID groupId, @PathVariable UUID participantId,
            @Valid @RequestBody RoleChange body) {
        groups.role(actor, groupId, participantId, body.role());
    }

    @PostMapping("/{groupId}/guests")
    @ResponseStatus(HttpStatus.CREATED)
    Groups.Participant addGuest(@CurrentAccount UUID actor, @PathVariable UUID groupId, @Valid @RequestBody Guest body) {
        return groups.addGuest(actor, groupId, body.displayName());
    }

    @GetMapping("/{groupId}/eligibility")
    GroupLifecycle.Eligibility eligibility(@CurrentAccount UUID actor, @PathVariable UUID groupId) {
        return lifecycle.eligibility(groupId, actor);
    }

    @PostMapping("/{groupId}/leave")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void leave(@CurrentAccount UUID actor, @PathVariable UUID groupId) { lifecycle.leave(groupId, actor); }

    @PostMapping("/{groupId}/participants/{participantId}/remove")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@CurrentAccount UUID actor, @PathVariable UUID groupId, @PathVariable UUID participantId) {
        lifecycle.remove(groupId, actor, participantId);
    }

    @PutMapping("/{groupId}/archive")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void archive(@CurrentAccount UUID actor, @PathVariable UUID groupId, @Valid @RequestBody Archive body) {
        lifecycle.archive(groupId, actor, body.archived());
    }

    record Create(@NotBlank @Size(max = 100) String name, @NotNull @Pattern(regexp = "[A-Z]{3}") String baseCurrency) {}
    record RoleChange(@NotNull GroupParticipant.Role role) {}
    record Guest(@NotBlank @Size(max = 100) String displayName) {}
    record Archive(@NotNull Boolean archived) {}
}
