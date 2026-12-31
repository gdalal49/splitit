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

class FinanceFlowTest extends IntegrationTestSupport {
    @Test
    void booksForeignExpenseAndPartialSettlementUsingImmutableQuotes() throws Exception {
        var f = group("currency-trip");
        String quotes = f.path() + "/exchange-quotes";
        var automatic = Map.of("originalCurrency", "USD", "transactionDate", "2025-01-15",
                "originalAmountMinor", "1000", "method", "AUTOMATIC");
        assertThat(new Device().send("POST", quotes, json.writeValueAsString(automatic), null).statusCode()).isIn(401, 403);
        var quote = body(write(f.admin(), "POST", quotes, automatic, null), 200);
        assertThat(quote.get("baseAmountMinor").asText()).isEqualTo("85005");
        assertThat(quote.get("rateDate").asText()).isEqualTo("2025-01-14");

        FX_RATE.set(null);
        var cached = body(write(f.admin(), "POST", quotes, automatic, null), 200);
        assertThat(cached.get("cached").asBoolean()).isTrue();
        var outage = body(write(f.admin(), "POST", quotes, Map.of("originalCurrency", "USD", "transactionDate", "2025-01-23",
                "originalAmountMinor", "1000", "method", "AUTOMATIC"), null), 503);
        assertThat(outage.get("type").asText()).endsWith("exchange-provider-unavailable");

        var draft = new HashMap<>(draft(f.b(), f.a(), "Foreign dinner", "2025-01-15"));
        draft.put("amountMinor", "1000");
        draft.put("originalCurrency", "USD");
        draft.put("exchangeQuoteId", quote.get("id").asText());
        draft.put("payers", List.of(Map.of("participantId", f.b(), "amountMinor", "500"),
                Map.of("participantId", f.c(), "amountMinor", "500")));
        String expenses = f.path() + "/expenses";
        assertThat(write(f.member(), "POST", expenses, draft, UUID.randomUUID()).statusCode()).isEqualTo(409);
        UUID writeKey = UUID.randomUUID();
        var expense = body(write(f.admin(), "POST", expenses, draft, writeKey), 201);
        assertThat(expense.get("payers").valueStream().map(line -> line.get("baseAmountMinor").asText()).toList())
                .containsExactlyInAnyOrder("42503", "42502");
        assertThat(expense.get("participants").get(0).get("baseAmountMinor").asText()).isEqualTo("85005");
        assertThat(net(f, f.admin(), f.a())).isEqualTo("-85005");

        FX_RATE.set(new BigDecimal("99"));
        var refreshed = body(write(f.admin(), "POST", quotes, automatic, null), 200);
        assertThat(refreshed.get("rate").asText()).isEqualTo("99");
        assertThat(net(f, f.admin(), f.a())).isEqualTo("-85005");
        assertThat(jdbc.sql("select rate from exchange_rate_cache where provider = 'FX fixture' and effective_date = '2025-01-14' "
                + "and original_currency = 'USD' and base_currency = 'INR'").query(BigDecimal.class).single())
                .isEqualByComparingTo("99");

        var actual = body(write(f.admin(), "POST", quotes, Map.of("originalCurrency", "JPY", "transactionDate", "2025-01-16",
                "originalAmountMinor", "500", "method", "ACTUAL", "actualBaseAmountMinor", "10000"), null), 200);
        assertThat(actual.get("rate").asText()).isEqualTo("0.2");
        var custom = body(write(f.admin(), "POST", quotes, Map.of("originalCurrency", "USD", "transactionDate", "2025-01-16",
                "originalAmountMinor", "100", "method", "CUSTOM", "customRate", "86.125"), null), 200);
        assertThat(custom.get("baseAmountMinor").asText()).isEqualTo("8612");

        var report = new HashMap<String, Object>(Map.of("payerId", f.a(), "recipientId", f.b(), "amountMinor", "500",
                "paidOn", "2025-01-16", "method", "Cash", "suggested", false, "kind", "REPORT",
                "originalCurrency", "JPY", "exchangeQuoteId", actual.get("id").asText()));
        String ledger = f.path() + "/settlements";
        report.put("paidOn", "2025-01-17");
        assertThat(write(f.admin(), "POST", ledger, report, UUID.randomUUID()).statusCode()).isEqualTo(409);
        report.put("paidOn", "2025-01-16");
        var pending = body(write(f.admin(), "POST", ledger, report, UUID.randomUUID()), 201);
        assertThat(pending.get("baseAmountMinor").asText()).isEqualTo("10000");
        assertThat(net(f, f.admin(), f.a())).isEqualTo("-85005");

        NOW.updateAndGet(time -> time.plus(Duration.ofMinutes(16)));
        assertThat(write(f.admin(), "POST", ledger, report, UUID.randomUUID()).statusCode()).isEqualTo(409);
        assertThat(body(write(f.admin(), "POST", expenses, draft, writeKey), 201)).isEqualTo(expense);
        String payment = pending.get("id").asText();
        assertThat(decide(f, f.member(), payment, "CONFIRM").statusCode()).isEqualTo(200);
        assertThat(net(f, f.admin(), f.a())).isEqualTo("-75005");
        String reversal = body(write(f.admin(), "POST", ledger + "/" + payment + "/reversals", null, UUID.randomUUID()), 201)
                .get("reversals").get(0).get("id").asText();
        assertThat(write(f.member(), "POST", ledger + "/" + payment + "/reversals/" + reversal + "/decision",
                Map.of("decision", "APPROVE"), null).statusCode()).isEqualTo(200);
        assertThat(net(f, f.admin(), f.a())).isEqualTo("-85005");
    }

    @Test
    void groupListDistinguishesZeroNetFromSettledAndIgnoresLegacyVisibility() throws Exception {
        var f = group("list-summary");
        expense(f, f.b(), f.a(), "A owes B");
        expense(f, f.c(), f.b(), "B owes C");
        String groupId = f.path().substring(f.path().lastIndexOf('/') + 1);

        var middle = body(f.member().get("/api/v1/groups"), 200).get(0);
        assertThat(middle.get("id").asText()).isEqualTo(groupId);
        assertThat(middle.get("memberCount").asLong()).isEqualTo(3);
        assertThat(middle.get("minorUnits").asInt()).isEqualTo(2);
        assertThat(middle.get("netAmountMinor").asText()).isEqualTo("0");
        assertThat(middle.get("settlementStatus").asText()).isEqualTo("OUTSTANDING");

        String id = payment(f, f.admin(), f.a(), f.c(), 10000, true, "REPORT").get("id").asText();
        var pending = body(f.admin().get("/api/v1/groups"), 200).get(0);
        assertThat(pending.get("netAmountMinor").asText()).isEqualTo("-10000");
        assertThat(pending.get("settlementStatus").asText()).isEqualTo("PENDING");

        assertThat(decide(f, f.third(), id, "CONFIRM").statusCode()).isEqualTo(200);
        var clear = body(f.admin().get("/api/v1/groups"), 200).get(0);
        assertThat(clear.get("netAmountMinor").asText()).isEqualTo("0");
        assertThat(clear.get("settlementStatus").asText()).isEqualTo("SETTLED");

        assertThat(write(f.admin(), "POST", f.path() + "/settlements/" + id + "/reversals", null,
                UUID.randomUUID()).statusCode()).isEqualTo(201);
        var reversalPending = body(f.admin().get("/api/v1/groups"), 200).get(0);
        assertThat(reversalPending.get("netAmountMinor").asText()).isEqualTo("0");
        assertThat(reversalPending.get("settlementStatus").asText()).isEqualTo("PENDING");
    }

    @Test
    void simplifiedPartialPaymentPreservesOriginalLegsPendingAndReversalRules() throws Exception {
        var f = group("chain");
        expense(f, f.b(), f.a(), "A owes B");
        expense(f, f.c(), f.b(), "B owes C");
        assertThat(write(f.member(), "POST", f.path() + "/leave", null, null).statusCode()).isEqualTo(409);
        var report = payment(f, f.admin(), f.a(), f.c(), 6000, true, "REPORT");
        String id = report.get("id").asText();
        assertThat(net(f, f.admin(), f.a())).isEqualTo("-10000");
        assertThat(decide(f, f.member(), id, "CONFIRM").statusCode()).isEqualTo(403);
        assertThat(decide(f, f.third(), id, "CONFIRM").statusCode()).isEqualTo(200);
        assertThat(decide(f, f.third(), id, "CONFIRM").statusCode()).isEqualTo(200);
        assertThat(net(f, f.admin(), f.a())).isEqualTo("-4000");
        assertThat(write(f.admin(), "PUT", f.path() + "/simplification", Map.of("enabled", false), null).statusCode()).isEqualTo(204);
        var original = body(f.admin().get(f.path() + "/balances"), 200).get("original");
        assertThat(original.valueStream().map(edge -> edge.get("payerId").asText() + ":" + edge.get("recipientId").asText()
                + ":" + edge.get("amountMinor").asText()).toList()).containsExactlyInAnyOrder(f.a()+":"+f.b()+":4000", f.b()+":"+f.c()+":4000");

        var pending = payment(f, f.admin(), f.a(), f.b(), 1000, false, "REPORT");
        assertThat(write(f.admin(), "PUT", f.path() + "/simplification", Map.of("enabled", true), null).statusCode()).isEqualTo(204);
        String pendingId = pending.get("id").asText();
        assertThat(decide(f, f.member(), pendingId, "CONFIRM").statusCode()).isEqualTo(409);
        assertThat(body(decide(f, f.member(), pendingId, "REJECT"), 200).get("state").asText()).isEqualTo("REJECTED");
        assertThat(net(f, f.admin(), f.a())).isEqualTo("-4000");

        String reversal = body(write(f.admin(), "POST", f.path() + "/settlements/" + id + "/reversals", null,
                UUID.randomUUID()), 201).get("reversals").get(0).get("id").asText();
        String approval = f.path() + "/settlements/" + id + "/reversals/" + reversal + "/decision";
        assertThat(write(f.admin(), "POST", approval, Map.of("decision", "APPROVE"), null).statusCode()).isEqualTo(403);
        assertThat(write(f.third(), "POST", approval, Map.of("decision", "APPROVE"), null).statusCode()).isEqualTo(200);
        assertThat(write(f.third(), "POST", approval, Map.of("decision", "APPROVE"), null).statusCode()).isEqualTo(200);
        assertThat(net(f, f.admin(), f.a())).isEqualTo("-10000");
        assertThat(net(f, f.admin(), f.c())).isEqualTo("10000");
        assertThat(write(f.admin(), "PUT", f.path() + "/archive", Map.of("archived", true), null).statusCode()).isEqualTo(409);
    }

    @Test
    void departureSerializesWithConfirmationAndLocksTheSettledExpensePermanently() throws Exception {
        var f = group("departure-confirm");
        String expensePath = expense(f, f.a(), f.b(), "A paid for B");
        String id = payment(f, f.member(), f.b(), f.a(), 10000, false, "REPORT").get("id").asText();
        int leaving;
        try (var tasks = Executors.newVirtualThreadPerTaskExecutor()) {
            var leave = tasks.submit(() -> write(f.member(), "POST", f.path() + "/leave", null, null).statusCode());
            var confirm = tasks.submit(() -> decide(f, f.admin(), id, "CONFIRM").statusCode());
            assertThat(confirm.get()).isEqualTo(200);
            leaving = leave.get();
            assertThat(leaving).isIn(204, 409);
        }
        if (leaving == 409) assertThat(write(f.member(), "POST", f.path() + "/leave", null, null).statusCode()).isEqualTo(204);
        assertThat(f.member().get(expensePath).statusCode()).isEqualTo(404);
        assertThat(body(f.admin().get(expensePath), 200).get("expense").get("financiallyLocked").asBoolean()).isTrue();
        assertThat(write(f.admin(), "PATCH", expensePath, edit(0, draft(f.a(), f.b(), "Updated note", "2026-01-11")),
                UUID.randomUUID()).statusCode()).isEqualTo(409);
        assertThat(write(f.admin(), "PATCH", expensePath, edit(0, draft(f.a(), f.b(), "Updated description", "2026-01-10")),
                UUID.randomUUID()).statusCode()).isEqualTo(200);
        join(f.admin(), f.member(), f.path(), f.memberAccount());
        assertThat(body(f.member().get(expensePath), 200).get("expense").get("financiallyLocked").asBoolean()).isTrue();
        assertThat(write(f.admin(), "PUT", f.path() + "/archive", Map.of("archived", true), null).statusCode()).isEqualTo(204);
        assertThat(body(f.member().get(expensePath), 200).get("expense").get("canEdit").asBoolean()).isFalse();
        assertThat(write(f.admin(), "PATCH", expensePath, edit(1, draft(f.a(), f.b(), "Blocked", "2026-01-10")),
                UUID.randomUUID()).statusCode()).isEqualTo(409);
        assertThat(write(f.admin(), "PUT", f.path() + "/archive", Map.of("archived", false), null).statusCode()).isEqualTo(204);
    }

    @Test
    void departureAndExpenseEditCannotBothCreateAnObservationOfClearance() throws Exception {
        var f = group("departure-edit");
        String expensePath = expense(f, f.b(), f.b(), "Paid own share");
        try (var tasks = Executors.newVirtualThreadPerTaskExecutor()) {
            var leave = tasks.submit(() -> write(f.member(), "POST", f.path() + "/leave", null, null).statusCode());
            var edit = tasks.submit(() -> write(f.admin(), "PATCH", expensePath, edit(0, draft(f.a(), f.b(), "Changed payer", "2026-01-10")),
                    UUID.randomUUID()).statusCode());
            if (leave.get() == 204) assertThat(edit.get()).isEqualTo(409);
            else {
                assertThat(leave.get()).isEqualTo(409);
                assertThat(edit.get()).isEqualTo(200);
            }
        }
    }

    @Test
    void departureSerializesWithReversalRequest() throws Exception {
        var f = group("departure-reversal");
        expense(f, f.a(), f.b(), "Settled before departure");
        String id = payment(f, f.admin(), f.b(), f.a(), 10000, false, "RECEIPT").get("id").asText();
        try (var tasks = Executors.newVirtualThreadPerTaskExecutor()) {
            var leave = tasks.submit(() -> write(f.member(), "POST", f.path() + "/leave", null, null).statusCode());
            var reverse = tasks.submit(() -> write(f.admin(), "POST", f.path() + "/settlements/" + id + "/reversals", null, UUID.randomUUID()));
            if (leave.get() == 204) assertThat(reverse.get().statusCode()).isEqualTo(403);
            else {
                assertThat(leave.get()).isEqualTo(409);
                String reversal = body(reverse.get(), 201).get("reversals").get(0).get("id").asText();
                assertThat(write(f.admin(), "PUT", f.path() + "/archive", Map.of("archived", true), null).statusCode()).isEqualTo(409);
                approveAgainstDeparture(f, id, reversal);
            }
        }
    }

    @Test
    void removalAndArchiveRespectTheLedgerWhenConfirmationRaces() throws Exception {
        var f = group("archive-confirm");
        String expensePath = expense(f, f.b(), f.a(), "B covered A");
        String remove = f.path() + "/participants/" + f.b() + "/remove";
        assertThat(write(f.member(), "POST", f.path() + "/participants/" + f.c() + "/remove", null, null)
                .statusCode()).isEqualTo(403);
        assertThat(write(f.admin(), "POST", remove, null, null).statusCode()).isEqualTo(409);
        String id = payment(f, f.admin(), f.a(), f.b(), 10000, false, "REPORT").get("id").asText();
        String archive = f.path() + "/archive";
        int archiving;
        try (var tasks = Executors.newVirtualThreadPerTaskExecutor()) {
            var archiveRequest = tasks.submit(() -> write(f.admin(), "PUT", archive, Map.of("archived", true), null).statusCode());
            var confirm = tasks.submit(() -> decide(f, f.member(), id, "CONFIRM").statusCode());
            assertThat(confirm.get()).isEqualTo(200);
            archiving = archiveRequest.get();
            assertThat(archiving).isIn(204, 409);
        }
        if (archiving == 409) {
            assertThat(write(f.admin(), "PUT", archive, Map.of("archived", true), null).statusCode()).isEqualTo(204);
        }
        assertThat(write(f.admin(), "POST", remove, null, null).statusCode()).isEqualTo(409);
        assertThat(write(f.admin(), "PUT", archive, Map.of("archived", false), null).statusCode()).isEqualTo(204);
        assertThat(write(f.admin(), "POST", remove, null, null).statusCode()).isEqualTo(204);
        assertThat(body(f.admin().get(expensePath), 200).get("expense").get("financiallyLocked").asBoolean()).isTrue();
        assertThat(body(f.admin().get(f.path() + "/settlements"), 200).get(0).get("canRequestReversal").asBoolean()).isFalse();
    }

    @Test
    void reversalApprovalAndDepartureCannotBothSucceed() throws Exception {
        var f = group("approval-departure");
        expense(f, f.a(), f.b(), "Settled before reversal");
        String id = payment(f, f.admin(), f.b(), f.a(), 10000, false, "RECEIPT").get("id").asText();
        String reversal = body(write(f.admin(), "POST", f.path() + "/settlements/" + id + "/reversals", null, UUID.randomUUID()), 201)
                .get("reversals").get(0).get("id").asText();
        approveAgainstDeparture(f, id, reversal);
        assertThat(net(f, f.member(), f.b())).isEqualTo("-10000");
    }

    private void approveAgainstDeparture(Scenario f, String payment, String reversal) throws Exception {
        String approval = f.path() + "/settlements/" + payment + "/reversals/" + reversal + "/decision";
        try (var tasks = Executors.newVirtualThreadPerTaskExecutor()) {
            var leave = tasks.submit(() -> write(f.member(), "POST", f.path() + "/leave", null, null).statusCode());
            var approve = tasks.submit(() -> write(f.member(), "POST", approval, Map.of("decision", "APPROVE"), null).statusCode());
            assertThat(approve.get()).isEqualTo(200);
            assertThat(leave.get()).isEqualTo(409);
        }
    }

    @Test
    void verifiesGuestTokenScopeSingleUseReversalAndAdminSelfAcknowledgement() throws Exception {
        var f = group("settlement-guest");
        String guest = body(write(f.admin(), "POST", f.path() + "/guests", Map.of("displayName", "Fixture guest"), null), 201).get("id").asText();
        expense(f, guest, f.a(), "Guest paid");
        String id = payment(f, f.admin(), f.a(), guest, 6000, false, "REPORT").get("id").asText();
        String root = f.path() + "/settlements/" + id;
        String token = body(write(f.admin(), "POST", root + "/guest-links", null, null), 201).get("token").asText();
        var anonymous = new Device();
        var preview = body(anonymous.send("POST", "/api/v1/guest-settlements/preview", json.writeValueAsString(Map.of("token", token)), null), 200);
        assertThat(preview.size()).isEqualTo(5);
        assertThat(preview.get("amountMinor").asText()).isEqualTo("6000");
        assertThat(net(f, f.admin(), f.a())).isEqualTo("-10000");
        String guestDecision = json.writeValueAsString(Map.of("token", token, "accept", true));
        assertThat(anonymous.send("POST", "/api/v1/guest-settlements/decision", guestDecision, null).statusCode()).isEqualTo(204);
        assertThat(anonymous.send("POST", "/api/v1/guest-settlements/decision", guestDecision, null).statusCode()).isEqualTo(404);
        assertThat(net(f, f.admin(), f.a())).isEqualTo("-4000");

        String reversal = body(write(f.admin(), "POST", root + "/reversals", null, UUID.randomUUID()), 201)
                .get("reversals").get(0).get("id").asText();
        String reversalPath = root + "/reversals/" + reversal;
        assertThat(write(f.admin(), "POST", reversalPath + "/decision", Map.of("decision", "APPROVE"), null).statusCode()).isEqualTo(403);
        String approvalToken = body(write(f.admin(), "POST", reversalPath + "/guest-links", null, null), 201).get("token").asText();
        assertThat(anonymous.send("POST", "/api/v1/guest-settlements/decision",
                json.writeValueAsString(Map.of("token", approvalToken, "accept", true)), null).statusCode()).isEqualTo(204);
        assertThat(net(f, f.admin(), f.a())).isEqualTo("-10000");
        assertThat(payment(f, f.admin(), f.a(), guest, 2000, false, "ADMIN_RECEIPT").get("selfConfirmed").asBoolean()).isTrue();
        var guestAuditIds = jdbc.sql("""
                select guest_id from settlement_audit
                where settlement_id = cast(:id as uuid) and source = 'GUEST_LINK'
                """).param("id", id).query(UUID.class).list();
        assertThat(guestAuditIds).containsExactly(UUID.fromString(guest), UUID.fromString(guest));
        // Shift link closed_at to prove ledger_activity resolves guest_name from settlement_audit.guest_id directly.
        jdbc.sql("update settlement_guest_links set closed_at = closed_at - interval '1 hour' where settlement_id = cast(:id as uuid)")
                .param("id", id).update();
        var activity = body(f.admin().get("/api/v1/activity"), 200).get("items").valueStream().toList();
        assertThat(activity).anyMatch(row -> row.path("source").asText().equals("GUEST_LINK")
                && row.path("actorName").asText().equals("Fixture guest") && row.path("action").asText().equals("CONFIRMED"));
        assertThat(activity).anyMatch(row -> row.path("selfConfirmed").asBoolean());
        assertThat(activity).anyMatch(row -> row.path("action").asText().equals("REVERSAL_APPROVED"));
        assertThat(activity).noneMatch(row -> row.path("action").asText().equals("GUEST_LINK_ISSUED"));
    }

    @Test
    void emailPasswordRegistrationLoginLogoutAndUnverifiedEmailIsolation() throws Exception {
        var browser = new Device();
        String regBody = json.writeValueAsString(Map.of(
                "displayName", "Email User",
                "email", "EmailUser@Example.test",
                "password", "correct-horse-99"));

        // CSRF is required even for unauthenticated registration.
        assertThat(browser.send("POST", "/api/v1/auth/register", regBody, null).statusCode()).isEqualTo(403);

        String preLoginCsrf = browser.csrf();
        String preLoginCookie = browser.cookie;
        var created = browser.send("POST", "/api/v1/auth/register", regBody, preLoginCsrf);
        assertThat(created.statusCode()).isEqualTo(201);
        JsonNode profile = json.readTree(created.body());
        String accountId = profile.get("id").asText();
        assertThat(profile.get("displayName").asText()).isEqualTo("Email User");
        assertThat(browser.cookie).isNotEqualTo(preLoginCookie);
        assertThat(browser.get(ME).statusCode()).isEqualTo(200);

        String storedHash = jdbc.sql("select password_hash from password_credentials where account_id = cast(:id as uuid)")
                .param("id", accountId).query(String.class).single();
        assertThat(storedHash).startsWith("{bcrypt}").doesNotContain("correct-horse-99");
        assertThat(jdbc.sql("select email_verified from password_credentials where account_id = cast(:id as uuid)")
                .param("id", accountId).query(Boolean.class).single()).isFalse();
        assertThat(jdbc.sql("select count(*) from provider_identities where account_id = cast(:id as uuid)")
                .param("id", accountId).query(Integer.class).single()).isZero();

        // Unverified password email must not match verified email lookup (used for invitations/guest claims).
        assertThat(browser.get("/api/v1/accounts/lookup?value=emailuser@example.test").statusCode()).isEqualTo(404);

        // Duplicate registration (case-insensitive) is rejected.
        var other = new Device();
        var dupBody = json.writeValueAsString(Map.of(
                "displayName", "Duplicate",
                "email", "emailuser@example.test",
                "password", "another-pass-99"));
        var dup = other.send("POST", "/api/v1/auth/register", dupBody, other.csrf());
        assertThat(dup.statusCode()).isEqualTo(409);
        assertThat(json.readTree(dup.body()).path("type").asText())
                .isEqualTo("urn:expense-sharing:problem:email-taken");

        // Generic error on wrong password and unknown email.
        var wrongPass = other.send("POST", "/api/v1/auth/login",
                json.writeValueAsString(Map.of("email", "emailuser@example.test", "password", "wrong-password")),
                other.csrf());
        assertThat(wrongPass.statusCode()).isEqualTo(401);
        assertThat(json.readTree(wrongPass.body()).path("detail").asText()).isEqualTo("Invalid email or password.");

        var unknownEmail = other.send("POST", "/api/v1/auth/login",
                json.writeValueAsString(Map.of("email", "nobody@example.test", "password", "wrong-password")),
                other.csrf());
        assertThat(unknownEmail.statusCode()).isEqualTo(401);
        assertThat(json.readTree(unknownEmail.body()).path("detail").asText()).isEqualTo("Invalid email or password.");

        // Sign out and sign back in with email (different case) and password.
        assertThat(browser.send("POST", LOGOUT, null, browser.csrf()).statusCode()).isEqualTo(204);
        assertThat(browser.get(ME).statusCode()).isEqualTo(401);

        var signedIn = browser.send("POST", "/api/v1/auth/login",
                json.writeValueAsString(Map.of("email", "EMAILUSER@example.test", "password", "correct-horse-99")),
                browser.csrf());
        assertThat(signedIn.statusCode()).isEqualTo(200);
        assertThat(json.readTree(signedIn.body()).get("id").asText()).isEqualTo(accountId);
        assertThat(browser.send("POST", LOGOUT + "-all", null, browser.csrf()).statusCode()).isEqualTo(204);
        assertThat(browser.get(ME).statusCode()).isEqualTo(401);
    }

    @Test
    void blocksOpenApiWhenDisabledAndReturnsTypedActivityProblems() throws Exception {
        var anonymous = new Device();
        assertThat(anonymous.get("/openapi.yaml").statusCode()).isEqualTo(401);

        var f = group("contract-problems");
        var deniedOpenApi = f.admin().get("/openapi.yaml");
        assertThat(deniedOpenApi.statusCode()).isEqualTo(403);
        assertThat(json.readTree(deniedOpenApi.body()).path("type").asText())
                .isEqualTo("urn:expense-sharing:problem:forbidden");

        var badCursor = f.admin().get("/api/v1/activity?cursor=not-a-valid-cursor");
        assertThat(badCursor.statusCode()).isEqualTo(400);
        assertThat(json.readTree(badCursor.body()).path("type").asText())
                .isEqualTo("urn:expense-sharing:problem:invalid-cursor");

        var missingNotification = write(f.admin(), "PUT", "/api/v1/notifications/" + UUID.randomUUID() + "/read", null, null);
        assertThat(missingNotification.statusCode()).isEqualTo(404);
        assertThat(json.readTree(missingNotification.body()).path("type").asText())
                .isEqualTo("urn:expense-sharing:problem:not-found");
    }

    @Test
    void drainsMultiplePushDeliveriesInASingleWorkerRun() throws Exception {
        var f = group("push-batch");
        var endpoints = List.of(
                "https://fcm.googleapis.com/fcm/send/batch-1",
                "https://fcm.googleapis.com/fcm/send/batch-2",
                "https://fcm.googleapis.com/fcm/send/batch-3");
        for (String endpoint : endpoints) {
            org.mockito.Mockito.doReturn(201).when(push).send(endpoint);
        }
        var extraDevice = new Device();
        extraDevice.signIn("finance-b-push-batch", "finance-b-push-batch@example.test", true);
        assertThat(write(f.member(), "PUT", "/api/v1/push-subscription", Map.of("endpoint", endpoints.get(0)), null)
                .statusCode()).isEqualTo(204);
        assertThat(write(extraDevice, "PUT", "/api/v1/push-subscription", Map.of("endpoint", endpoints.get(1)), null)
                .statusCode()).isEqualTo(204);
        assertThat(write(f.third(), "PUT", "/api/v1/push-subscription", Map.of("endpoint", endpoints.get(2)), null)
                .statusCode()).isEqualTo(204);

        // An expense involving all 3 members creates 3 push deliveries (admin excluded as actor).
        var expenseBody = Map.of("description", "Batch push dinner", "date", "2026-01-10", "amountMinor", "3000",
                "strategy", "EQUAL", "payers", List.of(Map.of("participantId", f.a(), "amountMinor", "3000")),
                "participants", List.of(Map.of("participantId", f.b()), Map.of("participantId", f.c())));
        assertThat(write(f.admin(), "POST", f.path() + "/expenses", expenseBody, UUID.randomUUID()).statusCode()).isEqualTo(201);

        notifications.run();
        notifications.deliverPendingPush();
        int remaining = jdbc.sql("""
                select count(*) from push_deliveries d
                join push_subscriptions s on s.id = d.subscription_id
                where s.endpoint in (:endpoints) and d.finished_at is null
                """).param("endpoints", endpoints).query(Integer.class).single();
        assertThat(remaining).isZero();
        for (String endpoint : endpoints) {
            org.mockito.Mockito.verify(push).send(endpoint);
        }
    }

    @Test
    void dashboardAggregatesOverviewAttentionRecentExpensesAndTargets() throws Exception {
        var f = group("dashboard-agg");
        var outsider = new Device();
        String outsiderId = outsider.signIn("finance-d-dashboard-agg", "finance-d-dashboard-agg@example.test", true).get("id").asText();
        assertThat(write(f.admin(), "POST", f.path() + "/invitations", Map.of("accountId", outsiderId), null)
                .statusCode()).isEqualTo(204);
        assertThat(write(outsider, "POST", "/api/v1/friend-requests", Map.of("accountId", f.memberAccount()), null)
                .statusCode()).isEqualTo(204);

        // Group expense: B owes A 10000 INR.
        expense(f, f.a(), f.b(), "Group train");
        String pendingId = payment(f, f.member(), f.b(), f.a(), 4000, false, "REPORT").get("id").asText();

        // Direct expense between A and B: A owes B 2500 USD.
        var adminId = body(f.admin().get(ME), 200).get("id").asText();
        assertThat(write(f.admin(), "POST", "/api/v1/friend-requests", Map.of("accountId", f.memberAccount()), null)
                .statusCode()).isEqualTo(204);
        String incomingId = body(f.member().get("/api/v1/friends"), 200).get("requests").valueStream()
                .filter(r -> r.get("person").get("id").asText().equals(adminId))
                .findFirst().orElseThrow().get("id").asText();
        assertThat(write(f.member(), "POST", "/api/v1/friend-requests/" + incomingId + "/accept", null, null)
                .statusCode()).isEqualTo(204);
        var directBook = body(f.admin().get("/api/v1/direct-contexts/" + f.memberAccount()), 200);
        String directA = byName(directBook.get("participants"), "Google Name");
        String directB = byName(directBook.get("participants"), "Fixture B");
        assertThat(write(f.admin(), "POST", "/api/v1/direct-contexts/" + f.memberAccount() + "/expenses",
                Map.of("baseCurrency", "USD", "expense", Map.of("description", "Direct coffee",
                        "date", "2026-01-12", "amountMinor", "2500", "strategy", "EQUAL",
                        "payers", List.of(Map.of("participantId", directB, "amountMinor", "2500")),
                        "participants", List.of(Map.of("participantId", directA)))),
                UUID.randomUUID()).statusCode()).isEqualTo(201);

        var adminDash = body(f.admin().get("/api/v1/dashboard"), 200);
        var overview = adminDash.get("overview").valueStream().toList();
        assertThat(overview).hasSize(2);
        assertThat(overview.get(0).get("currency").asText()).isEqualTo("INR");
        assertThat(overview.get(0).get("owedToYouMinor").asText()).isEqualTo("10000");
        assertThat(overview.get(0).get("owedByYouMinor").asText()).isEqualTo("0");
        assertThat(overview.get(1).get("currency").asText()).isEqualTo("USD");
        assertThat(overview.get(1).get("owedByYouMinor").asText()).isEqualTo("2500");
        assertThat(overview.get(1).get("owedToYouMinor").asText()).isEqualTo("0");
        assertThat(adminDash.get("pendingPayments").valueStream().toList())
                .anyMatch(p -> p.get("paymentId").asText().equals(pendingId) && p.get("canConfirm").asBoolean());
        assertThat(adminDash.get("recentExpenses").valueStream().map(e -> e.get("description").asText()).toList())
                .containsExactly("Direct coffee", "Group train");
        assertThat(adminDash.get("expenseTargets").valueStream().toList()).hasSize(2);
        assertThat(adminDash.get("expenseTargets").valueStream().anyMatch(t ->
                t.get("kind").asText().equals("DIRECT") && t.get("id").asText().equals(f.memberAccount()))).isTrue();
        assertThat(adminId).isNotBlank();

        var memberDash = body(f.member().get("/api/v1/dashboard"), 200);
        assertThat(memberDash.get("pendingFriendRequests").asLong()).isEqualTo(1);
        var outsiderDash = body(outsider.get("/api/v1/dashboard"), 200);
        assertThat(outsiderDash.get("pendingInvitations").asLong()).isEqualTo(1);
        assertThat(outsiderDash.get("overview")).isEmpty();
    }

    @Test
    void projectsCommittedActivityAndRetriesInAppAndPushIndependently() throws Exception {
        var f = group("notification-delivery");
        String endpoint = "https://fcm.googleapis.com/fcm/send/test-endpoint";
        org.mockito.Mockito.doReturn(503).when(push).send(endpoint);
        assertThat(write(f.member(), "PUT", "/api/v1/push-subscription", Map.of("endpoint", endpoint), null)
                .statusCode()).isEqualTo(204);
        assertThat(body(f.member().get("/api/v1/notification-preferences"), 200)
                .get("deviceSubscribed").asBoolean()).isTrue();
        assertThat(f.member().send("DELETE", "/api/v1/push-subscription", null, null).statusCode()).isEqualTo(403);
        var anonymous = new Device();
        assertThat(anonymous.get("/api/v1/activity").statusCode()).isEqualTo(401);

        String expense = expense(f, f.b(), f.a(), "Activity expense");
        var report = payment(f, f.admin(), f.a(), f.b(), 1200, false, "REPORT");
        String payment = report.get("id").asText();
        UUID event = jdbc.sql("select id from settlement_audit where settlement_id = cast(:id as uuid)")
                .param("id", payment).query(UUID.class).single();

        // Fail at commit, after the real payment service has written payment, audit and outbox rows.
        jdbc.sql("""
                create function reject_test_payment_event() returns trigger language plpgsql as $$
                begin
                    if exists (select 1 from settlement_audit a join settlements s on s.id = a.settlement_id
                               where a.id = new.event_id and s.method = 'Rollback test transfer') then
                        raise exception 'test rollback at commit';
                    end if;
                    return null;
                end; $$
                """).update();
        jdbc.sql("""
                create constraint trigger reject_test_payment_event after insert on notification_outbox
                deferrable initially deferred for each row execute function reject_test_payment_event()
                """).update();
        try {
            assertThat(write(f.admin(), "POST", f.path() + "/settlements", Map.of("payerId", f.a(),
                    "recipientId", f.b(), "amountMinor", "900", "method", "Rollback test transfer",
                    "paidOn", "2026-01-10", "suggested", false, "kind", "REPORT"), UUID.randomUUID())
                    .statusCode()).isEqualTo(500);
        } finally {
            jdbc.sql("drop trigger reject_test_payment_event on notification_outbox").update();
            jdbc.sql("drop function reject_test_payment_event()").update();
        }
        assertThat(jdbc.sql("select count(*) from settlements where method = 'Rollback test transfer'")
                .query(Integer.class).single()).isZero();

        notifications.run();
        notifications.deliverPendingPush();
        // Re-queue the same event to simulate a replay after the notification was already committed.
        jdbc.sql("update notification_outbox set processed_at = null where event_id = :event")
                .param("event", event).update();
        notifications.run();
        notifications.deliverPendingPush();

        var items = body(f.member().get("/api/v1/notifications"), 200).get("items").valueStream().toList();
        var matching = items.stream().filter(row -> row.get("activity").get("id").asText().equals(event.toString())).toList();
        assertThat(matching).hasSize(1);
        assertThat(matching.getFirst().get("read").asBoolean()).isFalse();
        assertThat(matching.getFirst().get("activity").get("path").asText())
                .isEqualTo(f.path().replace("/api/v1", "") + "/balances?payment=" + payment);
        assertThat(items.stream().filter(row -> row.get("activity").get("action").asText().equals("PAYMENT_RECORDED")))
                .hasSize(1);
        assertThat(jdbc.sql("select attempt from push_deliveries where event_id = :event and finished_at is null")
                .param("event", event).query(Integer.class).single()).isEqualTo(1);
        org.mockito.Mockito.verify(push, org.mockito.Mockito.atLeastOnce()).send(endpoint);
        assertThat(write(f.third(), "PUT", "/api/v1/notifications/" + event + "/read", null, null).statusCode()).isEqualTo(404);
        assertThat(write(f.member(), "PUT", "/api/v1/notifications/" + event + "/read", null, null).statusCode()).isEqualTo(204);
        assertThat(body(f.member().get("/api/v1/notifications"), 200).get("items").valueStream()
                .anyMatch(row -> row.get("activity").get("id").asText().equals(event.toString())
                        && row.get("read").asBoolean())).isTrue();

        assertThat(body(f.third().get("/api/v1/activity"), 200).get("items").valueStream()
                .map(row -> row.get("action").asText()).toList())
                .contains("EXPENSE_CREATED", "PAYMENT_RECORDED", "MEMBER_JOINED").doesNotContain("INVITATION_SENT");
        assertThat(write(f.third(), "POST", f.path() + "/leave", null, null).statusCode()).isEqualTo(204);
        assertThat(body(f.third().get("/api/v1/activity"), 200).get("items")).isEmpty();
        assertThat(f.third().get(expense).statusCode()).isEqualTo(404);
        assertThat(f.third().get(f.path() + "/settlements").statusCode()).isEqualTo(404);

        assertThat(write(f.member(), "PUT", "/api/v1/notification-preferences",
                Map.of("expenses", true, "payments", false, "membership", true), null).statusCode()).isEqualTo(200);
        assertThat(decide(f, f.member(), payment, "CONFIRM").statusCode()).isEqualTo(200);
        var muted = payment(f, f.admin(), f.a(), f.b(), 1200, false, "REPORT").get("id").asText();
        notifications.run();
        assertThat(body(f.member().get("/api/v1/notifications"), 200).get("items").valueStream()
                .noneMatch(row -> row.get("activity").get("path").asText().endsWith(muted))).isTrue();

        var otherDevice = new Device();
        otherDevice.signIn("finance-b-notification-delivery", "finance-b-notification-delivery@example.test", true);
        assertThat(write(otherDevice, "PUT", "/api/v1/push-subscription",
                Map.of("endpoint", "https://fcm.googleapis.com/fcm/send/second-device"), null).statusCode()).isEqualTo(204);
        assertThat(write(f.member(), "POST", LOGOUT, null, null).statusCode()).isEqualTo(204);
        assertThat(jdbc.sql("select count(*) from push_subscriptions where account_id = cast(:account as uuid)")
                .param("account", f.memberAccount()).query(Integer.class).single()).isEqualTo(1);
        assertThat(write(otherDevice, "POST", LOGOUT + "-all", null, null).statusCode()).isEqualTo(204);
        assertThat(jdbc.sql("select count(*) from push_subscriptions where account_id = cast(:account as uuid)")
                .param("account", f.memberAccount()).query(Integer.class).single()).isZero();
    }

    private Scenario group(String name) throws Exception {
        var admin = new Device();
        var member = new Device();
        var third = new Device();
        admin.signIn("finance-a-" + name, "finance-a-" + name + "@example.test", true);
        String b = member.signIn("finance-b-" + name, "finance-b-" + name + "@example.test", true).get("id").asText();
        String c = third.signIn("finance-c-" + name, "finance-c-" + name + "@example.test", true).get("id").asText();
        member.patch("{\"displayName\":\"Fixture B\"}", member.csrf());
        third.patch("{\"displayName\":\"Fixture C\"}", third.csrf());
        String path = "/api/v1/groups/" + body(write(admin, "POST", "/api/v1/groups",
                Map.of("name", name, "baseCurrency", "INR"), null), 201).get("id").asText();
        join(admin, member, path, b);
        join(admin, third, path, c);
        var roster = body(admin.get(path), 200).get("participants");
        return new Scenario(admin, member, third, path, byName(roster, "Google Name"), byName(roster, "Fixture B"), byName(roster, "Fixture C"), b);
    }

    private String byName(JsonNode roster, String name) {
        return roster.valueStream().filter(row -> row.get("displayName").asText().equals(name))
                .findFirst().orElseThrow().get("id").asText();
    }

    private void join(Device admin, Device member, String path, String account) throws Exception {
        assertThat(write(admin, "POST", path + "/invitations", Map.of("accountId", account), null).statusCode()).isEqualTo(204);
        String invite = body(member.get("/api/v1/invitations"), 200).get(0).get("id").asText();
        assertThat(write(member, "POST", "/api/v1/invitations/" + invite + "/accept", null, null).statusCode()).isEqualTo(204);
    }

    private String expense(Scenario f, String payer, String split, String description) throws Exception {
        String path = f.path() + "/expenses";
        return path + "/" + body(write(f.admin(), "POST", path, draft(payer, split, description, "2026-01-10"), UUID.randomUUID()), 201)
                .get("expense").get("id").asText();
    }

    private Map<String, Object> draft(String payer, String split, String description, String date) {
        return Map.of("description", description, "date", date, "amountMinor", "10000", "strategy", "EQUAL",
                "payers", java.util.List.of(Map.of("participantId", payer, "amountMinor", "10000")),
                "participants", java.util.List.of(Map.of("participantId", split)));
    }

    private Map<String, Object> edit(int version, Object draft) { return Map.of("expectedVersion", version, "expense", draft); }

    private JsonNode payment(Scenario f, Device actor, String payer, String recipient, int amount, boolean suggested, String kind) throws Exception {
        return body(write(actor, "POST", f.path() + "/settlements", Map.of("payerId", payer, "recipientId", recipient,
                "amountMinor", Integer.toString(amount), "method", "Bank transfer", "paidOn", "2026-01-10",
                "suggested", suggested, "kind", kind), UUID.randomUUID()), 201);
    }

    private HttpResponse<String> decide(Scenario f, Device actor, String id, String decision) throws Exception {
        return write(actor, "POST", f.path() + "/settlements/" + id + "/decision", Map.of("decision", decision), null);
    }

    private String net(Scenario f, Device actor, String person) throws Exception {
        return body(actor.get(f.path() + "/balances"), 200).get("net").valueStream()
                .filter(row -> row.get("participantId").asText().equals(person)).findFirst().orElseThrow().get("amountMinor").asText();
    }

    private JsonNode body(HttpResponse<String> response, int status) {
        assertThat(response.statusCode()).as("HTTP response %s", response.body()).isEqualTo(status);
        return json.readTree(response.body());
    }

    private HttpResponse<String> write(Device actor, String method, String path, Object input, UUID key) throws Exception {
        return actor.send(method, path, input == null ? null : json.writeValueAsString(input), actor.csrf(), key);
    }

    private record Scenario(Device admin, Device member, Device third, String path, String a, String b, String c, String memberAccount) {}
}
