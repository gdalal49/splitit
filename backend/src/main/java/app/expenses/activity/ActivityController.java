package app.expenses.activity;

import app.expenses.identity.CurrentAccount;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestController
@RequestMapping("/api/v1")
class ActivityController {
    private final ActivityFeed feed;
    private final NotificationSettings settings;

    ActivityController(ActivityFeed feed, NotificationSettings settings) {
        this.feed = feed;
        this.settings = settings;
    }

    @GetMapping("/activity")
    ActivityFeed.ActivityPage activity(@CurrentAccount UUID account, @RequestParam(required = false) String cursor) {
        return feed.activity(account, cursor);
    }

    @GetMapping("/notifications")
    ActivityFeed.NotificationPage notifications(@CurrentAccount UUID account, @RequestParam(required = false) String cursor) {
        return feed.notifications(account, cursor);
    }

    @PutMapping("/notifications/{notificationId}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void read(@CurrentAccount UUID account, @PathVariable UUID notificationId) {
        feed.read(account, notificationId);
    }

    @GetMapping("/notification-preferences")
    NotificationSettings.Settings settings(@CurrentAccount UUID account, HttpServletRequest request) {
        return settings.get(account, request.getSession(false).getId());
    }

    @PutMapping("/notification-preferences")
    NotificationSettings.Settings preferences(@CurrentAccount UUID account, HttpServletRequest request,
            @Valid @RequestBody NotificationSettings.Preferences body) {
        return settings.update(account, request.getSession(false).getId(), body);
    }

    @PutMapping("/push-subscription")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void subscribe(@CurrentAccount UUID account, HttpServletRequest request, @Valid @RequestBody Subscription body) {
        settings.subscribe(account, request.getSession(false).getId(), body.endpoint());
    }

    @DeleteMapping("/push-subscription")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void unsubscribe(@CurrentAccount UUID account, HttpServletRequest request) {
        settings.unsubscribe(account, request.getSession(false).getId());
    }

    record Subscription(@NotBlank @Size(max = 2048) String endpoint) {}
}

final class ActivityProblem extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    ActivityProblem(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    ProblemDetail body() {
        var problem = ProblemDetail.forStatusAndDetail(status, getMessage());
        problem.setType(URI.create("urn:expense-sharing:problem:" + code));
        return problem;
    }
}

@RestControllerAdvice(assignableTypes = ActivityController.class)
class ActivityErrors {
    @ExceptionHandler(ActivityProblem.class)
    ProblemDetail activity(ActivityProblem error) {
        return error.body();
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ProblemDetail invalidInput() {
        return new ActivityProblem(HttpStatus.BAD_REQUEST, "invalid-notification-settings",
                "Invalid notification settings.").body();
    }
}
