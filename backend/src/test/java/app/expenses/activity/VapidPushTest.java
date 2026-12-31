package app.expenses.activity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class VapidPushTest {
    @Test
    void signsAnOriginBoundTokenInTheWebPushFormat() throws Exception {
        var generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        var keys = generator.generateKeyPair();
        var json = JsonMapper.builder().build();
        var push = new VapidPush("public", Base64.getUrlEncoder().withoutPadding().encodeToString(keys.getPrivate().getEncoded()),
                "mailto:push@example.org", Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), json);
        var request = push.request(URI.create("https://fcm.googleapis.com/fcm/send/private"));
        var pair = request.headers().firstValue("Authorization").orElseThrow().split(", k=");
        var jwt = pair[0].substring("vapid t=".length()).split("\\.");
        var decode = Base64.getUrlDecoder();
        var claims = json.readTree(decode.decode(jwt[1]));
        assertThat(claims.get("aud").asText()).isEqualTo("https://fcm.googleapis.com");
        assertThat(claims.get("exp").asLong()).isEqualTo(3600);
        var verify = Signature.getInstance("SHA256withECDSAinP1363Format");
        verify.initVerify(keys.getPublic());
        verify.update((jwt[0] + "." + jwt[1]).getBytes(StandardCharsets.US_ASCII));
        assertThat(verify.verify(decode.decode(jwt[2]))).isTrue();
        assertThat(request.bodyPublisher().orElseThrow().contentLength()).isZero();
    }

    @Test
    void restrictsOutgoingRequestsToSupportedHttpsPushServices() {
        assertThat(VapidPush.endpoint("https://updates.push.services.mozilla.com/wpush/v2/token").getHost())
                .isEqualTo("updates.push.services.mozilla.com");
        for (String endpoint : new String[] { "http://fcm.googleapis.com/a", "https://fcm.googleapis.com:8443/a",
                "https://fcm.googleapis.com@localhost/a", "https://fcm.googleapis.com.example.org/a",
                "https://fcm.googleapis.com/local/../a", "https://fcm.googleapis.com/a#token" }) {
            assertThatThrownBy(() -> VapidPush.endpoint(endpoint)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void failsFastAtStartupWhenConfiguredPrivateKeyIsMalformed() {
        var json = JsonMapper.builder().build();
        assertThatThrownBy(() -> new VapidPush("public", "not-a-valid-key", "mailto:push@example.org",
                Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), json))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("VAPID_PRIVATE_KEY");
    }
}
