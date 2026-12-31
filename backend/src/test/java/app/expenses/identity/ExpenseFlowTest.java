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

class ExpenseFlowTest extends IntegrationTestSupport {
    @Test
    void groupMemberRecordsAndEditsMultiPayerExpenseAndOtherMembersKeepTheRightAccess() throws Exception {
        var admin = new Device();
        var author = new Device();
        var viewer = new Device();
        var outsider = new Device();
        admin.signIn("expense-admin", "expense-admin@example.test", true);
        String authorAccount = author.signIn("expense-author", "expense-author@example.test", true).get("id").asText();
        String viewerAccount = viewer.signIn("expense-viewer", "expense-viewer@example.test", true).get("id").asText();
        String outsiderAccount = outsider.signIn("expense-outsider", "expense-outsider@example.test", true).get("id").asText();
        assertThat(author.patch("{\"displayName\":\"Expense Author\"}", author.csrf()).statusCode()).isEqualTo(200);
        assertThat(viewer.patch("{\"displayName\":\"Expense Viewer\"}", viewer.csrf()).statusCode()).isEqualTo(200);
        var created = write(admin, "POST", "/api/v1/groups", Map.of("name", "Expense group", "baseCurrency", "INR"), null);
        String group = "/api/v1/groups/" + checked(created, 201).get("id").asText();
        join(admin, author, group, authorAccount);
        join(admin, viewer, group, viewerAccount);
        var people = checked(admin.get(group), 200).get("participants");
        String adminId = person(people, "Google Name");
        String authorId = person(people, "Expense Author");
        String viewerId = person(people, "Expense Viewer");
        String expenses = group + "/expenses";

        var draft = draft("Dinner", "101", adminId, authorId, viewerId);
        var invalid = new HashMap<>(draft);
        invalid.put("payers", java.util.List.of(Map.of("participantId", adminId, "amountMinor", "100")));
        assertThat(write(author, "POST", expenses, invalid, UUID.randomUUID()).statusCode()).isEqualTo(400);
        invalid.put("payers", java.util.List.of(Map.of("participantId", UUID.randomUUID().toString(), "amountMinor", "101")));
        assertThat(write(author, "POST", expenses, invalid, UUID.randomUUID()).statusCode()).isEqualTo(400);
        assertThat(write(outsider, "POST", expenses, draft, UUID.randomUUID()).statusCode()).isEqualTo(404);
        assertThat(checked(author.get(expenses), 200).get("expenses").isEmpty()).isTrue();

        UUID createKey = UUID.randomUUID();
        var first = checked(write(author, "POST", expenses, draft, createKey), 201);
        var original = first.get("expense");
        String expenseId = original.get("id").asText();
        String path = expenses + "/" + expenseId;
        assertThat(original.get("amountMinor").asText()).isEqualTo("101");
        assertThat(original.get("baseCurrency").asText()).isEqualTo("INR");
        assertThat(original.get("categoryCode").asText()).isEqualTo("GENERAL");
        assertThat(first.get("payers").size()).isEqualTo(2);
        assertThat(first.get("participants").valueStream().anyMatch(row -> row.get("participantId").asText().equals(adminId))).isFalse();
        assertThat(checked(write(author, "POST", expenses, draft, createKey), 201)).isEqualTo(first);
        assertThat(checked(author.get(expenses), 200).get("expenses").size()).isEqualTo(1);
        assertThat(checked(viewer.get(path), 200).get("expense").get("canEdit").asBoolean()).isFalse();
        assertThat(checked(viewer.get(path), 200).get("notes").asText()).isEqualTo("Shared notes");
        assertThat(outsider.get(path).statusCode()).isEqualTo(404);
        join(admin, outsider, group, outsiderAccount);
        assertThat(checked(outsider.get(path), 200).get("notes").asText()).isEqualTo("Shared notes");

        var editedDraft = new HashMap<>(draft);
        editedDraft.put("description", "Dinner corrected");
        editedDraft.put("strategy", "PERCENTAGE");
        editedDraft.put("participants", java.util.List.of(Map.of("participantId", authorId, "percentage", "12.5"),
                Map.of("participantId", viewerId, "percentage", "87.5")));
        var edit = Map.of("expectedVersion", original.get("version").asLong(), "expense", editedDraft);
        UUID editKey = UUID.randomUUID();
        assertThat(write(viewer, "PATCH", path, edit, UUID.randomUUID()).statusCode()).isEqualTo(403);
        var changed = checked(write(author, "PATCH", path, edit, editKey), 200);
        assertThat(changed.get("expense").get("version").asLong()).isEqualTo(1);
        assertThat(changed.get("participants").valueStream().map(row -> row.get("amountMinor").asText()).toList())
                .containsExactlyInAnyOrder("13", "88");
        assertThat(checked(write(author, "PATCH", path, edit, editKey), 200)).isEqualTo(changed);
        assertThat(write(author, "PATCH", path, edit, UUID.randomUUID()).statusCode()).isEqualTo(409);
        assertThat(write(author, "POST", expenses, editedDraft, createKey).statusCode()).isEqualTo(409);
        assertThat(checked(write(author, "POST", expenses, draft, createKey), 201)).isEqualTo(first);
        assertThat(checked(viewer.get(path), 200).get("expense").get("description").asText()).isEqualTo("Dinner corrected");
        assertThat(jdbc.sql("select count(*) from expense_revisions where expense_id = :id")
                .param("id", UUID.fromString(expenseId)).query(Integer.class).single()).isEqualTo(2);

        var otherGroup = checked(write(admin, "POST", "/api/v1/groups", Map.of("name", "Unrelated", "baseCurrency", "INR"), null), 201);
        assertThat(admin.get("/api/v1/groups/" + otherGroup.get("id").asText() + "/expenses/" + expenseId).statusCode()).isEqualTo(404);
    }

    @Test
    void directExpensesKeepOnePairAndCurrencyAcrossFriendshipChanges() throws Exception {
        var first = new Device();
        var second = new Device();
        var stranger = new Device();
        String firstId = first.signIn("direct-first", "direct-first@example.test", true).get("id").asText();
        String secondId = second.signIn("direct-second", "direct-second@example.test", true).get("id").asText();
        stranger.signIn("direct-stranger", "direct-stranger@example.test", true);
        String path = "/api/v1/direct-contexts/" + secondId;
        String reverse = "/api/v1/direct-contexts/" + firstId;
        assertThat(first.get(path).statusCode()).isEqualTo(404);
        connect(first, second, secondId);

        var book = checked(first.get(path), 200);
        assertThat(book.get("baseCurrency").isNull()).isTrue();
        var participants = book.get("participants");
        String firstParticipant = participants.get(0).get("id").asText();
        String secondParticipant = participants.get(1).get("id").asText();
        var draft = draft("Train fare", "101", firstParticipant, secondParticipant, firstParticipant);
        assertThat(write(first, "POST", path + "/expenses", Map.of("expense", draft), UUID.randomUUID()).statusCode()).isEqualTo(400);
        var expense = checked(write(first, "POST", path + "/expenses", Map.of("baseCurrency", "JPY", "expense", draft), UUID.randomUUID()), 201);
        String id = expense.get("expense").get("id").asText();
        assertThat(expense.get("expense").get("currency").asText()).isEqualTo("JPY");
        assertThat(checked(second.get(reverse + "/expenses/" + id), 200).get("expense").get("canEdit").asBoolean()).isFalse();
        assertThat(stranger.get(reverse + "/expenses/" + id).statusCode()).isEqualTo(404);
        var edit = Map.of("expectedVersion", 0, "expense", draft);
        assertThat(write(second, "PATCH", reverse + "/expenses/" + id, edit, UUID.randomUUID()).statusCode()).isEqualTo(403);
        assertThat(write(second, "POST", reverse + "/expenses", Map.of("baseCurrency", "INR", "expense", draft), UUID.randomUUID())
                .statusCode()).isEqualTo(409);

        var balance = checked(first.get(path + "/balances"), 200);
        var edge = balance.get("original").get(0);
        var sender = balance.get("viewerId").equals(edge.get("payerId")) ? first : second;
        var receiver = sender == first ? second : first;
        String senderPath = sender == first ? path : reverse;
        String receiverPath = sender == first ? reverse : path;
        var report = Map.of("payerId", edge.get("payerId").asText(), "recipientId", edge.get("recipientId").asText(),
                "amountMinor", "3", "method", "Cash", "paidOn", "2026-01-10", "suggested", false, "kind", "REPORT");
        UUID key = UUID.randomUUID();
        String reported = checked(write(sender, "POST", senderPath + "/settlements", report, key), 201).get("id").asText();
        assertThat(checked(write(sender, "POST", senderPath + "/settlements", report, key), 201).get("id").asText()).isEqualTo(reported);
        assertThat(stranger.get(path + "/settlements").statusCode()).isEqualTo(404);
        assertThat(checked(receiver.get(receiverPath + "/balances"), 200).get("original").get(0)).isEqualTo(edge);
        String decision = receiverPath + "/settlements/" + reported + "/decision";

        jdbc.sql("update friend_requests set ended_at = current_timestamp where sender_id = :first and recipient_id = :second")
                .param("first", UUID.fromString(firstId)).param("second", UUID.fromString(secondId)).update();
        assertThat(checked(first.get(path + "/expenses/" + id), 200).get("expense").get("canEdit").asBoolean()).isFalse();
        assertThat(checked(second.get("/api/v1/direct-contexts"), 200).get(0).get("canWrite").asBoolean()).isFalse();
        assertThat(checked(second.get("/api/v1/activity"), 200).get("items").valueStream()
                .map(row -> row.get("path").asText()).toList()).contains("/friends/" + firstId + "/expenses/" + id,
                        "/friends/" + firstId + "/balances?payment=" + reported);
        assertThat(checked(stranger.get("/api/v1/activity"), 200).get("items")).isEmpty();
        assertThat(checked(receiver.get(receiverPath + "/settlements"), 200).get(0).get("canConfirm").asBoolean()).isFalse();
        assertThat(write(receiver, "POST", decision, Map.of("decision", "CONFIRM"), null).statusCode()).isEqualTo(403);
        assertThat(write(first, "PATCH", path + "/expenses/" + id, edit, UUID.randomUUID()).statusCode()).isEqualTo(403);
        connect(first, second, secondId);
        assertThat(checked(write(receiver, "POST", decision, Map.of("decision", "CONFIRM"), null), 200)
                .get("state").asText()).isEqualTo("CONFIRMED");
        assertThat(checked(receiver.get(receiverPath + "/balances"), 200).get("original").get(0).get("amountMinor").asInt())
                .isEqualTo(edge.get("amountMinor").asInt() - 3);
        assertThat(write(first, "PATCH", path + "/expenses/" + id, edit, UUID.randomUUID()).statusCode()).isEqualTo(200);
        assertThat(checked(second.get(reverse + "/expenses"), 200).get("expenses").get(0).get("id").asText()).isEqualTo(id);
        var secondExpense = checked(write(second, "POST", reverse + "/expenses", Map.of("expense", draft), UUID.randomUUID()), 201);
        assertThat(secondExpense.get("expense").get("baseCurrency").asText()).isEqualTo("JPY");
        assertThat(checked(first.get(path + "/expenses"), 200).get("expenses").size()).isEqualTo(2);
    }

    @Test
    void friendExpenseKeepsReviewedOriginalAndBaseAmounts() throws Exception {
        var first = new Device();
        var second = new Device();
        var outsider = new Device();
        String firstId = first.signIn("fx-friend-first", "fx-friend-first@example.test", true).get("id").asText();
        String secondId = second.signIn("fx-friend-second", "fx-friend-second@example.test", true).get("id").asText();
        outsider.signIn("fx-friend-other", "fx-friend-other@example.test", true);
        connect(first, second, secondId);

        String path = "/api/v1/direct-contexts/" + secondId;
        String reverse = "/api/v1/direct-contexts/" + firstId;
        var request = Map.of("originalCurrency", "EUR", "transactionDate", "2026-01-10",
                "originalAmountMinor", "101", "method", "CUSTOM", "customRate", "1.25");
        assertThat(write(first, "POST", path + "/exchange-quotes", request, null).statusCode()).isEqualTo(409);
        assertThat(write(outsider, "POST", path + "/exchange-quotes", request, null).statusCode()).isEqualTo(404);
        var people = checked(first.get(path), 200).get("participants");
        String payer = people.get(0).get("id").asText();
        String recipient = people.get(1).get("id").asText();
        var domestic = Map.<String, Object>of("description", "First shared purchase", "date", "2026-01-10",
                "amountMinor", "101", "strategy", "EQUAL",
                "payers", List.of(Map.of("participantId", payer, "amountMinor", "101")),
                "participants", List.of(Map.of("participantId", recipient)));
        checked(write(first, "POST", path + "/expenses", Map.of("baseCurrency", "USD", "expense", domestic),
                UUID.randomUUID()), 201);
        var foreign = new HashMap<>(domestic);
        foreign.put("description", "Train in Europe");
        foreign.put("originalCurrency", "EUR");
        assertThat(write(first, "POST", path + "/expenses", Map.of("expense", foreign), UUID.randomUUID())
                .statusCode()).isEqualTo(409);
        var quote = checked(write(first, "POST", path + "/exchange-quotes", request, null), 200);
        foreign.put("exchangeQuoteId", quote.get("id").asText());
        assertThat(write(second, "POST", reverse + "/expenses", Map.of("expense", foreign), UUID.randomUUID())
                .statusCode()).isEqualTo(409);
        UUID key = UUID.randomUUID();
        var saved = checked(write(first, "POST", path + "/expenses", Map.of("expense", foreign), key), 201);
        assertThat(saved.get("expense").get("amountMinor").asText()).isEqualTo("101");
        assertThat(saved.get("expense").get("currency").asText()).isEqualTo("EUR");
        assertThat(saved.get("expense").get("baseAmountMinor").asText()).isEqualTo("126");
        assertThat(saved.get("expense").get("baseCurrency").asText()).isEqualTo("USD");
        assertThat(saved.get("conversion")).isEqualTo(quote);
        assertThat(checked(write(first, "POST", path + "/expenses", Map.of("expense", foreign), key), 201))
                .isEqualTo(saved);
        String id = saved.get("expense").get("id").asText();
        assertThat(checked(second.get(reverse + "/expenses/" + id), 200).get("conversion")).isEqualTo(quote);
        assertThat(checked(first.get(path + "/balances"), 200).get("original").get(0).get("amountMinor").asText())
                .isEqualTo("227");
    }

    private void join(Device admin, Device member, String group, String accountId) throws Exception {
        assertThat(write(admin, "POST", group + "/invitations", Map.of("accountId", accountId), null).statusCode()).isEqualTo(204);
        String invitation = checked(member.get("/api/v1/invitations"), 200).get(0).get("id").asText();
        assertThat(write(member, "POST", "/api/v1/invitations/" + invitation + "/accept", null, null).statusCode()).isEqualTo(204);
    }

    private void connect(Device first, Device second, String secondId) throws Exception {
        assertThat(write(first, "POST", "/api/v1/friend-requests", Map.of("accountId", secondId), null).statusCode()).isEqualTo(204);
        String request = checked(second.get("/api/v1/friends"), 200).get("requests").get(0).get("id").asText();
        assertThat(write(second, "POST", "/api/v1/friend-requests/" + request + "/accept", null, null).statusCode()).isEqualTo(204);
    }

    private String person(JsonNode people, String name) {
        return people.valueStream().filter(member -> member.get("displayName").asText().equals(name))
                .findFirst().orElseThrow().get("id").asText();
    }

    private Map<String, Object> draft(String description, String amount, String payerA, String payerB, String other) {
        return Map.of("description", description, "date", "2026-01-10", "amountMinor", amount, "notes", "Shared notes",
                "strategy", "EQUAL", "payers", java.util.List.of(Map.of("participantId", payerA, "amountMinor", "60"),
                Map.of("participantId", payerB, "amountMinor", "41")),
                "participants", java.util.List.of(Map.of("participantId", payerB), Map.of("participantId", other)));
    }

    private JsonNode checked(HttpResponse<String> response, int status) {
        assertThat(response.statusCode()).as("HTTP response %s", response.body()).isEqualTo(status);
        return json.readTree(response.body());
    }

    private HttpResponse<String> write(Device actor, String method, String path, Object input, UUID key) throws Exception {
        return actor.send(method, path, input == null ? null : json.writeValueAsString(input), actor.csrf(), key);
    }
}
