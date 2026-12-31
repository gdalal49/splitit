package app.expenses.identity;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class SessionController {
    private final AccountSessions sessions;
    private final SecurityContextLogoutHandler logout;

    SessionController(AccountSessions sessions, SecurityContextLogoutHandler logout) {
        this.sessions = sessions;
        this.logout = logout;
    }

    @GetMapping("/oauth2/authorization/google")
    void googleUnavailable(HttpServletResponse response) {
        IdentitySecurity.redirect(response, "/?signin=unavailable");
    }

    @GetMapping("/api/v1/session/csrf")
    CsrfResponse csrf(CsrfToken token) {
        return new CsrfResponse(token.getToken());
    }

    @PostMapping("/api/v1/session/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void signOut(HttpServletRequest request, HttpServletResponse response, Authentication authentication) {
        logout.logout(request, response, authentication);
    }

    @PostMapping("/api/v1/session/logout-all")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void signOutAll(@AuthenticationPrincipal AccountPrincipal principal, HttpServletRequest request,
            HttpServletResponse response, Authentication authentication) {
        sessions.revokeAll(principal);
        logout.logout(request, response, authentication);
    }

    record CsrfResponse(String token) {}
}
