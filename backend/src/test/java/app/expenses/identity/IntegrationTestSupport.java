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

@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        classes = {app.expenses.ExpenseApplication.class, IntegrationTestSupport.TestIdentityConfiguration.class},
        properties = {"app.notifications.poll-ms=3600000", "app.notifications.push-poll-ms=3600000",
                "app.push.public-key=test-public", "app.push.contact=mailto:test@example.test"})
abstract class IntegrationTestSupport {
    static final String CALLBACK = "/login/oauth2/code/google";
    static final String LOGIN = "/oauth2/authorization/google";
    static final String ME = "/api/v1/me";
    static final String LOGOUT = "/api/v1/session/logout";
    static final HttpClient HTTP = HttpClient.newHttpClient();
    static final TestOidcProvider PROVIDER = new TestOidcProvider();
    static final AtomicReference<Instant> NOW = new AtomicReference<>(Instant.now());
    static final AtomicReference<BigDecimal> FX_RATE = new AtomicReference<>(new BigDecimal("85.005"));
    static final Map<String, String> LAST_VERIFICATION_LINKS = new ConcurrentHashMap<>();
    static final Map<String, String> LAST_RESET_LINKS = new ConcurrentHashMap<>();

    @DynamicPropertySource
    static void vapidProperties(DynamicPropertyRegistry registry) throws Exception {
        var generator = java.security.KeyPairGenerator.getInstance("EC");
        generator.initialize(new java.security.spec.ECGenParameterSpec("secp256r1"));
        String privateKey = java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString(generator.generateKeyPair().getPrivate().getEncoded());
        registry.add("app.push.private-key", () -> privateKey);
    }

    @ServiceConnection
    static final PostgreSQLContainer postgres = startPostgres();

    private static PostgreSQLContainer startPostgres() {
        var container = new PostgreSQLContainer("postgres:17");
        container.start();
        return container;
    }

    @LocalServerPort
    int port;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    NotificationWorker notifications;

    @MockitoSpyBean
    VapidPush push;

    @AfterEach
    void resetClock() {
        NOW.set(Instant.now());
        FX_RATE.set(new BigDecimal("85.005"));
        LAST_VERIFICATION_LINKS.clear();
        LAST_RESET_LINKS.clear();
    }

    final class Device {
        String cookie;

        JsonNode signIn(String subject, String email, boolean verified) throws Exception {
            var start = get(LOGIN);
            assertThat(start.statusCode()).isEqualTo(302);
            String before = cookie;
            var params = query(URI.create(start.headers().firstValue("Location").orElseThrow()).getRawQuery());
            String code = PROVIDER.issueCode(start, subject, email, verified);
            var callback = get(CALLBACK + "?code=" + code + "&state=" + params.get("state"));
            assertThat(callback.statusCode()).isEqualTo(303);
            assertThat(callback.headers().firstValue("Location").orElseThrow()).isEqualTo("/");
            assertThat(callback.headers().firstValue("Set-Cookie").orElseThrow())
                    .contains("Secure", "HttpOnly", "SameSite=Lax", "Max-Age=2592000");
            assertThat(cookie).isNotEqualTo(before);
            var profile = get(ME);
            assertThat(profile.statusCode()).isEqualTo(200);
            return json.readTree(profile.body());
        }

        String csrf() throws Exception {
            var response = get("/api/v1/session/csrf");
            assertThat(response.statusCode()).isEqualTo(200);
            return json.readTree(response.body()).get("token").asText();
        }

        HttpResponse<String> get(String path) throws Exception {
            return send("GET", path, null, null);
        }

        HttpResponse<String> patch(String body, String token) throws Exception {
            return send("PATCH", ME, body, token);
        }

        HttpResponse<String> send(String method, String path, String body, String token) throws Exception {
            return send(method, path, body, token, null);
        }

        HttpResponse<String> send(String method, String path, String body, String token, UUID key) throws Exception {
            var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                    .timeout(Duration.ofSeconds(10));
            if (cookie != null) {
                request.header("Cookie", cookie);
            }
            if (token != null) {
                request.header("X-CSRF-TOKEN", token);
            }
            if (key != null) {
                request.header("Idempotency-Key", key.toString());
            }
            if (body != null) {
                request.header("Content-Type", "application/json");
            }
            var response = HTTP.send(request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
            response.headers().allValues("Set-Cookie").stream().filter(value -> value.startsWith("SESSION="))
                    .reduce((first, last) -> last).ifPresent(value -> cookie = value.split(";", 2)[0]);
            return response;
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestIdentityConfiguration {
        @Bean
        @Primary
        ExchangeRateProvider fixtureExchangeRates() {
            return new ExchangeRateProvider() {
                @Override public String name() { return "FX fixture"; }
                @Override public List<Rate> historical(String from, String to, LocalDate start, LocalDate end) {
                    var rate = FX_RATE.get();
                    if (rate == null) throw new Unavailable();
                    return List.of(new Rate(end.minusDays(1), rate), new Rate(end.plusDays(1), BigDecimal.ONE));
                }
            };
        }

        @Bean
        ClientRegistrationRepository testRegistration() {
            return new InMemoryClientRegistrationRepository(ClientRegistration.withRegistrationId("google")
                    .clientId("test-oidc-client")
                    .clientSecret(UUID.randomUUID().toString())
                    .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                    .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                    .authorizationUri(PROVIDER.issuer + "/authorize")
                    .tokenUri(PROVIDER.issuer + "/token")
                    .jwkSetUri(PROVIDER.issuer + "/keys")
                    .issuerUri(PROVIDER.issuer)
                    .scope("openid", "email", "profile")
                    .redirectUri("{baseUrl}" + CALLBACK)
                    .build());
        }

        @Bean
        @Primary
        EmailSender testEmailSender() {
            return new EmailSender() {
                @Override
                public void sendEmailVerification(String toEmail, String displayName, String verificationLink) {
                    LAST_VERIFICATION_LINKS.put(toEmail.toLowerCase(java.util.Locale.ROOT), verificationLink);
                }

                @Override
                public void sendPasswordReset(String toEmail, String displayName, String resetLink) {
                    LAST_RESET_LINKS.put(toEmail.toLowerCase(java.util.Locale.ROOT), resetLink);
                }
            };
        }

        @Bean
        @Primary
        Clock testClock() {
            return new Clock() {
                @Override
                public ZoneOffset getZone() { return ZoneOffset.UTC; }

                @Override
                public Clock withZone(java.time.ZoneId zone) { return Clock.fixed(instant(), zone); }

                @Override
                public Instant instant() { return NOW.get(); }
            };
        }
    }

    private static Map<String, String> query(String value) {
        Map<String, String> entries = new HashMap<>();
        Arrays.stream(value.split("&")).forEach(pair -> {
            String[] parts = pair.split("=", 2);
            entries.put(parts[0], URLDecoder.decode(parts[1], StandardCharsets.UTF_8));
        });
        return entries;
    }

    static final class TestOidcProvider {
        final HttpServer server;
        private final String issuer;
        private final RSAKey key;
        private final Map<String, String> idTokens = new ConcurrentHashMap<>();

        private TestOidcProvider() {
            try {
                key = new RSAKeyGenerator(2048).keyID("test-key").generate();
                server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
                issuer = "http://127.0.0.1:" + server.getAddress().getPort();
                server.createContext("/keys", exchange -> respond(exchange, 200, new JWKSet(key.toPublicJWK()).toString()));
                server.createContext("/token", exchange -> {
                    String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                    String token = idTokens.remove(query(body).get("code"));
                    if (token == null) {
                        respond(exchange, 400, "{\"error\":\"invalid_grant\"}");
                    } else {
                        respond(exchange, 200, """
                                {"access_token":"fixture-token","token_type":"Bearer","expires_in":300,"id_token":"%s"}
                                """.formatted(token));
                    }
                });
                server.start();
            } catch (Exception error) {
                throw new IllegalStateException("Could not start the test OpenID provider", error);
            }
        }

        String issueCode(HttpResponse<String> authorization, String subject, String email, boolean verified) throws JOSEException {
            URI location = URI.create(authorization.headers().firstValue("Location").orElseThrow());
            var params = query(location.getRawQuery());
            assertThat(location.getPath()).isEqualTo("/authorize");
            assertThat(params.get("scope")).contains("openid");
            var claims = new JWTClaimsSet.Builder().issuer(issuer).subject(subject).audience("test-oidc-client")
                    .issueTime(new Date()).expirationTime(Date.from(Instant.now().plusSeconds(300)))
                    .claim("nonce", params.get("nonce")).claim("name", "Google Name")
                    .claim("email", email).claim("email_verified", verified).build();
            var token = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims);
            token.sign(new RSASSASigner(key));
            String code = UUID.randomUUID().toString();
            idTokens.put(code, token.serialize());
            return code;
        }

        private static void respond(HttpExchange exchange, int status, String payload) throws java.io.IOException {
            try (exchange) {
                byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        }
    }
}
