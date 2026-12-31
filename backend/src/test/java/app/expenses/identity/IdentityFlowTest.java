package app.expenses.identity;

import static org.assertj.core.api.Assertions.assertThat;

import app.expenses.activity.NotificationWorker;
import app.expenses.activity.VapidPush;
import app.expenses.fx.ExchangeRateProvider;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class IdentityFlowTest extends IntegrationTestSupport {
    void concurrentFirstLoginsShareOneAccountAndStoreNoProviderTokens() throws Exception {
        try (var tasks = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = tasks.submit(() -> new Device().signIn("subject-concurrent", "same@example.test", true));
            var second = tasks.submit(() -> new Device().signIn("subject-concurrent", "same@example.test", true));
            String id = first.get().get("id").asText();
            assertThat(second.get().get("id").asText()).isEqualTo(id);
            assertThat(jdbc.sql("""
                    select count(*) from spring_session_attributes a
                    join spring_session s on a.session_primary_id = s.primary_id
                    where s.principal_name = :id and (
                        position(convert_to('fixture-token', 'UTF8') in a.attribute_bytes) > 0 or
                        position(convert_to('subject-concurrent', 'UTF8') in a.attribute_bytes) > 0)
                    """).param("id", id).query(Integer.class).single()).isZero();
        }
    }

    @Test
    void firstLoginUsesGoogleSubjectAndReturningLoginKeepsTheEditedProfile() throws Exception {
        Device first = new Device();
        assertThat(first.get(ME).statusCode()).isEqualTo(401);
        JsonNode initial = first.signIn("subject-profile", "before@example.test", true);
        String id = initial.get("id").asText();
        assertThat(initial.get("displayName").asText()).isEqualTo("Google Name");
        assertThat(initial.get("username").isNull()).isTrue();
        assertThat(initial.has("email")).isFalse();

        String form = """
                {"displayName":"Edited Name","username":"CasePreserved","defaultCurrency":"INR","timeZone":"Asia/Kolkata"}
                """;
        assertThat(first.patch(form, null).statusCode()).isEqualTo(403);
        assertThat(first.patch(form, "incorrect-token").statusCode()).isEqualTo(403);
        var saved = first.patch(form, first.csrf());
        assertThat(saved.statusCode()).isEqualTo(200);
        assertThat(saved.headers().firstValue("Cache-Control").orElseThrow()).contains("no-store");
        assertThat(json.readTree(saved.body()).get("username").asText()).isEqualTo("CasePreserved");

        Device returned = new Device();
        JsonNode returning = returned.signIn("subject-profile", "after@example.test", true);
        assertThat(returning.get("id").asText()).isEqualTo(id);
        assertThat(returning.get("displayName").asText()).isEqualTo("Edited Name");
        assertThat(returning.get("defaultCurrency").asText()).isEqualTo("INR");
        assertThat(returning.get("timeZone").asText()).isEqualTo("Asia/Kolkata");
        assertThat(jdbc.sql("select verified_email from provider_identities where subject = 'subject-profile'")
                .query(String.class).single()).isEqualTo("after@example.test");

        Device other = new Device();
        assertThat(other.signIn("subject-other", "after@example.test", false).get("id").asText()).isNotEqualTo(id);
        assertThat(other.patch("{\"username\":\"casepreserved\"}", other.csrf()).statusCode()).isEqualTo(409);
        assertThat(other.patch("{\"defaultCurrency\":\"ZZZ\"}", other.csrf()).statusCode()).isEqualTo(400);
        assertThat(other.patch("{\"timeZone\":\"Unrecognized/Zone\"}", other.csrf()).statusCode()).isEqualTo(400);
        assertThat(jdbc.sql("select count(*) from provider_identities where subject = 'subject-other' and verified_email is null")
                .query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void currentLogoutLeavesAnotherDeviceAndAllDeviceLogoutRevokesEveryAccountSession() throws Exception {
        Device first = new Device();
        Device second = new Device();
        Device unrelated = new Device();
        String id = first.signIn("subject-devices", "devices@example.test", true).get("id").asText();
        second.signIn("subject-devices", "devices@example.test", true);
        unrelated.signIn("subject-unrelated", "unrelated@example.test", true);

        String staleCookie = first.cookie;
        var revoked = first.send("POST", LOGOUT, null, first.csrf());
        assertThat(revoked.statusCode()).isEqualTo(204);
        assertThat(revoked.headers().firstValue("Set-Cookie").orElseThrow()).contains("Max-Age=0");
        first.cookie = staleCookie;
        assertThat(first.get(ME).statusCode()).isEqualTo(401);
        assertThat(second.get(ME).statusCode()).isEqualTo(200);

        first.signIn("subject-devices", "devices@example.test", true);
        assertThat(first.send("POST", LOGOUT + "-all", null, null).statusCode()).isEqualTo(403);
        assertThat(first.send("POST", LOGOUT + "-all", null, first.csrf()).statusCode()).isEqualTo(204);
        assertThat(first.get(ME).statusCode()).isEqualTo(401);
        assertThat(second.get(ME).statusCode()).isEqualTo(401);
        assertThat(unrelated.get(ME).statusCode()).isEqualTo(200);
        assertThat(jdbc.sql("select count(*) from spring_session where principal_name = :id")
                .param("id", id).query(Integer.class).single()).isZero();
        assertThat(first.signIn("subject-devices", "devices@example.test", true).get("id").asText()).isEqualTo(id);
    }

    @Test
    void enforcesIdleAndAbsoluteSessionLifetimes() throws Exception {
        Device idle = new Device();
        String id = idle.signIn("subject-idle", "idle@example.test", true).get("id").asText();
        assertThat(jdbc.sql("select max_inactive_interval from spring_session where principal_name = :id")
                .param("id", id).query(Integer.class).single()).isEqualTo((int) Duration.ofDays(7).getSeconds());
        jdbc.sql("update spring_session set last_access_time = 0, expiry_time = 0 where principal_name = :id")
                .param("id", id).update();
        assertThat(idle.get(ME).statusCode()).isEqualTo(401);

        Device active = new Device();
        Instant start = NOW.get();
        active.signIn("subject-active", "active@example.test", true);
        NOW.set(start.plus(Duration.ofDays(30)).minusMillis(1));
        assertThat(active.get(ME).statusCode()).isEqualTo(200);
        NOW.set(start.plus(Duration.ofDays(30)));
        assertThat(active.send("POST", LOGOUT, null, null).statusCode()).isEqualTo(401);
        assertThat(active.get(ME).statusCode()).isEqualTo(401);
    }

    @Test
    void callbackWithWrongStateDoesNotCreateAnAccount() throws Exception {
        Device device = new Device();
        var start = device.get(LOGIN);
        String code = PROVIDER.issueCode(start, "subject-invalid", "invalid@example.test", true);
        var rejected = device.get(CALLBACK + "?code=" + code + "&state=wrong");
        assertThat(rejected.headers().firstValue("Location").orElseThrow()).isEqualTo("/?signin=failed");
        assertThat(device.get(ME).statusCode()).isEqualTo(401);
        assertThat(jdbc.sql("select count(*) from provider_identities where subject = 'subject-invalid'")
                .query(Integer.class).single()).isZero();
    }

    @Test
    void parallelCsrfReadsOnAFreshLoginBothAuthorizeWrites() throws Exception {
        var first = new Device();
        first.signIn("csrf-parallel", "csrf-parallel@example.test", true);
        var second = new Device();
        second.cookie = first.cookie;
        try (var tasks = Executors.newVirtualThreadPerTaskExecutor()) {
            var firstToken = tasks.submit(first::csrf);
            var secondToken = tasks.submit(second::csrf);
            assertThat(first.patch("{\"defaultCurrency\":\"INR\"}", firstToken.get()).statusCode()).isEqualTo(200);
            assertThat(second.patch("{\"timeZone\":\"Asia/Kolkata\"}", secondToken.get()).statusCode()).isEqualTo(200);
        }
    }

    @Test
    void verifiesPasswordEmailResetsPasswordAndRevokesSessions() throws Exception {
        Device alice = new Device();
        var reg = alice.send("POST", "/api/v1/auth/register",
                "{\"displayName\":\"Alice Pw\",\"email\":\"alice.pw@example.test\",\"password\":\"StrongPass1!\"}",
                alice.csrf());
        assertThat(reg.statusCode()).isEqualTo(201);
        String aliceId = json.readTree(reg.body()).get("id").asText();

        String verifyLink = LAST_VERIFICATION_LINKS.get("alice.pw@example.test");
        assertThat(verifyLink).contains("/verify-email#token=");
        String verifyToken = verifyLink.substring(verifyLink.indexOf("#token=") + 7);

        // Before verification, email is not marked verified and discovery returns no match.
        var methodsBefore = json.readTree(alice.get("/api/v1/me/auth-methods").body());
        assertThat(methodsBefore.get("hasPassword").asBoolean()).isTrue();
        assertThat(methodsBefore.get("emailVerified").asBoolean()).isFalse();
        assertThat(methodsBefore.get("googleLinked").asBoolean()).isFalse();

        Device bob = new Device();
        bob.signIn("bob-verifier", "bob.verifier@example.test", true);
        var beforeLookup = bob.send("POST", "/api/v1/discovery",
                "{\"by\":\"EMAIL\",\"value\":\"alice.pw@example.test\"}", bob.csrf());
        assertThat(beforeLookup.statusCode()).isEqualTo(200);
        assertThat(json.readTree(beforeLookup.body()).get("match").isNull()).isTrue();

        // Confirm email verification token (single-use).
        Device unauth = new Device();
        assertThat(unauth.send("POST", "/api/v1/auth/verify-email/confirm",
                "{\"token\":\"" + verifyToken + "\"}", unauth.csrf()).statusCode()).isEqualTo(204);
        assertThat(unauth.send("POST", "/api/v1/auth/verify-email/confirm",
                "{\"token\":\"" + verifyToken + "\"}", unauth.csrf()).statusCode()).isEqualTo(400);

        // Verified email is now discoverable and reflected in auth methods.
        var methodsAfter = json.readTree(alice.get("/api/v1/me/auth-methods").body());
        assertThat(methodsAfter.get("emailVerified").asBoolean()).isTrue();
        var found = bob.send("POST", "/api/v1/discovery",
                "{\"by\":\"EMAIL\",\"value\":\"alice.pw@example.test\"}", bob.csrf());
        assertThat(found.statusCode()).isEqualTo(200);
        assertThat(json.readTree(found.body()).get("match").get("id").asText()).isEqualTo(aliceId);

        // Password reset for unknown email returns 204 without sending email.
        assertThat(unauth.send("POST", "/api/v1/auth/password-reset/request",
                "{\"email\":\"missing@example.test\"}", unauth.csrf()).statusCode()).isEqualTo(204);
        assertThat(LAST_RESET_LINKS).doesNotContainKey("missing@example.test");

        // Second device signed in before password reset.
        Device aliceSecond = new Device();
        assertThat(aliceSecond.send("POST", "/api/v1/auth/login",
                "{\"email\":\"alice.pw@example.test\",\"password\":\"StrongPass1!\"}", aliceSecond.csrf())
                .statusCode()).isEqualTo(200);

        assertThat(unauth.send("POST", "/api/v1/auth/password-reset/request",
                "{\"email\":\"alice.pw@example.test\"}", unauth.csrf()).statusCode()).isEqualTo(204);
        String resetLink = LAST_RESET_LINKS.get("alice.pw@example.test");
        assertThat(resetLink).contains("/reset-password#token=");
        String resetToken = resetLink.substring(resetLink.indexOf("#token=") + 7);

        assertThat(unauth.send("POST", "/api/v1/auth/password-reset/confirm",
                "{\"token\":\"" + resetToken + "\",\"password\":\"NewStrongPass2!\"}", unauth.csrf())
                .statusCode()).isEqualTo(204);
        // Token cannot be reused.
        assertThat(unauth.send("POST", "/api/v1/auth/password-reset/confirm",
                "{\"token\":\"" + resetToken + "\",\"password\":\"ThirdPass3!\"}", unauth.csrf())
                .statusCode()).isEqualTo(400);

        // Both prior sessions are revoked.
        assertThat(alice.get(ME).statusCode()).isEqualTo(401);
        assertThat(aliceSecond.get(ME).statusCode()).isEqualTo(401);

        // Old password fails; new password works.
        Device fresh = new Device();
        assertThat(fresh.send("POST", "/api/v1/auth/login",
                "{\"email\":\"alice.pw@example.test\",\"password\":\"StrongPass1!\"}", fresh.csrf())
                .statusCode()).isEqualTo(401);
        assertThat(fresh.send("POST", "/api/v1/auth/login",
                "{\"email\":\"alice.pw@example.test\",\"password\":\"NewStrongPass2!\"}", fresh.csrf())
                .statusCode()).isEqualTo(200);
    }

    @Test
    void supportsExplicitGoogleToPasswordAccountLinkingWithoutAutoMerge() throws Exception {
        // 1. Password account explicitly links Google while signed in.
        Device pwUser = new Device();
        var reg = pwUser.send("POST", "/api/v1/auth/register",
                "{\"displayName\":\"Link User\",\"email\":\"link.user@example.test\",\"password\":\"StrongPass1!\"}",
                pwUser.csrf());
        assertThat(reg.statusCode()).isEqualTo(201);
        String accountId = json.readTree(reg.body()).get("id").asText();

        var startLink = pwUser.send("POST", "/api/v1/me/google-link/start", null, pwUser.csrf());
        assertThat(startLink.statusCode()).isEqualTo(200);
        var authStart = pwUser.get(json.readTree(startLink.body()).get("authorizationUrl").asText());
        assertThat(authStart.statusCode()).isEqualTo(302);
        String state = URI.create(authStart.headers().firstValue("Location").orElseThrow()).getRawQuery()
                .replaceAll(".*state=([^&]+).*", "$1");
        String code = PROVIDER.issueCode(authStart, "subject-link-1", "link.user@example.test", true);
        var linkCallback = pwUser.get(CALLBACK + "?code=" + code + "&state=" + state);
        assertThat(linkCallback.statusCode()).isEqualTo(303);
        assertThat(linkCallback.headers().firstValue("Location").orElseThrow()).isEqualTo("/profile?link=google-linked");

        var methods = json.readTree(pwUser.get("/api/v1/me/auth-methods").body());
        assertThat(methods.get("hasPassword").asBoolean()).isTrue();
        assertThat(methods.get("googleLinked").asBoolean()).isTrue();

        // 2. A second password account cannot steal/auto-merge the already-linked Google subject.
        Device second = new Device();
        assertThat(second.send("POST", "/api/v1/auth/register",
                "{\"displayName\":\"Other User\",\"email\":\"other.link@example.test\",\"password\":\"StrongPass1!\"}",
                second.csrf()).statusCode()).isEqualTo(201);
        var secondStart = second.send("POST", "/api/v1/me/google-link/start", null, second.csrf());
        var secondAuth = second.get(json.readTree(secondStart.body()).get("authorizationUrl").asText());
        String secondState = URI.create(secondAuth.headers().firstValue("Location").orElseThrow()).getRawQuery()
                .replaceAll(".*state=([^&]+).*", "$1");
        String secondCode = PROVIDER.issueCode(secondAuth, "subject-link-1", "link.user@example.test", true);
        var conflictCallback = second.get(CALLBACK + "?code=" + secondCode + "&state=" + secondState);
        assertThat(conflictCallback.statusCode()).isEqualTo(303);
        assertThat(conflictCallback.headers().firstValue("Location").orElseThrow()).isEqualTo("/profile?link=already-linked");

        // Signing in with Google still resolves to the original linked account.
        Device googleLogin = new Device();
        assertThat(googleLogin.signIn("subject-link-1", "link.user@example.test", true).get("id").asText())
                .isEqualTo(accountId);

        // 3. Google-only user sets a password matching their verified Google email and changes it.
        Device googleOnly = new Device();
        googleOnly.signIn("subject-g-only", "gonly@example.test", true);
        Device googleOtherTab = new Device();
        googleOtherTab.signIn("subject-g-only", "gonly@example.test", true);

        var setPw = googleOnly.send("POST", "/api/v1/me/password",
                "{\"newPassword\":\"AddedPass1!\"}", googleOnly.csrf());
        assertThat(setPw.statusCode()).isEqualTo(200);
        var setMethods = json.readTree(setPw.body());
        assertThat(setMethods.get("hasPassword").asBoolean()).isTrue();
        assertThat(setMethods.get("email").asText()).isEqualTo("gonly@example.test");
        assertThat(setMethods.get("emailVerified").asBoolean()).isTrue();

        // Caller stays signed in; the other device session is revoked.
        assertThat(googleOnly.get(ME).statusCode()).isEqualTo(200);
        assertThat(googleOtherTab.get(ME).statusCode()).isEqualTo(401);

        // Wrong currentPassword rejected; right currentPassword updates cleanly.
        assertThat(googleOnly.send("POST", "/api/v1/me/password",
                "{\"currentPassword\":\"WrongPass!\",\"newPassword\":\"ChangedPass2!\"}", googleOnly.csrf())
                .statusCode()).isEqualTo(401);
        assertThat(googleOnly.send("POST", "/api/v1/me/password",
                "{\"currentPassword\":\"AddedPass1!\",\"newPassword\":\"ChangedPass2!\"}", googleOnly.csrf())
                .statusCode()).isEqualTo(200);
    }

    @Test
    void enforcesRestrictedPlatformAdminAbuseAndSuspensionWorkflows() throws Exception {
        Device admin = new Device();
        String adminId = admin.signIn("subject-plat-admin", "plat.admin@example.test", true).get("id").asText();
        jdbc.sql("update accounts set platform_admin = true where id = :id")
                .param("id", UUID.fromString(adminId)).update();

        Device target = new Device();
        var targetReg = target.send("POST", "/api/v1/auth/register",
                "{\"displayName\":\"Reported User\",\"email\":\"reported@example.test\",\"password\":\"StrongPass1!\"}",
                target.csrf());
        assertThat(targetReg.statusCode()).isEqualTo(201);
        String targetId = json.readTree(targetReg.body()).get("id").asText();

        // Regular user can file an abuse report, but cannot access admin endpoints.
        var reportRes = target.send("POST", "/api/v1/abuse-reports",
                "{\"targetAccountId\":\"" + adminId + "\",\"category\":\"SPAM\",\"summary\":\"Test report\"}",
                target.csrf());
        assertThat(reportRes.statusCode()).isEqualTo(201);
        String reportId = json.readTree(reportRes.body()).get("id").asText();
        assertThat(target.get("/api/v1/admin/abuse-reports").statusCode()).isEqualTo(403);
        assertThat(target.get("/api/v1/admin/audit").statusCode()).isEqualTo(403);

        // Admin cannot suspend self.
        assertThat(admin.send("POST", "/api/v1/admin/accounts/" + adminId + "/suspend",
                "{\"reason\":\"accidental\"}", admin.csrf()).statusCode()).isEqualTo(400);

        // Admin resolves report and suspends target; target session immediately fails and login is blocked.
        assertThat(admin.send("POST", "/api/v1/admin/abuse-reports/" + reportId + "/resolve",
                "{\"resolution\":\"DISMISSED\",\"note\":\"No issue\"}", admin.csrf()).statusCode()).isEqualTo(200);
        assertThat(admin.send("POST", "/api/v1/admin/accounts/" + targetId + "/suspend",
                "{\"reason\":\"Repeated abuse\"}", admin.csrf()).statusCode()).isEqualTo(200);
        assertThat(target.get(ME).statusCode()).isEqualTo(401);

        Device freshTarget = new Device();
        assertThat(freshTarget.send("POST", "/api/v1/auth/login",
                "{\"email\":\"reported@example.test\",\"password\":\"StrongPass1!\"}", freshTarget.csrf())
                .statusCode()).isEqualTo(403);

        // Restore restores access and audit log records all 3 actions.
        assertThat(admin.send("POST", "/api/v1/admin/accounts/" + targetId + "/restore",
                "{\"note\":\"Appeal approved\"}", admin.csrf()).statusCode()).isEqualTo(200);
        assertThat(freshTarget.send("POST", "/api/v1/auth/login",
                "{\"email\":\"reported@example.test\",\"password\":\"StrongPass1!\"}", freshTarget.csrf())
                .statusCode()).isEqualTo(200);

        var audit = json.readTree(admin.get("/api/v1/admin/audit").body());
        assertThat(audit.size()).isGreaterThanOrEqualTo(3);
    }
}
