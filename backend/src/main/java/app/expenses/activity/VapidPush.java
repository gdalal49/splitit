package app.expenses.activity;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
public class VapidPush {
    private static final Base64.Encoder BASE64 = Base64.getUrlEncoder().withoutPadding();
    private static final Set<String> HOSTS = Set.of("fcm.googleapis.com",
            "updates.push.services.mozilla.com", "web.push.apple.com");
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private final String publicKey;
    private final PrivateKey privateKey;
    private final String contact;
    private final Clock clock;
    private final JsonMapper json;

    VapidPush(@Value("${app.push.public-key:}") String publicKey, @Value("${app.push.private-key:}") String privateKey,
            @Value("${app.push.contact:}") String contact, Clock clock, JsonMapper json) {
        this.publicKey = publicKey;
        this.contact = contact;
        this.clock = clock;
        this.json = json;
        if (publicKey.isBlank() || privateKey.isBlank() || contact.isBlank()) {
            this.privateKey = null;
        } else {
            try {
                var spec = new PKCS8EncodedKeySpec(Base64.getUrlDecoder().decode(privateKey));
                this.privateKey = KeyFactory.getInstance("EC").generatePrivate(spec);
            } catch (IllegalArgumentException | GeneralSecurityException error) {
                throw new IllegalStateException("Invalid VAPID_PRIVATE_KEY configuration.", error);
            }
        }
    }

    String publicKey() {
        return privateKey == null ? null : publicKey;
    }

    static URI endpoint(String input) {
        var uri = URI.create(input);
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        if (!"https".equals(uri.getScheme()) || !(HOSTS.contains(host)
                || host.endsWith(".push.apple.com") || host.endsWith(".notify.windows.com"))
                || uri.getPort() != -1 || uri.getRawUserInfo() != null || uri.getRawFragment() != null
                || uri.getRawPath() == null || uri.getRawPath().length() < 2 || !uri.normalize().equals(uri)) {
            throw new IllegalArgumentException("Unsupported push endpoint.");
        }
        return uri;
    }

    HttpRequest request(URI endpoint) throws GeneralSecurityException {
        if (privateKey == null) {
            throw new IllegalStateException("Web Push is not configured.");
        }
        String header = BASE64.encodeToString("{\"typ\":\"JWT\",\"alg\":\"ES256\"}".getBytes(StandardCharsets.US_ASCII));
        String claims = BASE64.encodeToString(json.writeValueAsBytes(Map.of(
                "aud", "https://" + endpoint.getHost(), "exp", clock.instant().plusSeconds(3600).getEpochSecond(),
                "sub", contact)));
        String signingInput = header + "." + claims;
        var signature = Signature.getInstance("SHA256withECDSAinP1363Format");
        signature.initSign(privateKey);
        signature.update(signingInput.getBytes(StandardCharsets.US_ASCII));
        String jwt = signingInput + "." + BASE64.encodeToString(signature.sign());
        // The service worker supplies a fixed notification. No message body or record identifier is sent.
        return HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(8))
                .header("Authorization", "vapid t=" + jwt + ", k=" + publicKey)
                .header("TTL", "3600").header("Topic", "new-activity")
                .POST(HttpRequest.BodyPublishers.noBody()).build();
    }

    public int send(String address) {
        try {
            return http.send(request(endpoint(address)), HttpResponse.BodyHandlers.discarding()).statusCode();
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            return 503;
        } catch (IOException | GeneralSecurityException | RuntimeException error) {
            // Endpoint capability URLs and credentials must stay out of diagnostics.
            return 503;
        }
    }
}
