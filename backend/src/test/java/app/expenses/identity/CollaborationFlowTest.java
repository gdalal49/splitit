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

class CollaborationFlowTest extends IntegrationTestSupport {
    @Test
    void exactLookupReturnsOnlyApprovedFieldsAndIgnoresUnverifiedOrAmbiguousEmail() throws Exception {
        var caller = new Device();
        var target = new Device();
        var unverified = new Device();
        caller.signIn("lookup-caller", "lookup-caller@example.test", true);
        String id = target.signIn("lookup-target", "lookup-target@example.test", true).get("id").asText();
        unverified.signIn("lookup-unverified", "lookup-unverified@example.test", false);
        assertThat(target.patch("{\"username\":\"ExactTraveler\"}", target.csrf()).statusCode()).isEqualTo(200);

        var username = lookup(caller, "USERNAME", "exacttraveler");
        assertThat(username.get("id").asText()).isEqualTo(id);
        assertThat(username.get("displayName").asText()).isEqualTo("Google Name");
        assertThat(username.get("username").asText()).isEqualTo("ExactTraveler");
        assertThat(username.size()).isEqualTo(3);
        assertThat(lookup(caller, "EMAIL", "LOOKUP-TARGET@example.test").get("id").asText()).isEqualTo(id);
        assertThat(lookup(caller, "USERNAME", "Exact").isNull()).isTrue();
        assertThat(lookup(caller, "EMAIL", "lookup-unverified@example.test").isNull()).isTrue();
        assertThat(lookup(caller, "EMAIL", "lookup-caller@example.test").isNull()).isTrue();
        unverified.signIn("lookup-duplicate", "lookup-target@example.test", true);
        assertThat(lookup(caller, "EMAIL", "lookup-target@example.test").isNull()).isTrue();
        assertThat(new Device().send("POST", "/api/v1/discovery", "{}", null).statusCode()).isEqualTo(401);
    }

    @Test
    void friendsOnlyAppearAfterTheRecipientAccepts() throws Exception {
        var sender = new Device();
        var recipient = new Device();
        var outsider = new Device();
        String senderId = sender.signIn("friends-sender", "friends-sender@example.test", true).get("id").asText();
        String recipientId = recipient.signIn("friends-recipient", "friends-recipient@example.test", true).get("id").asText();
        String outsiderId = outsider.signIn("friends-outsider", "friends-outsider@example.test", true).get("id").asText();
        String request = "{\"accountId\":\"" + recipientId + "\"}";
        assertThat(sender.send("POST", "/api/v1/friend-requests", request, null).statusCode()).isEqualTo(403);
        assertThat(write(sender, "POST", "/api/v1/friend-requests", request)).isEqualTo(204);
        assertThat(write(sender, "POST", "/api/v1/friend-requests", request)).isEqualTo(204);
        JsonNode pending = body(recipient, "/api/v1/friends");
        assertThat(pending.get("friends").size()).isZero();
        assertThat(pending.get("requests").size()).isEqualTo(1);
        String requestId = pending.get("requests").get(0).get("id").asText();
        String action = "/api/v1/friend-requests/" + requestId;
        assertThat(write(sender, "POST", action + "/accept", null)).isEqualTo(404);
        assertThat(write(outsider, "POST", action + "/accept", null)).isEqualTo(404);
        assertThat(write(recipient, "POST", action + "/accept", null)).isEqualTo(204);
        assertThat(body(recipient, "/api/v1/friends").get("friends").get(0).get("id").asText()).isEqualTo(senderId);
        assertThat(body(sender, "/api/v1/friends").get("friends").get(0).get("id").asText()).isEqualTo(recipientId);
        assertThat(write(recipient, "POST", action + "/decline", null)).isEqualTo(409);
        assertThat(write(sender, "POST", "/api/v1/friend-requests", target(outsiderId))).isEqualTo(204);
        String secondRequest = body(outsider, "/api/v1/friends").get("requests").get(0).get("id").asText();
        assertThat(write(outsider, "POST", "/api/v1/friend-requests/" + secondRequest + "/decline", null)).isEqualTo(204);
        assertThat(body(outsider, "/api/v1/friends").get("friends").isEmpty()).isTrue();
        assertThat(body(outsider, "/api/v1/friends").get("requests").isEmpty()).isTrue();
    }

    @Test
    void groupIsPrivateAndCreatorCannotDemoteTheLastAdmin() throws Exception {
        var creator = new Device();
        var outsider = new Device();
        creator.signIn("group-creator", "group-creator@example.test", true);
        outsider.signIn("group-outsider", "group-outsider@example.test", true);
        assertThat(write(creator, "POST", "/api/v1/groups", "{\"name\":\"Trip\",\"baseCurrency\":\"ZZZ\"}"))
                .isEqualTo(400);
        var creation = creator.send("POST", "/api/v1/groups", "{\"name\":\"Trip\",\"baseCurrency\":\"INR\"}", creator.csrf());
        assertThat(creation.statusCode()).isEqualTo(201);
        var group = json.readTree(creation.body());
        assertThat(group.get("role").asText()).isEqualTo("ADMIN");
        String path = "/api/v1/groups/" + group.get("id").asText();
        assertThat(outsider.get(path).statusCode()).isEqualTo(404);
        assertThat(body(outsider, "/api/v1/groups").isEmpty()).isTrue();
        String creatorMemberId = body(creator, path).get("participants").get(0).get("id").asText();
        assertThat(write(creator, "PUT", path + "/participants/" + creatorMemberId + "/role", "{\"role\":\"MEMBER\"}"))
                .isEqualTo(409);
        var entry = body(creator, "/api/v1/groups").get(0);
        assertThat(entry.get("memberCount").asLong()).isEqualTo(1);
        assertThat(entry.get("netAmountMinor").asText()).isEqualTo("0");
        assertThat(entry.get("settlementStatus").asText()).isEqualTo("SETTLED");
        assertThat(entry.has("hidden")).isFalse();
        assertThat(body(creator, path).get("group").get("baseCurrency").asText()).isEqualTo("INR");
        String otherGroup = "/api/v1/groups/" + createGroup(creator);
        assertThat(write(creator, "PUT", otherGroup + "/participants/" + creatorMemberId + "/role",
                "{\"role\":\"ADMIN\"}")).isEqualTo(404);
    }

    @Test
    void twoAccountsBecomeFriendsAndJoinAGroupWithExplicitAcceptance() throws Exception {
        var creator = new Device();
        var invitee = new Device();
        var outsider = new Device();
        creator.signIn("collaboration-creator", "collaboration-creator@example.test", true);
        String inviteeId = invitee.signIn("collaboration-invitee", "collaboration-invitee@example.test", true)
                .get("id").asText();
        String outsiderId = outsider.signIn("collaboration-outsider", "collaboration-outsider@example.test", true)
                .get("id").asText();
        assertThat(write(creator, "POST", "/api/v1/friend-requests", target(inviteeId))).isEqualTo(204);
        String request = body(invitee, "/api/v1/friends").get("requests").get(0).get("id").asText();
        assertThat(write(invitee, "POST", "/api/v1/friend-requests/" + request + "/accept", null)).isEqualTo(204);
        assertThat(body(creator, "/api/v1/friends").get("friends").get(0).get("id").asText()).isEqualTo(inviteeId);

        String groupId = createGroup(creator);
        String group = "/api/v1/groups/" + groupId;
        String invitations = group + "/invitations";
        String guest = "{\"displayName\":\"Guest traveler\"}";
        assertThat(write(outsider, "POST", invitations, target(inviteeId))).isEqualTo(404);
        assertThat(write(creator, "POST", invitations, target(inviteeId))).isEqualTo(204);
        String invitation = body(creator, invitations).get(0).get("id").asText();
        var preview = body(invitee, "/api/v1/invitations").get(0);
        assertThat(preview.get("id").asText()).isEqualTo(invitation);
        assertThat(preview.get("groupName").asText()).isEqualTo("Weekend trip");
        assertThat(preview.get("inviterName").asText()).isEqualTo("Google Name");
        assertThat(preview.size()).isEqualTo(3);
        assertThat(body(outsider, "/api/v1/invitations").isEmpty()).isTrue();
        assertThat(invitee.get(group).statusCode()).isEqualTo(404);
        assertThat(write(invitee, "POST", group + "/guests", guest)).isEqualTo(404);
        assertThat(write(creator, "POST", "/api/v1/invitations/" + invitation + "/accept", null)).isEqualTo(404);
        assertThat(write(outsider, "POST", "/api/v1/invitations/" + invitation + "/accept", null)).isEqualTo(404);
        assertThat(write(invitee, "POST", "/api/v1/invitations/" + invitation + "/accept", null)).isEqualTo(204);
        assertThat(write(invitee, "POST", "/api/v1/invitations/" + invitation + "/accept", null)).isEqualTo(204);
        var memberGroup = body(invitee, group);
        assertThat(memberGroup.get("group").get("role").asText()).isEqualTo("MEMBER");
        assertThat(memberGroup.get("participants").size()).isEqualTo(2);
        String creatorId = memberGroup.get("participants").valueStream()
                .filter(person -> "ADMIN".equals(person.get("role").asText())).findFirst().orElseThrow().get("id").asText();
        String memberId = memberGroup.get("participants").valueStream()
                .filter(person -> "MEMBER".equals(person.get("role").asText())).findFirst().orElseThrow().get("id").asText();
        String roles = group + "/participants/";
        assertThat(write(invitee, "PUT", roles + memberId + "/role", "{\"role\":\"ADMIN\"}")).isEqualTo(403);
        assertThat(write(invitee, "POST", group + "/guests", guest)).isEqualTo(201);
        assertThat(body(creator, group).get("participants").valueStream().anyMatch(person -> person.get("role").isNull())).isTrue();
        assertThat(body(invitee, "/api/v1/groups").get(0).get("memberCount").asLong()).isEqualTo(3);
        assertThat(body(creator, "/api/v1/groups").get(0).get("memberCount").asLong()).isEqualTo(3);

        assertThat(write(invitee, "POST", invitations, target(outsiderId))).isEqualTo(204);
        String secondInvite = body(creator, invitations).get(0).get("id").asText();
        String revoke = invitations + "/" + secondInvite + "/revoke";
        assertThat(write(invitee, "POST", revoke, null)).isEqualTo(403);
        assertThat(write(creator, "POST", revoke, null)).isEqualTo(204);
        assertThat(write(outsider, "POST", "/api/v1/invitations/" + secondInvite + "/accept", null)).isEqualTo(409);
        assertThat(write(invitee, "POST", invitations, target(outsiderId))).isEqualTo(204);
        String newInvite = body(creator, invitations).get(0).get("id").asText();
        assertThat(write(outsider, "POST", "/api/v1/invitations/" + newInvite + "/decline", null)).isEqualTo(204);
        assertThat(outsider.get(group).statusCode()).isEqualTo(404);

        assertThat(write(creator, "PUT", roles + memberId + "/role", "{\"role\":\"ADMIN\"}")).isEqualTo(204);
        try (var tasks = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = tasks.submit(() -> write(creator, "PUT", roles + creatorId + "/role", "{\"role\":\"MEMBER\"}"));
            var second = tasks.submit(() -> write(invitee, "PUT", roles + memberId + "/role", "{\"role\":\"MEMBER\"}"));
            assertThat(java.util.List.of(first.get(), second.get())).containsExactlyInAnyOrder(204, 409);
        }
    }

    @Test
    void guestClaimsRequireVerifiedOwnershipAndPreserveTheDesignatedParticipant() throws Exception {
        var admin = new Device();
        var claimant = new Device();
        var other = new Device();
        admin.signIn("claim-admin", "claim-admin@example.test", true);
        claimant.signIn("claim-recipient", "claim-recipient@example.test", true);
        other.signIn("claim-unverified", "claim-recipient@example.test", false);
        String group = "/api/v1/groups/" + createGroup(admin);
        String firstGuest = guest(admin, group, "Guest One");
        String duplicateGuest = guest(admin, group, "Guest Two");
        String email = "{\"email\":\"Claim-Recipient@example.test\"}";
        String firstLink = group + "/guests/" + firstGuest + "/claim-links";
        String secondLink = group + "/guests/" + duplicateGuest + "/claim-links";
        var issue = admin.send("POST", firstLink, email, admin.csrf());
        assertThat(issue.statusCode()).isEqualTo(201);
        var issued = json.readTree(issue.body());
        assertThat(Instant.parse(issued.get("expiresAt").asText())).isEqualTo(NOW.get().plus(Duration.ofDays(7)));
        assertThat(write(admin, "POST", secondLink, email)).isEqualTo(409);
        String token = claim(issued);
        assertThat(write(other, "POST", "/api/v1/guest-claims/preview", token)).isEqualTo(404);
        assertThat(write(other, "POST", "/api/v1/guest-claims/accept", token)).isEqualTo(404);
        var preview = claimant.send("POST", "/api/v1/guest-claims/preview", token, claimant.csrf());
        assertThat(preview.statusCode()).isEqualTo(200);
        assertThat(json.readTree(preview.body()).size()).isEqualTo(2);
        assertThat(claimant.get(group).statusCode()).isEqualTo(404);
        assertThat(write(claimant, "POST", "/api/v1/guest-claims/accept", token)).isEqualTo(204);
        assertThat(write(claimant, "POST", "/api/v1/guest-claims/accept", token)).isEqualTo(404);
        var roster = body(claimant, group).get("participants");
        assertThat(roster.valueStream().anyMatch(person -> person.get("id").asText().equals(firstGuest)
                && person.get("role").asText().equals("MEMBER"))).isTrue();

        assertThat(write(claimant, "POST", secondLink, email)).isEqualTo(403);
        var conflictingIssue = admin.send("POST", secondLink, email, admin.csrf());
        assertThat(conflictingIssue.statusCode()).isEqualTo(201);
        String conflictingToken = claim(json.readTree(conflictingIssue.body()));
        assertThat(write(claimant, "POST", "/api/v1/guest-claims/accept", conflictingToken)).isEqualTo(409);
        assertThat(body(admin, group).get("participants").valueStream().anyMatch(person ->
                person.get("id").asText().equals(duplicateGuest) && person.get("role").isNull())).isTrue();
        String pendingId = body(admin, group + "/invitations").get(0).get("id").asText();
        assertThat(write(admin, "POST", group + "/invitations/" + pendingId + "/revoke", null)).isEqualTo(204);
        assertThat(write(claimant, "POST", "/api/v1/guest-claims/preview", conflictingToken)).isEqualTo(404);
    }

    @Test
    void guestClaimExpiresAndCanBeReissuedWithoutChangingTheGuestId() throws Exception {
        var admin = new Device();
        var claimant = new Device();
        admin.signIn("claim-expiry-admin", "claim-expiry-admin@example.test", true);
        claimant.signIn("claim-expiry-user", "claim-expiry-user@example.test", true);
        String group = "/api/v1/groups/" + createGroup(admin);
        String guestId = guest(admin, group, "Guest");
        String issue = group + "/guests/" + guestId + "/claim-links";
        String email = "{\"email\":\"claim-expiry-user@example.test\"}";
        var issued = admin.send("POST", issue, email, admin.csrf());
        assertThat(issued.statusCode()).isEqualTo(201);
        String token = claim(json.readTree(issued.body()));
        NOW.updateAndGet(now -> now.plus(Duration.ofDays(7)));
        assertThat(write(claimant, "POST", "/api/v1/guest-claims/accept", token)).isEqualTo(404);
        assertThat(body(admin, group + "/invitations").isEmpty()).isTrue();
        var reissued = admin.send("POST", issue, email, admin.csrf());
        assertThat(reissued.statusCode()).isEqualTo(201);
        assertThat(write(claimant, "POST", "/api/v1/guest-claims/decline", claim(json.readTree(reissued.body())))).isEqualTo(204);
        assertThat(claimant.get(group).statusCode()).isEqualTo(404);
    }

    private JsonNode lookup(Device device, String by, String value) throws Exception {
        var response = device.send("POST", "/api/v1/discovery", """
                {"by":"%s","value":"%s"}
                """.formatted(by, value), device.csrf());
        assertThat(response.statusCode()).isEqualTo(200);
        return json.readTree(response.body()).get("match");
    }

    private String guest(Device device, String group, String name) throws Exception {
        var response = device.send("POST", group + "/guests", "{\"displayName\":\"" + name + "\"}", device.csrf());
        assertThat(response.statusCode()).isEqualTo(201);
        return json.readTree(response.body()).get("id").asText();
    }

    private String claim(JsonNode issued) {
        return "{\"token\":\"" + issued.get("token").asText() + "\"}";
    }

    private String createGroup(Device device) throws Exception {
        var response = device.send("POST", "/api/v1/groups", "{\"name\":\"Weekend trip\",\"baseCurrency\":\"INR\"}", device.csrf());
        assertThat(response.statusCode()).isEqualTo(201);
        return json.readTree(response.body()).get("id").asText();
    }

    private String target(String accountId) {
        return "{\"accountId\":\"" + accountId + "\"}";
    }

    private int write(Device device, String method, String path, String body) throws Exception {
        return device.send(method, path, body, device.csrf()).statusCode();
    }

    private JsonNode body(Device device, String path) throws Exception {
        var response = device.get(path);
        assertThat(response.statusCode()).isEqualTo(200);
        return json.readTree(response.body());
    }

    @Test
    void unfriendEndsFriendshipMakesDirectReadOnlyAndHiddenColumnIsRemoved() throws Exception {
        var first = new Device();
        var second = new Device();
        String firstId = first.signIn("unfriend-a", "unfriend-a@example.test", true).get("id").asText();
        String secondId = second.signIn("unfriend-b", "unfriend-b@example.test", true).get("id").asText();
        first.patch("{\"username\":\"unfriend_a\",\"defaultCurrency\":\"INR\"}", first.csrf());
        second.patch("{\"username\":\"unfriend_b\",\"defaultCurrency\":\"INR\"}", second.csrf());

        assertThat(first.send("POST", "/api/v1/friend-requests",
                json.writeValueAsString(Map.of("accountId", secondId)), first.csrf()).statusCode()).isEqualTo(204);
        String reqId = json.readTree(second.get("/api/v1/friends").body()).get("requests").get(0).get("id").asText();
        assertThat(second.send("POST", "/api/v1/friend-requests/" + reqId + "/accept", null, second.csrf()).statusCode()).isEqualTo(204);
        assertThat(json.readTree(first.get("/api/v1/friends").body()).get("friends")).hasSize(1);

        // Unfriend requires CSRF and removes the active friendship.
        assertThat(first.send("DELETE", "/api/v1/friends/" + secondId, null, null).statusCode()).isEqualTo(403);
        assertThat(first.send("DELETE", "/api/v1/friends/" + secondId, null, first.csrf()).statusCode()).isEqualTo(204);
        assertThat(json.readTree(first.get("/api/v1/friends").body()).get("friends")).isEmpty();
        assertThat(json.readTree(second.get("/api/v1/friends").body()).get("friends")).isEmpty();
        assertThat(first.send("DELETE", "/api/v1/friends/" + secondId, null, first.csrf()).statusCode()).isEqualTo(404);

        // Verify V17 removed group_participants.hidden.
        assertThat(jdbc.sql("""
                select count(*) from information_schema.columns
                where table_name = 'group_participants' and column_name = 'hidden'
                """).query(Integer.class).single()).isZero();
        assertThat(firstId).isNotBlank();
    }

    @Test
    void archivedGroupPendingInvitationsAreHiddenFromInboxAndDashboard() throws Exception {
        var admin = new Device();
        var invitee = new Device();
        admin.signIn("arch-inv-a", "arch-inv-a@example.test", true);
        String inviteeId = invitee.signIn("arch-inv-b", "arch-inv-b@example.test", true).get("id").asText();
        var created = admin.send("POST", "/api/v1/groups",
                json.writeValueAsString(Map.of("name", "Old Trip", "baseCurrency", "INR")), admin.csrf());
        assertThat(created.statusCode()).isEqualTo(201);
        String groupId = json.readTree(created.body()).get("id").asText();

        assertThat(admin.send("POST", "/api/v1/groups/" + groupId + "/invitations",
                json.writeValueAsString(Map.of("accountId", inviteeId)), admin.csrf()).statusCode()).isEqualTo(204);
        assertThat(json.readTree(invitee.get("/api/v1/invitations").body())).hasSize(1);
        assertThat(json.readTree(invitee.get("/api/v1/dashboard").body()).get("pendingInvitations").asLong()).isEqualTo(1);

        assertThat(admin.send("PUT", "/api/v1/groups/" + groupId + "/archive",
                json.writeValueAsString(Map.of("archived", true)), admin.csrf()).statusCode()).isEqualTo(204);
        assertThat(json.readTree(invitee.get("/api/v1/invitations").body())).isEmpty();
        assertThat(json.readTree(invitee.get("/api/v1/dashboard").body()).get("pendingInvitations").asLong()).isZero();
    }
}
