package app.expenses.identity;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class PasswordAuthController {
    private final PasswordAuthService authService;
    private final Profiles profiles;
    private final SecurityContextRepository contextRepository;

    PasswordAuthController(PasswordAuthService authService, Profiles profiles,
            SecurityContextRepository contextRepository) {
        this.authService = authService;
        this.profiles = profiles;
        this.contextRepository = contextRepository;
    }

    @PostMapping("/auth/register")
    @ResponseStatus(HttpStatus.CREATED)
    Account.Profile register(@Valid @RequestBody RegisterRequest body,
            HttpServletRequest request, HttpServletResponse response) {
        AccountPrincipal principal = authService.register(body.displayName(), body.email(), body.password());
        establishSession(principal, request, response, true);
        return profiles.get(principal);
    }

    @PostMapping("/auth/login")
    Account.Profile login(@Valid @RequestBody LoginRequest body,
            HttpServletRequest request, HttpServletResponse response) {
        AccountPrincipal principal = authService.login(body.email(), body.password());
        establishSession(principal, request, response, true);
        return profiles.get(principal);
    }

    @PostMapping("/auth/verify-email/request")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void requestEmailVerification(@AuthenticationPrincipal AccountPrincipal principal) {
        authService.requestEmailVerification(principal);
    }

    @PostMapping("/auth/verify-email/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void confirmEmailVerification(@Valid @RequestBody TokenRequest body) {
        authService.confirmEmailVerification(body.token());
    }

    @PostMapping("/auth/password-reset/request")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void requestPasswordReset(@Valid @RequestBody EmailRequest body) {
        authService.requestPasswordReset(body.email());
    }

    @PostMapping("/auth/password-reset/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void confirmPasswordReset(@Valid @RequestBody ResetPasswordRequest body) {
        authService.confirmPasswordReset(body.token(), body.password());
    }

    @GetMapping("/me/auth-methods")
    PasswordAuthService.AuthMethods authMethods(@AuthenticationPrincipal AccountPrincipal principal) {
        return authService.authMethods(principal);
    }

    @PostMapping("/me/password")
    PasswordAuthService.AuthMethods setOrChangePassword(
            @AuthenticationPrincipal AccountPrincipal principal,
            @Valid @RequestBody SetPasswordRequest body,
            HttpServletRequest request, HttpServletResponse response) {
        HttpSession session = request.getSession(false);
        String sessionId = session != null ? session.getId() : null;
        var result = authService.setOrChangePassword(
                principal, body.email(), body.currentPassword(), body.newPassword(), sessionId);
        establishSession(result.updatedPrincipal(), request, response, false);
        return result.methods();
    }

    @PostMapping("/me/google-link/start")
    GoogleLinkStart startGoogleLink(@AuthenticationPrincipal AccountPrincipal principal,
            HttpServletRequest request) {
        HttpSession session = request.getSession(true);
        session.setAttribute(IdentitySecurity.LINK_GOOGLE_ACCOUNT_ATTR, principal.accountId());
        session.setAttribute(IdentitySecurity.LINK_GOOGLE_STARTED_AT_ATTR, System.currentTimeMillis());
        return new GoogleLinkStart("/oauth2/authorization/google");
    }

    private void establishSession(AccountPrincipal principal, HttpServletRequest request,
            HttpServletResponse response, boolean rotateSessionId) {
        if (rotateSessionId) {
            if (request.getSession(false) != null) {
                request.changeSessionId();
            } else {
                request.getSession(true);
            }
        }
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of()));
        SecurityContextHolder.setContext(context);
        contextRepository.saveContext(context, request, response);
        if (request.getAttribute(CsrfToken.class.getName()) instanceof CsrfToken token) {
            token.getToken();
        }
    }

    record RegisterRequest(
            @NotBlank @Size(max = 100) String displayName,
            @NotBlank @Email @Size(max = 320) String email,
            @NotBlank @Size(min = 8, max = 128) String password) {}

    record LoginRequest(
            @NotBlank @Email @Size(max = 320) String email,
            @NotBlank @Size(min = 1, max = 128) String password) {}

    record EmailRequest(@NotBlank @Email @Size(max = 320) String email) {}

    record TokenRequest(@NotBlank @Size(min = 43, max = 43) String token) {}

    record ResetPasswordRequest(
            @NotBlank @Size(min = 43, max = 43) String token,
            @NotBlank @Size(min = 8, max = 128) String password) {}

    record SetPasswordRequest(
            @Email @Size(max = 320) String email,
            @Size(max = 128) String currentPassword,
            @NotBlank @Size(min = 8, max = 128) String newPassword) {}

    record GoogleLinkStart(String authorizationUrl) {}
}
