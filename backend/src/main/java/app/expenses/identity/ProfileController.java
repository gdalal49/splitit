package app.expenses.identity;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestController
class ProfileController {
    private final Profiles profiles;

    ProfileController(Profiles profiles) {
        this.profiles = profiles;
    }

    @GetMapping("/api/v1/me")
    Account.Profile me(@AuthenticationPrincipal AccountPrincipal principal) {
        return profiles.get(principal);
    }

    @PatchMapping("/api/v1/me")
    Account.Profile edit(@AuthenticationPrincipal AccountPrincipal principal, @Valid @RequestBody ProfileUpdate update) {
        return profiles.update(principal, update);
    }
}

@RestControllerAdvice(assignableTypes = {
    ProfileController.class, SessionController.class, PasswordAuthController.class, PlatformAdminController.class
})
class IdentityErrors {
    @ExceptionHandler(IdentityProblem.class)
    ProblemDetail problem(IdentityProblem error) {
        return error.body();
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
    ProblemDetail badProfile(Exception error) {
        String detail = "Check the fields and try again.";
        if (error instanceof MethodArgumentNotValidException invalid && invalid.getFieldError() != null) {
            detail = switch (invalid.getFieldError().getField()) {
                case "username" -> "Use up to 32 letters, digits or underscores for the username.";
                case "displayName" -> "Use 1 to 100 characters for the display name.";
                case "defaultCurrency" -> "Use a three-letter uppercase currency code.";
                case "timeZone" -> "Use up to 80 characters for the time zone.";
                case "email" -> "Enter a valid email address.";
                case "password", "newPassword" -> "Use 8 to 128 characters for the password.";
                case "token" -> "This link is invalid or has expired. Request a new one.";
                default -> detail;
            };
        }
        return new IdentityProblem(HttpStatus.BAD_REQUEST, "invalid-profile", detail).body();
    }
}
