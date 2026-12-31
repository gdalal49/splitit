package app.expenses.identity;

import java.io.IOException;
import java.time.Clock;
import java.util.List;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.client.web.OAuth2LoginAuthenticationFilter;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.session.web.http.DefaultCookieSerializer;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
class IdentitySecurity {
    static final String LINK_GOOGLE_ACCOUNT_ATTR = "splitit.linkGoogleAccountId";
    static final String LINK_GOOGLE_STARTED_AT_ATTR = "splitit.linkGoogleStartedAt";
    private static final long LINK_GOOGLE_TTL_MS = 10 * 60 * 1000L;

    @Bean
    Clock identityClock() {
        return Clock.systemUTC();
    }

    @Bean
    DefaultCookieSerializer sessionCookie(@Value("${app.session.cookie-secure:true}") boolean secureCookie) {
        DefaultCookieSerializer cookie = new DefaultCookieSerializer();
        cookie.setCookieName("SESSION");
        cookie.setCookiePath("/");
        cookie.setUseHttpOnlyCookie(true);
        cookie.setUseSecureCookie(secureCookie);
        cookie.setSameSite("Lax");
        cookie.setCookieMaxAge(Math.toIntExact(AccountSessions.ABSOLUTE_LIFETIME.toSeconds()));
        return cookie;
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Bean
    SecurityContextRepository securityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    SecurityContextLogoutHandler identityLogout() {
        return new SecurityContextLogoutHandler();
    }

    @Bean
    SecurityFilterChain identityFilterChain(HttpSecurity http, GoogleAccounts googleAccounts,
            AccountSessions sessions, SecurityContextLogoutHandler logout,
            SecurityContextRepository contextRepository,
            ObjectProvider<ClientRegistrationRepository> registrations, JsonMapper json, Clock clock,
            @Value("${springdoc.api-docs.enabled:false}") boolean apiDocsEnabled,
            @Value("${app.rate-limit.enabled:true}") boolean rateLimitEnabled) throws Exception {
        // These endpoints require a high-entropy guest token in a JSON body and do not use a session.
        RequestMatcher guestSettlement = request -> "POST".equals(request.getMethod()) && switch (request.getServletPath()) {
            case "/api/v1/guest-settlements/preview", "/api/v1/guest-settlements/decision" -> true;
            default -> false;
        };
        http.csrf(csrf -> csrf.ignoringRequestMatchers(guestSettlement))
                .headers(headers -> headers
                        .referrerPolicy(referrer -> referrer
                                .policy(org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
                        .contentSecurityPolicy(csp -> csp.policyDirectives(
                                "default-src 'self'; img-src 'self' data:; style-src 'self' 'unsafe-inline'; "
                                        + "font-src 'self' data:; connect-src 'self'; worker-src 'self'; "
                                        + "frame-ancestors 'none'; base-uri 'self'; form-action 'self' https://accounts.google.com")))
                .authorizeHttpRequests(auth -> {
                    auth.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                            .requestMatchers(guestSettlement).permitAll()
                            .requestMatchers(HttpMethod.GET, "/api/v1/session/csrf").permitAll()
                            .requestMatchers(HttpMethod.POST,
                                    "/api/v1/auth/register",
                                    "/api/v1/auth/login",
                                    "/api/v1/auth/verify-email/confirm",
                                    "/api/v1/auth/password-reset/request",
                                    "/api/v1/auth/password-reset/confirm").permitAll()
                            .requestMatchers("/actuator/health", "/oauth2/authorization/google", "/login/oauth2/code/google").permitAll();
                    if (apiDocsEnabled) {
                        auth.requestMatchers("/openapi.yaml", "/swagger-ui.html", "/swagger-ui/**", "/v3/api-docs/**").permitAll();
                    } else {
                        auth.requestMatchers("/openapi.yaml", "/swagger-ui.html", "/swagger-ui/**", "/v3/api-docs/**").denyAll();
                    }
                    auth.anyRequest().authenticated();
                })
                .requestCache(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .securityContext(sc -> sc.securityContextRepository(contextRepository))
                .sessionManagement(session -> session.sessionFixation(fixation -> fixation.changeSessionId()))
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, error) -> writeProblem(response, json,
                                IdentityProblem.signInRequired()))
                        .accessDeniedHandler((request, response, error) -> {
                            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
                            boolean publicAuth = request.getServletPath().startsWith("/api/v1/auth/");
                            IdentityProblem problem;
                            if (error instanceof CsrfException && (publicAuth
                                    || (auth != null && auth.getPrincipal() instanceof AccountPrincipal))) {
                                problem = new IdentityProblem(HttpStatus.FORBIDDEN, "csrf-required",
                                        "Refresh the session and try again.");
                            } else if (auth != null && auth.getPrincipal() instanceof AccountPrincipal) {
                                problem = new IdentityProblem(HttpStatus.FORBIDDEN, "forbidden",
                                        "This resource is unavailable.");
                            } else {
                                problem = IdentityProblem.signInRequired();
                            }
                            writeProblem(response, json, problem);
                        }))
                .addFilterAfter(new SessionLifetimeFilter(sessions, logout), SecurityContextHolderFilter.class)
                .addFilterAfter(new RateLimitFilter(clock, json, rateLimitEnabled), SessionLifetimeFilter.class);

        ClientRegistrationRepository registration = registrations.getIfAvailable();
        if (registration != null) {
            OidcUserService oidc = new OidcUserService();
            oidc.setRetrieveUserInfo(request -> false);
            http.oauth2Login(oauth -> oauth
                    .clientRegistrationRepository(registration)
                    .authorizedClientRepository(new SignInOnlyAuthorizedClients())
                    .userInfoEndpoint(info -> info.oidcUserService(oidc))
                    .successHandler((request, response, auth) -> {
                        // Store the rotated token before the browser starts parallel reads on the new session.
                        if (request.getAttribute(CsrfToken.class.getName()) instanceof CsrfToken token) {
                            token.getToken();
                        }
                        boolean linked = Boolean.TRUE.equals(request.getAttribute("splitit.googleLinkCompleted"));
                        redirect(response, linked ? "/profile?link=google-linked" : "/");
                    })
                    .failureHandler((request, response, error) -> {
                        String code = error instanceof org.springframework.security.oauth2.core.OAuth2AuthenticationException oauthError
                                ? oauthError.getError().getErrorCode() : null;
                        if ("google_already_linked".equals(code)) {
                            redirect(response, "/profile?link=already-linked");
                        } else if ("google_slot_taken".equals(code)) {
                            redirect(response, "/profile?link=slot-taken");
                        } else if ("account_suspended".equals(code)) {
                            redirect(response, "/?signin=suspended");
                        } else if (Boolean.TRUE.equals(request.getAttribute("splitit.googleLinkAttempt"))) {
                            redirect(response, "/profile?link=failed");
                        } else {
                            redirect(response, "/?signin=failed");
                        }
                    })
                    .withObjectPostProcessor(new ObjectPostProcessor<OAuth2LoginAuthenticationFilter>() {
                        @Override
                        public <O extends OAuth2LoginAuthenticationFilter> O postProcess(O filter) {
                            filter.setAuthenticationResultConverter(login -> {
                                var attrs = org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
                                java.util.UUID linkTarget = null;
                                if (attrs instanceof org.springframework.web.context.request.ServletRequestAttributes sra) {
                                    HttpServletRequest req = sra.getRequest();
                                    var session = req.getSession(false);
                                    if (session != null && session.getAttribute(LINK_GOOGLE_ACCOUNT_ATTR) instanceof java.util.UUID targetId) {
                                        Object startedObj = session.getAttribute(LINK_GOOGLE_STARTED_AT_ATTR);
                                        session.removeAttribute(LINK_GOOGLE_ACCOUNT_ATTR);
                                        session.removeAttribute(LINK_GOOGLE_STARTED_AT_ATTR);
                                        if (startedObj instanceof Long startedAt
                                                && System.currentTimeMillis() - startedAt <= LINK_GOOGLE_TTL_MS) {
                                            linkTarget = targetId;
                                            req.setAttribute("splitit.googleLinkAttempt", Boolean.TRUE);
                                        }
                                    }
                                    if (linkTarget != null) {
                                        AccountPrincipal linked = googleAccounts.linkAccount((OidcUser) login.getPrincipal(), linkTarget);
                                        req.setAttribute("splitit.googleLinkCompleted", Boolean.TRUE);
                                        return new OAuth2AuthenticationToken(linked, List.of(), "google");
                                    }
                                }
                                AccountPrincipal principal = googleAccounts.signIn((OidcUser) login.getPrincipal());
                                return new OAuth2AuthenticationToken(principal, List.of(), "google");
                            });
                            return filter;
                        }
                    }));
        }
        return http.build();
    }

    static void redirect(HttpServletResponse response, String path) {
        response.setStatus(HttpStatus.SEE_OTHER.value());
        response.setHeader("Location", path);
    }

    private static void writeProblem(HttpServletResponse response, JsonMapper json, IdentityProblem problem)
            throws IOException {
        var body = problem.body();
        response.setStatus(body.getStatus());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        json.writeValue(response.getOutputStream(), body);
    }

    private static final class SessionLifetimeFilter extends OncePerRequestFilter {
        private final AccountSessions sessions;
        private final SecurityContextLogoutHandler logout;

        private SessionLifetimeFilter(AccountSessions sessions, SecurityContextLogoutHandler logout) {
            this.sessions = sessions;
            this.logout = logout;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.getPrincipal() instanceof AccountPrincipal principal && !sessions.isActive(principal)) {
                logout.logout(request, response, auth);
            }
            chain.doFilter(request, response);
        }
    }

    // Google credentials are needed for the authorization-code exchange only.
    private static final class SignInOnlyAuthorizedClients implements OAuth2AuthorizedClientRepository {
        @Override
        public <T extends OAuth2AuthorizedClient> T loadAuthorizedClient(String id, Authentication principal,
                HttpServletRequest request) {
            return null;
        }

        @Override
        public void saveAuthorizedClient(OAuth2AuthorizedClient client, Authentication principal,
                HttpServletRequest request, HttpServletResponse response) {}

        @Override
        public void removeAuthorizedClient(String id, Authentication principal,
                HttpServletRequest request, HttpServletResponse response) {}
    }
}
