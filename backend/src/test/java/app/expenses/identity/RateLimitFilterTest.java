package app.expenses.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

class RateLimitFilterTest {
    @Test
    void limitsLoginRequestsPerMinuteAndResetsAfterWindow() throws Exception {
        var now = new AtomicReference<>(Instant.parse("2026-01-01T00:00:00Z"));
        var clock = new MutableClock(now);
        var json = JsonMapper.builder().build();
        var filter = new RateLimitFilter(clock, json, true);

        for (int i = 0; i < 20; i++) {
            var request = post("/api/v1/auth/login", "203.0.113.10");
            var response = new MockHttpServletResponse();
            filter.doFilter(request, response, new MockFilterChain());
            assertThat(response.getStatus()).isEqualTo(200);
        }

        var blocked = new MockHttpServletResponse();
        filter.doFilter(post("/api/v1/auth/login", "203.0.113.10"), blocked, new MockFilterChain());
        assertThat(blocked.getStatus()).isEqualTo(429);
        assertThat(blocked.getHeader("Retry-After")).isNotBlank();
        assertThat(blocked.getContentAsString()).contains("urn:expense-sharing:problem:rate-limited");

        // Different IP is unaffected.
        var otherIp = new MockHttpServletResponse();
        filter.doFilter(post("/api/v1/auth/login", "203.0.113.11"), otherIp, new MockFilterChain());
        assertThat(otherIp.getStatus()).isEqualTo(200);

        // After 61 seconds the window resets cleanly.
        now.set(now.get().plusSeconds(61));
        var reset = new MockHttpServletResponse();
        filter.doFilter(post("/api/v1/auth/login", "203.0.113.10"), reset, new MockFilterChain());
        assertThat(reset.getStatus()).isEqualTo(200);
    }

    private static MockHttpServletRequest post(String path, String ip) {
        var request = new MockHttpServletRequest("POST", path);
        request.setServletPath(path);
        request.setRemoteAddr(ip);
        return request;
    }

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> current;

        private MutableClock(AtomicReference<Instant> current) {
            this.current = current;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current.get();
        }
    }
}
